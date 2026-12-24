package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;

/**
 * Encodes frames of animations that are needed before they have been precoded, or that never are: at once and fast on the
 * render thread, and again in the background with the atlas's own encoder and quality.
 */
final class FrameEncoder {

    /** Blocks by what they show (see {@link #byContent}); render thread only. */
    private static final BlockCache BY_CONTENT = new BlockCache(16L << 20);

    /** One mip level of a frame, kept to be encoded again. */
    record Level(ByteBuffer rgba, int width, int height) {
    }

    private FrameEncoder() {
    }

    /** Drops what {@link #byContent} remembers. */
    static void forget() {
        BY_CONTENT.clear();
    }

    /**
     * The fastest encoder, for everything encoded on the render thread (bleeds {@code rgba} in place):
     * the native one at preset 0 (bc7f alone for BC7; a frame stays on this thread, it is far below the
     * bridge's threading threshold), else the pure-Java one.
     */
    static ByteBuffer fast(ByteBuffer rgba, int width, int height, Target target) {
        long start = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        ByteBuffer blocks = encode(rgba, width, height, target, 0);
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.addFast(System.nanoTime() - start);
        }
        return blocks;
    }

    /** Encodes an image (bleeds {@code rgba} in place): the native encoder, else the pure-Java one, at its fastest. */
    static ByteBuffer encode(ByteBuffer rgba, int width, int height, Target target, int quality) {
        if (target != Target.BC7 && target != Target.BC1) {
            throw new IllegalArgumentException("frames are not encoded in " + target); // AtlasPolicy.mayCompressAnimated
        }
        if (TesseraRuntime.isNativeActive() && rgba.isDirect()) {
            try {
                ByteBuffer blocks = target == Target.BC7
                        ? TesseraRuntime.backend().compressBc7(rgba, width, height, quality, true)
                        : TesseraRuntime.backend().compressBc1(rgba, width, height, quality, true);
                if (blocks != null) {
                    return blocks;
                }
            } catch (RuntimeException | UnsatisfiedLinkError ignored) {
                // pure Java below
            }
        }
        return target == Target.BC7
                ? TesseraRuntime.softwareBackend().compressBc7(rgba, width, height, 0, true)
                : TesseraRuntime.softwareBackend().compressBc1(rgba, width, height, 0, true);
    }

    /**
     * Blocks for an image that may have been encoded before: by a 64-bit hash of its pixels, size and format; the
     * cached buffer itself, never to be changed (callers upload a duplicate). Those of a new image are the
     * {@link #fast} ones until the better ones are there.
     */
    static ByteBuffer byContent(ByteBuffer rgba, int width, int height, Target target) {
        long key = AnimationFrames.contentHash(rgba, width, height, target);
        ByteBuffer known = BY_CONTENT.get(key);
        if (known != null) {
            if (TesseraSelfTest.ENABLED) {
                AnimationStats.found++;
            }
            return known;
        }
        ByteBuffer input = TesseraRuntime.isNativeActive() && (width & 3) == 0 && (height & 3) == 0 ? copyOf(rgba) : null;
        ByteBuffer blocks = fast(rgba, width, height, target);
        BY_CONTENT.put(key, blocks);
        if (input != null) {
            bestLater(target, new Level[]{new Level(input, width, height)}, new ByteBuffer[]{blocks}, better -> {
                if (BY_CONTENT.get(key) == blocks) {
                    BY_CONTENT.put(key, better[0]);
                }
            });
        }
        return blocks;
    }

    /**
     * Encodes {@code inputs} with the atlas's own encoder in the background, then hands {@code apply} the result (levels
     * that failed keep {@code fast}) on the render thread, before the next frame is drawn.
     */
    static void bestLater(Target target, Level[] inputs, ByteBuffer[] fast, Consumer<ByteBuffer[]> apply) {
        AnimationWorker.encode(() -> {
            ByteBuffer[] best = fast.clone();
            int quality = Config.get(Config.COMPRESSION_QUALITY);
            for (int level = 0; level < inputs.length; level++) {
                Level in = inputs[level];
                if (in == null) {
                    continue;
                }
                long start = System.nanoTime();
                ByteBuffer blocks = CompressionPipeline.compressBlocking("animation", in.rgba(), in.width(), in.height(), target, quality, level);
                if (TesseraSelfTest.ENABLED) {
                    AnimationStats.addBest(System.nanoTime() - start);
                }
                if (blocks != null) {
                    best[level] = blocks;
                }
            }
            AnimationWorker.handOff(() -> apply.accept(best));
        });
    }

    static ByteBuffer copyOf(ByteBuffer rgba) {
        ByteBuffer copy = ByteBuffer.allocateDirect(rgba.remaining()).order(ByteOrder.LITTLE_ENDIAN);
        copy.put(rgba.duplicate()).flip();
        return copy;
    }
}
