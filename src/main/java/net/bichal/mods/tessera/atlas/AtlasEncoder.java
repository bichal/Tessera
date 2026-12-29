package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Encodes every mip level of an atlas. Any thread, and not the render thread: a whole atlas takes long enough that every
 * resource reload would stall. The result goes to the GPU with {@link AtlasUpload}.
 */
public final class AtlasEncoder {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasEncoder");

    private AtlasEncoder() {
    }

    /** The bytes of a whole chain in this format, down to {@code maxLevel} or 1x1. */
    public static long chainBytes(int width, int height, Target target, int maxLevel) {
        long total = 0L;
        for (int level = 0; level <= maxLevel; level++) {
            total += target.levelBytes(width, height);
            if (width <= 1 && height <= 1) {
                break;
            }
            width = Math.max(width / 2, 1);
            height = Math.max(height / 2, 1);
        }
        return total;
    }

    /**
     * Encodes an atlas: with the native encoder, the GPU or in pure Java, whichever there is, but for the blocks that
     * another atlas in the disk cache has.
     *
     * @param retainRgbaFromLevel mip levels at or above this index also keep their RGBA pixels in the
     *                            result (see {@link CompressedAtlas#retainedRgba}); {@link Integer#MAX_VALUE}
     *                            retains nothing
     * @param reuse               finds the sprites that other atlases have, or null
     * @return as many levels as could be encoded, from the first on
     */
    public static CompressedAtlas encode(String atlasLocation, Target target, AtlasPixels atlas, int baseWidth, int baseHeight,
                                         int requestedMaxLevel, int retainRgbaFromLevel, ReusedBlocks reuse) {
        if (!target.gpuSupported()) {
            TesseraLogs.detail(LOGGER, "Atlas {} stays as it is: {} is not supported by this GPU.", atlasLocation, target);
            return new CompressedAtlas(atlasLocation, target, List.of(), requestedMaxLevel, Map.of(), null);
        }
        VramBudgetEngine.warnIfOver(atlasLocation, chainBytes(baseWidth, baseHeight, target, requestedMaxLevel));

        List<MipChainBuilder.MipLevel> mipLevels = atlas.chain(baseWidth, baseHeight, requestedMaxLevel);
        // Copied before the encoders see the levels: some bleed their input in place.
        Map<Integer, MipChainBuilder.MipLevel> retained = retained(mipLevels, retainRgbaFromLevel);
        // Never memory that is freed when the atlas is closed (see AtlasPixels).
        boolean allowGpu = atlas.address() == 0L;
        Encoding encoding = Encoding.current(target);
        int quality = encoding.quality();
        // The GUI's encoder does more than encode, and the GPU's looks beyond a block.
        ReusedBlocks known = reuse != null && !AtlasPolicy.isGuiAtlas(atlasLocation) && encoding.encoder().equals(Encoding.NATIVE) ? reuse : null;
        if (known != null) {
            known.find(AtlasChains.cache(), target, AtlasChains.encodedLike(atlasLocation, encoding, target), mipLevels);
        }

        List<CompressedLevel> levels = new ArrayList<>(mipLevels.size());
        boolean[] keep = {true};
        for (int at = 0; at < mipLevels.size(); at++) {
            MipChainBuilder.MipLevel mipLevel = mipLevels.get(at);
            int level = at;
            ByteBuffer blocks = known == null ? null
                    : known.level(level, mipLevel, rest -> blocks(atlasLocation, rest, target, quality, false, encoding, keep));
            if (blocks == null) {
                blocks = blocks(atlasLocation, mipLevel, target, quality, allowGpu, encoding, keep);
            }
            if (blocks == null) {
                break;
            }
            levels.add(new CompressedLevel(level, mipLevel.width(), mipLevel.height(), blocks));
        }
        if (known != null) {
            known.report(atlasLocation);
        }
        return new CompressedAtlas(atlasLocation, target, levels, requestedMaxLevel, retained, keep[0] ? encoding : null);
    }

    /** @param keep set to false when they are not what {@code encoding} says */
    private static ByteBuffer blocks(String atlasLocation, MipChainBuilder.MipLevel image, Target target, int quality, boolean allowGpu,
                                     Encoding encoding, boolean[] keep) {
        CompressionPipeline.Encoded encoded = CompressionPipeline.encode(atlasLocation, image.rgba8(), image.width(), image.height(), target,
                quality, allowGpu);
        if (encoded == null) {
            return null;
        }
        keep[0] &= encoding.takes(encoded.encoder());
        return encoded.blocks();
    }

    /**
     * The RGBA pixels of levels {@code fromLevel} and deeper, built from the base level the same way
     * {@link #encode} builds them. For an atlas served from the disk cache whose animated sprites
     * need those levels patched per frame.
     */
    public static Map<Integer, MipChainBuilder.MipLevel> retainedLevels(
            AtlasPixels atlas, int baseWidth, int baseHeight, int requestedMaxLevel, int fromLevel) {
        if (fromLevel > requestedMaxLevel) {
            return Map.of();
        }
        return retained(atlas.chain(baseWidth, baseHeight, requestedMaxLevel), fromLevel);
    }

    /** Copies of the levels from {@code fromLevel} on: they outlive the atlas they come from. */
    private static Map<Integer, MipChainBuilder.MipLevel> retained(List<MipChainBuilder.MipLevel> levels, int fromLevel) {
        Map<Integer, MipChainBuilder.MipLevel> retained = new HashMap<>();
        for (int level = Math.max(0, fromLevel); level < levels.size(); level++) {
            MipChainBuilder.MipLevel from = levels.get(level);
            ByteBuffer copy = ByteBuffer.allocate(from.rgba8().remaining()).order(ByteOrder.LITTLE_ENDIAN);
            copy.put(from.rgba8().duplicate()).flip();
            retained.put(level, new MipChainBuilder.MipLevel(from.width(), from.height(), copy));
        }
        return Map.copyOf(retained);
    }
}
