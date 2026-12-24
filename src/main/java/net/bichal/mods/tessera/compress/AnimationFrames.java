package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compress.AnimationReader.Timeline;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * What the frames of an animated sprite are and what they look like, shared by the precode and by
 * drawing: both name a frame by the same {@link #key} and get the same pixels for it, as the running
 * Minecraft version would draw them.
 */
final class AnimationFrames {

    /** How a version blends two frames. The order is the native bridge's (frame_kernel.h). */
    enum Blend {
        /** Up to 1.21.1: {@code InterpolationData.mix}, in double, alpha from the current frame. */
        MIX_DOUBLE,
        /** 1.21.2 to 1.21.10: {@code ARGB.lerp}, in float, alpha included. */
        LERP_FLOAT,
        /** From 1.21.11: the {@code animate_sprite_interpolate} shader. */
        SHADER
    }

    static final Blend BLEND =
            //? >=1.21.11 {
            /*Blend.SHADER;
            *///?} else if >=1.21.10 {
            /*Blend.LERP_FLOAT;
            *///?} else
            TesseraCompat.ARGB_PIXELS ? Blend.LERP_FLOAT : Blend.MIX_DOUBLE; // this build runs up to 1.21.4

    /** Mip levels a frame can have (Minecraft stops at 4; this leaves room). */
    static final int MAX_LEVELS = 16;

    /** Pixels of a sprite's mip images, ABGR, by level and coordinates. */
    @FunctionalInterface
    interface PixelSource {
        int abgr(int level, int x, int y);
    }

    /** One frame's pixels, as ABGR, at {@code (x, y)} of its region at a mip level. */
    @FunctionalInterface
    interface FramePixels {
        int abgr(int level, int x, int y);
    }

    private AnimationFrames() {
    }

    // ---- which frame ----

    /**
     * The blended step shown at {@code subFrame} of a frame lasting {@code time} ticks when it may take at
     * most {@code maxSteps} of them: the first tick of its step. Every tick is its own step while
     * {@code time} allows it.
     */
    static int step(int subFrame, int time, int maxSteps) {
        if (time <= maxSteps) {
            return subFrame;
        }
        long step = (long) subFrame * maxSteps / time;
        return (int) ((step * time + maxSteps - 1) / maxSteps);
    }

    /** How much of the next frame shows at {@code subFrame} of {@code time}, as this version computes it. */
    static double weight(int subFrame, int time) {
        return switch (BLEND) {
            case MIX_DOUBLE -> (double) subFrame / (double) time;
            case LERP_FLOAT -> (float) subFrame / (float) time;
            // drawToAtlas passes (int) (subFrame / time * 1000) to the shader, which divides by 1000.
            case SHADER -> (int) ((float) subFrame / time * 1000.0F) / 1000.0F;
        };
    }

    /** What an interpolated sprite shows at {@code subFrame} of entry {@code index} of its sequence. */
    static Frame blendAt(Timeline timeline, int index, int subFrame, int maxSteps) {
        int[] indices = timeline.indices();
        int current = indices[index];
        int next = indices[(index + 1) % indices.length];
        int time = Math.max(1, timeline.times()[index]);
        int row = timeline.rowSize();
        return new Frame(current % row, current / row, next % row, next / row,
                weight(step(subFrame, time, maxSteps), time), true);
    }

    /**
     * Whether the game draws a blend at {@code subFrame} of entry {@code index}. Up to 1.21.10 the first
     * tick of a frame uploads the frame itself, and nothing is blended between two equal ones; from 1.21.11
     * an interpolated sprite is blended every tick.
     */
    static boolean drawsBlend(Timeline timeline, int index, int subFrame) {
        int[] indices = timeline.indices();
        return BLEND == Blend.SHADER || subFrame > 0 && indices[index] != indices[(index + 1) % indices.length];
    }

    /** A region's place in its atlas, as a key. */
    static long place(int x, int y) {
        return (long) x << 32 | y & 0xFFFFFFFFL;
    }

    /** A frame on its own. */
    static Frame still(int column, int row) {
        return new Frame(column, row, column, row, 0.0, false);
    }

    /** A frame's identity within its sprite. Blended ones have the top bit set, the others never. */
    static long key(Frame frame) {
        long current = ((long) frame.column() << 32) | (frame.row() & 0xFFFFFFFFL);
        if (!frame.interpolated()) {
            return current;
        }
        long key = mix(mix(current) ^ (((long) frame.nextColumn() << 32) | (frame.nextRow() & 0xFFFFFFFFL)));
        return mix(key ^ Double.doubleToLongBits(frame.progress())) | Long.MIN_VALUE;
    }

    // ---- what it looks like ----

    /**
     * Where each pixel of a region reads its frame. From 1.21.11 frame textures are w x h with the sprite's
     * mip chain; animate_sprite.vsh stretches them over the padded region, and the clamp-to-edge sampler
     * fills the ring. Before, sprites have no padding and pixels map one to one.
     *
     * @param size    the sprite's width or height, without padding
     * @param padding its padding
     */
    static int[] texelMap(int level, int size, int padding) {
        int region = (size + 2 * padding) >> level;
        int texels = Math.max(1, size >> level);
        float stretch = (float) padding / size;
        int[] map = new int[Math.max(0, region)];
        for (int i = 0; i < map.length; i++) {
            if (BLEND == Blend.SHADER) {
                float uv = (i + 0.5F) / region;
                float tex = uv + stretch * (uv * 2.0F - 1.0F);
                map[i] = Math.max(0, Math.min(texels - 1, (int) Math.floor(tex * texels)));
            } else {
                map[i] = i;
            }
        }
        return map;
    }

    /** The pixels a frame draws over its sprite's (padded) region. */
    static FramePixels pixels(PixelSource images, int width, int height, int padding, Frame frame) {
        return new Pixels(images, width, height, padding, frame);
    }

    /**
     * Built for every sprite drawn each tick but read only when its blocks are not cached, so the texel
     * maps wait for the first read.
     */
    private static final class Pixels implements FramePixels {
        private final PixelSource images;
        private final int width, height, padding;
        private final Frame frame;
        private int[][] mapX, mapY;

        Pixels(PixelSource images, int width, int height, int padding, Frame frame) {
            this.images = images;
            this.width = width;
            this.height = height;
            this.padding = padding;
            this.frame = frame;
        }

        @Override
        public int abgr(int level, int px, int py) {
            if (mapX == null) {
                mapX = new int[MAX_LEVELS][];
                mapY = new int[MAX_LEVELS][];
            }
            if (mapX[level] == null) {
                mapX[level] = texelMap(level, width, padding);
                mapY[level] = texelMap(level, height, padding);
            }
            int tx = mapX[level][px];
            int ty = mapY[level][py];
            int current = images.abgr(level, ((frame.column() * width) >> level) + tx, ((frame.row() * height) >> level) + ty);
            if (!frame.interpolated()) {
                return current;
            }
            int next = images.abgr(level, ((frame.nextColumn() * width) >> level) + tx,
                    ((frame.nextRow() * height) >> level) + ty);
            return blend(BLEND, current, next, frame.progress());
        }
    }

    static int blend(Blend blend, int current, int next, double weight) {
        return switch (blend) {
            case MIX_DOUBLE -> {
                double d = 1.0 - weight;
                int out = current & 0xFF000000;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int channel = (int) (d * ((current >>> shift) & 0xFF) + (1.0 - d) * ((next >>> shift) & 0xFF));
                    out |= (channel & 0xFF) << shift;
                }
                yield out;
            }
            case LERP_FLOAT -> {
                float w = (float) weight;
                int out = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    int from = (current >>> shift) & 0xFF, to = (next >>> shift) & 0xFF;
                    out |= ((from + (int) Math.floor(w * (to - from))) & 0xFF) << shift;
                }
                yield out;
            }
            case SHADER -> {
                float w = (float) weight;
                int out = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    float a = ((current >>> shift) & 0xFF) / 255.0F;
                    float b = ((next >>> shift) & 0xFF) / 255.0F;
                    int c = Math.round((a * (1.0F - w) + b * w) * 255.0F);
                    out |= Math.max(0, Math.min(255, c)) << shift;
                }
                yield out;
            }
        };
    }

    // ---- content hashes ----

    /** What {@link #contentHash} starts from for an image of this size and format. */
    static long contentSeed(int width, int height, CompressionPipeline.Target target) {
        return 0x9E3779B97F4A7C15L ^ ((long) width << 32 | (long) height << 1 | target.ordinal());
    }

    /** 64-bit hash of an RGBA8 image's bytes, from the position of {@code rgba} (little-endian). */
    static long contentHash(ByteBuffer rgba, int width, int height, CompressionPipeline.Target target) {
        long hash = contentSeed(width, height, target);
        int base = rgba.position();
        int bytes = width * height * 4;
        int i = 0;
        for (; i + 8 <= bytes; i += 8) {
            hash = mix(hash ^ rgba.getLong(base + i));
        }
        for (; i < bytes; i++) {
            hash = mix(hash ^ (rgba.get(base + i) & 0xFFL));
        }
        return hash;
    }

    /** SplitMix64's finalizer: every input bit reaches every output bit. */
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Copies of some mip levels of a sprite's image, in one buffer: a reload may close the originals while
     * the background threads still read them.
     */
    record Images(ByteBuffer texels, int[] offsets, int[] widths, int[] heights) implements PixelSource {

        /** Levels {@code from} to {@code to} of {@code images} (render thread, while they are open). */
        static Images copy(com.mojang.blaze3d.platform.NativeImage[] images, int from, int to) {
            int[] offsets = new int[to + 1], widths = new int[to + 1], heights = new int[to + 1];
            int bytes = 0;
            for (int level = from; level <= to; level++) {
                offsets[level] = bytes;
                widths[level] = images[level].getWidth();
                heights[level] = images[level].getHeight();
                bytes += widths[level] * heights[level] * 4;
            }
            ByteBuffer texels = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
            for (int level = from; level <= to; level++) {
                TesseraCompat.copyImage(images[level], texels, offsets[level]);
            }
            return new Images(texels, offsets, widths, heights);
        }

        @Override
        public int abgr(int level, int x, int y) {
            return texels.getInt(offsets[level] + (y * widths[level] + x) * 4);
        }

        /** One level's texels, from the start of the buffer returned. */
        ByteBuffer level(int level) {
            return texels.slice(offsets[level], widths[level] * heights[level] * 4).order(ByteOrder.LITTLE_ENDIAN);
        }
    }
}
