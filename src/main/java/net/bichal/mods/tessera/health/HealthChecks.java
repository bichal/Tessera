package net.bichal.mods.tessera.health;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.config.MipFilter;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** What a module has to do right before it is used, in a millisecond or so. The shaders are tried one by one as they come. */
final class HealthChecks {

    private static final int SIZE = 16;

    private HealthChecks() {
    }

    /** What is wrong with a module, or null. */
    static String run(Module module) {
        return switch (module) {
            case COMPRESSION -> compression();
            case MIPMAPS -> mipmaps();
            case SIZES -> sizes();
            case STREAMING -> AtlasStreaming.check();
            case CACHE -> new AtlasCache(AtlasCache.configuredDirectory()).check();
            default -> null;
        };
    }

    /** A gradient with a transparent corner has to come back from BC7 much as it was. */
    private static String compression() {
        ByteBuffer image = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < SIZE * SIZE; i++) {
            int x = i % SIZE, y = i / SIZE;
            image.putInt(i * 4, (x < 4 && y < 4 ? 0 : 0xFF000000) | x * 16 | y * 16 << 8 | 128 << 16);
        }
        ByteBuffer blocks = TesseraRuntime.backend().compressBc7(image, SIZE, SIZE, 1);
        if (blocks == null || blocks.remaining() != Target.BC7.levelBytes(SIZE, SIZE)) {
            return "the encoder made nothing of a test image";
        }
        ByteBuffer back = TesseraRuntime.decodeBc7(blocks, SIZE, SIZE);
        if (back == null) {
            return "the encoder's blocks of a test image are none";
        }
        long squared = 0;
        for (int i = 0; i < SIZE * SIZE; i++) {
            int a = image.getInt(i * 4), b = back.getInt(i * 4);
            if (a >>> 24 == 255 && b >>> 24 != 255) {
                return "the encoder lets one see through an opaque texel";
            }
            for (int shift = a >>> 24 == 0 ? 24 : 0; shift < 32; shift += 8) {
                int d = (a >>> shift & 255) - (b >>> shift & 255);
                squared += d * d;
            }
        }
        double psnr = squared == 0 ? 99 : 10 * Math.log10(65025.0 * SIZE * SIZE * 4 / squared);
        return psnr >= 25 ? null : String.format("the encoder spoils a test image (%.0f dB)", psnr);
    }

    /** Whatever the filter, its weights add up to one: a texture of one colour stays as it is. */
    private static String mipmaps() {
        for (MipFilter filter : MipFilter.values()) {
            double sum = 0;
            for (float weight : SpriteMips.weights(filter, 10)) {
                sum += 2 * weight;
            }
            if (!(Math.abs(sum - 1) < 1e-3)) {
                return "the filter " + filter + " changes the brightness";
            }
        }
        return null;
    }

    /** Twice as large and halved again, a texture is what it was. */
    private static String sizes() {
        try (NativeImage image = new NativeImage(8, 8, false)) {
            int colour = 0xFF406080;
            MemoryUtil.memSet(GameSprites.texels(image), 0, 8 * 8 * 4);
            for (int i = 0; i < 8 * 8; i++) {
                MemoryUtil.memPutInt(GameSprites.texels(image) + i * 4L, colour);
            }
            NativeImage large = SpriteMips.enlarge(image, 2);
            NativeImage small = large == null ? null : SpriteMips.shrink(large, 16, 16, 1);
            try {
                if (small == null || small.getWidth() != 8 || small.getHeight() != 8) {
                    return "a test texture does not change its size";
                }
                for (int i = 0; i < 8 * 8; i++) {
                    int texel = MemoryUtil.memGetInt(GameSprites.texels(small) + i * 4L);
                    for (int shift = 0; shift < 32; shift += 8) {
                        if (Math.abs((texel >>> shift & 255) - (colour >>> shift & 255)) > 1) {
                            return "a test texture changes its colour with its size";
                        }
                    }
                }
                return null;
            } finally {
                if (large != null) {
                    large.close();
                }
                if (small != null) {
                    small.close();
                }
            }
        }
    }
}
