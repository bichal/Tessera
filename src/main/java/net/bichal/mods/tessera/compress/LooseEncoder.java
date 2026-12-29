package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.software.ExactTransparency;
import net.bichal.mods.tessera.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Encodes {@link LooseTexture}s on the CPU, in the background, or finds them in the disk cache. As these textures are drawn
 * in every way there is, nothing is bled, and one that would not look the same is not compressed.
 */
final class LooseEncoder {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/LooseTextures");
    /** Bump whenever the same pixels would give other blocks. */
    private static final String CACHE_VERSION = "v2";

    /** Over every channel of every texel that is not empty. */
    static final double MIN_PSNR = 38.0;
    /** For the mip levels after the first, which have more detail per block and are seen from afar; see {@link #closeAsSeen}. */
    static final double MIN_MIP_PSNR = 28.0;

    private LooseEncoder() {
    }

    /** The blocks of every face, or of every level of a texture that has some, or {@code null} when one of them would not look right. */
    static List<ByteBuffer> encode(LooseTexture texture, ByteBuffer pixels) {
        Target target = texture.target();
        int levels = texture.levels();
        int quality = Config.get(Config.COMPRESSION_QUALITY);
        String key = AtlasKernel.digest(List.of(pixels)) + "-" + texture.width() + "x" + texture.height() + (levels > 1 ? "x" + levels : "") + "-loose" + AtlasCache.CHAIN_KEY
                + "q" + quality + (target.isAstc() ? "v3" : CACHE_VERSION);
        AtlasCache cache = AtlasChains.cache();
        List<ByteBuffer> blocks = read(cache, key, texture, quality);
        if (blocks != null) {
            return blocks;
        }
        int images = images(texture);
        blocks = new ArrayList<>(images);
        for (int image = 0, at = 0; image < images; image++) {
            int level = levels > 1 ? image : 0, w = texture.width(level), h = texture.height(level), bytes = w * h * 4;
            ByteBuffer rgba = pixels.slice(at, bytes).order(ByteOrder.LITTLE_ENDIAN);
            at += bytes;
            ByteBuffer encoded = level == 0 ? encodeFace(rgba, w, h, target, quality) : encodeMip(rgba, w, h, target, quality);
            if (encoded == null) {
                LOGGER.debug("{} stays as it is: {} would not keep it close enough (mip level {})", texture.name(), target, level);
                return null;
            }
            blocks.add(encoded);
        }
        if (CompressionPipeline.nativeFailed()) {
            return blocks;
        }
        try {
            List<AtlasCache.ChainLevel> chain = new ArrayList<>(images);
            for (int image = 0; image < images; image++) {
                int level = levels > 1 ? image : 0;
                chain.add(new AtlasCache.ChainLevel(texture.width(level), texture.height(level), blocks.get(image).duplicate()));
            }
            cache.writeChain(key, target.cacheFormat(), quality, chain);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("{} not kept in the disk cache", texture.name(), e);
        }
        return blocks;
    }

    /** One for each face, or for each level: a texture has several of one or of the other. */
    private static int images(LooseTexture texture) {
        return texture.faces() + texture.levels() - 1;
    }

    private static List<ByteBuffer> read(AtlasCache cache, String key, LooseTexture texture, int quality) {
        try {
            List<AtlasCache.ChainLevel> chain = cache.readChain(key, texture.target().cacheFormat(), quality).orElse(null);
            if (chain == null || chain.size() != images(texture)) {
                return null;
            }
            List<ByteBuffer> blocks = new ArrayList<>(chain.size());
            for (AtlasCache.ChainLevel image : chain) {
                int level = texture.levels() > 1 ? blocks.size() : 0, w = texture.width(level), h = texture.height(level);
                if (image.width() != w || image.height() != h || image.blocks().remaining() != texture.target().levelBytes(w, h)) {
                    return null;
                }
                blocks.add(image.blocks());
            }
            return blocks;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** One image encoded as it is, or {@code null} when it does not decode close enough (see the class). */
    static ByteBuffer encodeFace(ByteBuffer rgba, int width, int height, Target target, int quality) {
        ByteBuffer blocks = blocks(rgba, width, height, target, quality);
        if (blocks == null) {
            return null;
        }
        if (target == Target.BC7) {
            ExactTransparency.fixBc7(blocks, rgba, width, height);
        }
        ByteBuffer decoded = decode(blocks, width, height, target);
        return decoded != null && closeEnough(rgba, decoded, width * height) ? blocks : null;
    }

    /** A mip level after the first: only the shaders of {@link EntityMipmaps} read those, and they weigh a colour by its alpha. */
    static ByteBuffer encodeMip(ByteBuffer rgba, int width, int height, Target target, int quality) {
        ByteBuffer blocks = blocks(rgba, width, height, target, quality);
        ByteBuffer decoded = blocks == null ? null : decode(blocks, width, height, target);
        return decoded != null && closeAsSeen(rgba, decoded, width * height) ? blocks : null;
    }

    private static ByteBuffer blocks(ByteBuffer rgba, int width, int height, Target target, int quality) {
        CompressionPipeline.Encoded encoded = CompressionPipeline.onCpu("texture", target, rgba, width, height, quality, false);
        return encoded == null ? null : encoded.blocks();
    }

    private static ByteBuffer decode(ByteBuffer blocks, int width, int height, Target target) {
        return target == Target.BC7 ? TesseraRuntime.decodeBc7(blocks, width, height)
                : TesseraRuntime.decodeAstc(blocks, width, height, target.blockWidth(), target.blockHeight());
    }

    /** Whether alpha, and colours as far as they can be seen, reach {@link #MIN_MIP_PSNR}. */
    static boolean closeAsSeen(ByteBuffer rgba, ByteBuffer decoded, int texels) {
        double squared = 0;
        int seen = 0;
        for (int i = 0; i < texels; i++) {
            int a = rgba.getInt(i * 4), b = decoded.getInt(i * 4), alpha = a >>> 24, off = alpha - (b >>> 24);
            if (alpha == 0 && off == 0) {
                continue;
            }
            seen++;
            squared += off * off;
            for (int shift = 0; shift < 24; shift += 8) {
                double d = ((a >>> shift & 0xFF) - (b >>> shift & 0xFF)) * alpha / 255.0;
                squared += d * d;
            }
        }
        return squared == 0 || 10 * Math.log10(255.0 * 255.0 * seen * 4 / squared) >= MIN_MIP_PSNR;
    }

    /**
     * Empty texels (0) decode as 0, and the others together reach {@link #MIN_PSNR}. The empty ones do not
     * count there: most of an entity's texture may be empty, which would hide how the rest came out.
     */
    static boolean closeEnough(ByteBuffer rgba, ByteBuffer decoded, int texels) {
        long squared = 0;
        int filled = 0;
        for (int i = 0; i < texels; i++) {
            int a = rgba.getInt(i * 4), b = decoded.getInt(i * 4);
            if (a == 0) {
                if (b != 0) {
                    return false;
                }
                continue;
            }
            filled++;
            for (int shift = 0; shift < 32; shift += 8) {
                int d = (a >>> shift & 0xFF) - (b >>> shift & 0xFF);
                squared += d * d;
            }
        }
        return squared == 0 || 10 * Math.log10(255.0 * 255.0 * filled * 4 / squared) >= MIN_PSNR;
    }
}
