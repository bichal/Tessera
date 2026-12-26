package net.bichal.mods.tessera.atlas;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.MipFilter;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleUnaryOperator;

/**
 * {@code mipmapFilter}: the mip levels of a sprite, made as game engines make them when they import a texture.
 *
 * <ul>
 *   <li>In linear light, where the mean of two colours is as bright as the two seen from afar.</li>
 *   <li>With each texel's colour weighted by its alpha, so invisible ones do not tint the edges.</li>
 *   <li>With a filter over up to 12x12 texels ({@link MipFilter}) instead of 2x2, sharpened if asked to.</li>
 *   <li>With as much of a cutout texture drawn on every level as on the first: leaves and grass neither thin out
 *       nor fill up with distance.</li>
 *   <li>Each frame of an animation on its own, and each sprite: nothing bleeds from one into another.</li>
 * </ul>
 *
 * <p>The levels replace the game's in the sprite itself, before the atlas is put together: what is uploaded,
 * compressed, played as an animation or kept in the disk cache comes from them, and an atlas that is not compressed
 * has them too. The work is the native bridge's ({@code native/mip_kernel.cpp}); the Java here gives the same bytes.
 */
public final class SpriteMips {

    /** Keep the coverage of images that only have opaque and invisible texels. */
    public static final int KEEP_COVERAGE = 1;
    /** Give the base level's invisible texels the colour around them as well. */
    public static final int FILL_BASE = 2;

    /** kEncodeSteps in mip_kernel.h. */
    private static final int ENCODE_STEPS = 16384;
    private static final int MAX_LEVELS = 16;
    /** Texels of an enlarged image, all frames together: 16 MB. */
    static final long MAX_ENLARGED = 4L << 20;
    private static final float INVISIBLE = 1.0F / 512.0F;

    private static final AtomicInteger MADE = new AtomicInteger();
    private static final AtomicLong NANOS = new AtomicLong();

    private SpriteMips() {
    }

    /** sRGB bytes in linear light, and back. */
    private static final class Tables {
        static final FloatBuffer LINEAR = BufferUtils.createFloatBuffer(256);
        static final ByteBuffer ENCODED = BufferUtils.createByteBuffer(ENCODE_STEPS);
        static final float[] TO_LINEAR = new float[256];
        static final byte[] TO_BYTES = new byte[ENCODE_STEPS];

        static {
            for (int i = 0; i < 256; i++) {
                double value = i / 255.0;
                TO_LINEAR[i] = (float) (value <= 0.04045 ? value / 12.92 : StrictMath.pow((value + 0.055) / 1.055, 2.4));
            }
            for (int i = 0; i < ENCODE_STEPS; i++) {
                double value = i / (ENCODE_STEPS - 1.0);
                double encoded = value <= 0.0031308 ? value * 12.92 : 1.055 * StrictMath.pow(value, 1 / 2.4) - 0.055;
                TO_BYTES[i] = (byte) (int) (encoded * 255.0 + 0.5);
            }
            LINEAR.put(0, TO_LINEAR);
            ENCODED.put(0, TO_BYTES);
        }
    }

    // ---- the filters ----

    /**
     * The taps of a filter that halves an image, from the new texel's centre outwards; twice their sum is 1.
     *
     * @param sharpness 0 to 10: how much of the difference from a 4x4 mean is added on top
     */
    public static float[] weights(MipFilter filter, int sharpness) {
        double[] taps = switch (filter) {
            case GAME, BOX -> new double[]{1};
            case MITCHELL -> taps(4, SpriteMips::mitchell);
            case KAISER -> taps(6, SpriteMips::kaiser);
            case LANCZOS -> taps(6, x -> sinc(x) * sinc(x / 3));
        };
        normalize(taps);
        if (sharpness > 0) {
            double more = sharpness * 0.06;
            taps = Arrays.copyOf(taps, Math.max(2, taps.length));
            for (int i = 0; i < taps.length; i++) {
                taps[i] = (1 + more) * taps[i] - (i < 2 ? more * 0.25 : 0);
            }
            normalize(taps);
        }
        float[] weights = new float[taps.length];
        for (int i = 0; i < weights.length; i++) {
            weights[i] = (float) taps[i];
        }
        return weights;
    }

    private record Chosen(MipFilter filter, int sharpness, float[] weights) {
    }

    private static volatile Chosen chosen;

    /** {@link #weights} for the settings; worked out once, not for every sprite. */
    public static float[] weights() {
        MipFilter filter = Config.get(Config.MIPMAP_FILTER);
        // Only AtlasFit asks with the game's filter: Kaiser, as it is, is what it uses then.
        int sharpness = filter == MipFilter.GAME ? 0 : Config.get(Config.MIPMAP_SHARPNESS);
        Chosen now = chosen;
        if (now == null || now.filter() != filter || now.sharpness() != sharpness) {
            chosen = now = new Chosen(filter, sharpness, weights(filter == MipFilter.GAME ? MipFilter.KAISER : filter, sharpness));
        }
        return now.weights();
    }

    private static double[] taps(int count, DoubleUnaryOperator filter) {
        double[] taps = new double[count];
        for (int i = 0; i < count; i++) {
            taps[i] = filter.applyAsDouble((i + 0.5) / 2); // in texels of the new level
        }
        return taps;
    }

    private static void normalize(double[] taps) {
        double sum = 2 * Arrays.stream(taps).sum();
        for (int i = 0; i < taps.length; i++) {
            taps[i] /= sum;
        }
    }

    /** Mitchell and Netravali's, B = C = 1/3. */
    private static double mitchell(double x) {
        return x < 1 ? (7 * x * x * x - 12 * x * x + 16.0 / 3) / 6
                : x < 2 ? (-7.0 / 3 * x * x * x + 12 * x * x - 20 * x + 32.0 / 3) / 6 : 0;
    }

    /** A sinc under a Kaiser window three texels wide each way, alpha 4: NVIDIA's texture tools have the same. */
    private static double kaiser(double x) {
        double t = x / 3;
        return t >= 1 ? 0 : sinc(x) * bessel(4 * Math.sqrt(1 - t * t)) / bessel(4);
    }

    private static double sinc(double x) {
        return x == 0 ? 1 : StrictMath.sin(Math.PI * x) / (Math.PI * x);
    }

    /** The modified Bessel function of the first kind, order 0. */
    private static double bessel(double x) {
        double sum = 1, term = 1;
        for (int k = 1; k < 32; k++) {
            term *= x / (2 * k) * (x / (2 * k));
            sum += term;
        }
        return sum;
    }

    // ---- sprites ----

    /** Whether the settings ask for mip levels other than the game's. Any thread. */
    public static boolean enabled() {
        return Config.get(Config.MIPMAP_FILTER) != MipFilter.GAME;
    }

    /** Sprites whose levels were made here since the game started (self-test). */
    public static int made() {
        return MADE.get();
    }

    /** What they took, all threads together (self-test). */
    public static double millis() {
        return NANOS.get() / 1e6;
    }

    /**
     * The levels of a sprite that only has its first, up to {@code mipLevel}, as {@code SpriteContents} keeps them,
     * or null to have the game make them. Any thread, one sprite each.
     */
    public static NativeImage[] generate(SpriteContents contents, int mipLevel) {
        NativeImage[] have = contents.byMipLevel;
        long start = System.nanoTime();
        if (mipLevel <= 0 || have.length != 1 || !enabled()) {
            return null;
        }
        int flags = (Config.get(Config.MIPMAP_COVERAGE) ? KEEP_COVERAGE : 0) | FILL_BASE;
        NativeImage[] levels = halve(have[0], contents.width(), contents.height(), mipLevel, weights(), flags);
        if (levels != null) {
            MADE.incrementAndGet();
            NANOS.addAndGet(System.nanoTime() - start);
        }
        return levels;
    }

    /**
     * {@code image} followed by {@code count} levels, each half the size of the one before, or null when it cannot be
     * halved that often or read directly. The caller closes them.
     */
    public static NativeImage[] halve(NativeImage image, int frameWidth, int frameHeight, int count, float[] weights, int flags) {
        long base = GameSprites.texels(image);
        int width = image.getWidth(), height = image.getHeight();
        if (base == 0L || count <= 0 || count >= MAX_LEVELS || frameWidth <= 0 || frameHeight <= 0
                || ((width | height | frameWidth | frameHeight) & (1 << count) - 1) != 0
                || frameWidth > width || frameHeight > height) {
            return null;
        }
        NativeImage[] levels = new NativeImage[count + 1];
        long[] addresses = new long[count + 1];
        levels[0] = image;
        addresses[0] = base;
        boolean done = false;
        try {
            for (int i = 1; i <= count; i++) {
                levels[i] = new NativeImage(width >> i, height >> i, true);
                addresses[i] = GameSprites.texels(levels[i]);
                if (addresses[i] == 0L) {
                    return null;
                }
            }
            filter(addresses, new int[]{width, height, frameWidth, frameHeight, flags}, weights);
            done = true;
        } finally {
            for (int i = 1; i <= count && !done; i++) {
                if (levels[i] != null) {
                    levels[i].close();
                }
            }
        }
        return levels;
    }

    // ---- other sizes, for AtlasFit ----

    /** The image with every texel a square of {@code factor x factor}, or null when it cannot be. */
    public static NativeImage enlarge(NativeImage image, int factor) {
        long from = GameSprites.texels(image);
        int width = image.getWidth(), height = image.getHeight();
        if (from == 0L || (long) width * height * factor * factor > MAX_ENLARGED) {
            return null;
        }
        NativeImage large = new NativeImage(width * factor, height * factor, false);
        long to = GameSprites.texels(large);
        if (to == 0L) {
            large.close();
            return null;
        }
        long line = 4L * width * factor;
        for (int y = 0; y < height; y++) {
            long first = to + y * factor * line;
            for (int x = 0; x < width; x++) {
                int texel = MemoryUtil.memGetInt(from + ((long) y * width + x) * 4);
                for (int i = 0; i < factor; i++) {
                    MemoryUtil.memPutInt(first + ((long) x * factor + i) * 4, texel);
                }
            }
            for (int i = 1; i < factor; i++) {
                MemoryUtil.memCopy(first, first + i * line, line);
            }
        }
        return large;
    }

    /**
     * The image halved that many times, or null when it cannot be. One with only opaque and invisible texels stays that
     * way: the game looks at them to choose how a block is drawn.
     */
    public static NativeImage shrink(NativeImage image, int frameWidth, int frameHeight, int times) {
        NativeImage[] levels = halve(image, frameWidth, frameHeight, times, weights(), KEEP_COVERAGE);
        if (levels == null) {
            return null;
        }
        for (int i = 1; i < times; i++) {
            levels[i].close();
        }
        NativeImage small = levels[times];
        if (onlyOpaqueOrInvisible(image)) {
            ByteBuffer rgba = MemoryUtil.memByteBuffer(GameSprites.texels(small), small.getWidth() * small.getHeight() * 4);
            for (int i = 3; i < rgba.capacity(); i += 4) {
                rgba.put(i, (byte) (rgba.get(i) < 0 ? 255 : 0)); // 128 and up
            }
        }
        return small;
    }

    private static boolean onlyOpaqueOrInvisible(NativeImage image) {
        ByteBuffer rgba = MemoryUtil.memByteBuffer(GameSprites.texels(image), image.getWidth() * image.getHeight() * 4);
        for (int i = 3; i < rgba.capacity(); i += 4) {
            if (rgba.get(i) != 0 && rgba.get(i) != -1) {
                return false;
            }
        }
        return true;
    }

    // ---- the work ----

    /**
     * Fills in the levels after the first.
     *
     * @param levels address of each one's RGBA8 texels, without gaps
     * @param layout width and height of the image, width and height of a frame, and the flags above
     */
    public static void filter(long[] levels, int[] layout, float[] weights) {
        if (!AtlasKernel.filterSprite(levels, layout, weights, Tables.LINEAR, Tables.ENCODED)) {
            filterInJava(levels, layout, weights);
        }
    }

    // ---- the same as mip_kernel.cpp, step by step ----

    public static void filterInJava(long[] addresses, int[] layout, float[] weights) {
        int width = layout[0], height = layout[1], fw = layout[2], fh = layout[3], last = addresses.length - 1;
        byte[][] levels = new byte[addresses.length][];
        for (int l = 0; l <= last; l++) {
            levels[l] = new byte[(width >> l) * (height >> l) * 4];
        }
        MemoryUtil.memByteBuffer(addresses[0], levels[0].length).get(levels[0]);
        boolean cutout = (layout[4] & KEEP_COVERAGE) != 0 && isCutout(levels[0]);
        float[][] texels = new float[addresses.length][];
        for (int l = 0; l <= last; l++) {
            texels[l] = new float[(fw >> l) * (fh >> l) * 4];
        }
        float[] rows = new float[fw / 2 * fh * 4];
        for (int top = 0; top + fh <= height; top += fh) {
            for (int left = 0; left + fw <= width; left += fw) {
                long covered = read(levels[0], width, left, top, fw, fh, texels[0]);
                for (int l = 1; l <= last; l++) {
                    halve(texels[l - 1], fw >> l - 1, fh >> l - 1, weights, rows, texels[l]);
                    write(texels[l], fw >> l, fh >> l, levels[l], width >> l, left >> l, top >> l, cutout, covered, 2 * l);
                }
                fill(levels, texels, width, left, top, fw, fh, (layout[4] & FILL_BASE) != 0 ? 0 : 1);
            }
        }
        for (int l = 0; l <= last; l++) {
            MemoryUtil.memByteBuffer(addresses[l], levels[l].length).put(levels[l]);
        }
    }

    private static boolean isCutout(byte[] rgba) {
        boolean invisible = false;
        for (int i = 3; i < rgba.length; i += 4) {
            invisible |= rgba[i] == 0;
            if (rgba[i] != 0 && rgba[i] != -1) {
                return false;
            }
        }
        return invisible;
    }

    /** A frame as floats, its colours in linear light and multiplied by alpha; returns how many of its texels are drawn. */
    private static long read(byte[] rgba, int stride, int left, int top, int fw, int fh, float[] out) {
        float[] linear = Tables.TO_LINEAR;
        long covered = 0;
        int o = 0;
        for (int y = 0; y < fh; y++) {
            int in = ((top + y) * stride + left) * 4;
            for (int x = 0; x < fw; x++, in += 4, o += 4) {
                int a = rgba[in + 3] & 0xFF;
                float alpha = a * (1.0F / 255.0F);
                out[o] = linear[rgba[in] & 0xFF] * alpha;
                out[o + 1] = linear[rgba[in + 1] & 0xFF] * alpha;
                out[o + 2] = linear[rgba[in + 2] & 0xFF] * alpha;
                out[o + 3] = alpha;
                covered += a >= 128 ? 1 : 0;
            }
        }
        return covered;
    }

    private static int mirror(int i, int n) {
        i = Math.floorMod(i, 2 * n);
        return i < n ? i : 2 * n - 1 - i;
    }

    private static void halve(float[] src, int width, int height, float[] weights, float[] rows, float[] dst) {
        int w = width / 2, h = height / 2, taps = weights.length;
        for (int x = 0; x < w; x++) {
            for (int c = 0; c < 4; c++) {
                for (int y = 0; y < height; y++) {
                    rows[(y * w + x) * 4 + c] = 0;
                }
                for (int t = 0; t < taps; t++) {
                    int a = mirror(2 * x - t, width) * 4 + c, b = mirror(2 * x + 1 + t, width) * 4 + c;
                    for (int y = 0; y < height; y++) {
                        rows[(y * w + x) * 4 + c] += weights[t] * (src[y * width * 4 + a] + src[y * width * 4 + b]);
                    }
                }
            }
        }
        int line = w * 4;
        for (int y = 0; y < h; y++) {
            int out = y * line;
            Arrays.fill(dst, out, out + line, 0.0F);
            for (int t = 0; t < taps; t++) {
                int a = mirror(2 * y - t, height) * line, b = mirror(2 * y + 1 + t, height) * line;
                for (int i = 0; i < line; i++) {
                    dst[out + i] += weights[t] * (rows[a + i] + rows[b + i]);
                }
            }
            for (int i = out; i < out + line; i += 4) {
                float raw = Math.max(dst[i + 3], 0.0F), alpha = Math.min(raw, 1.0F);
                float scale = raw > 1.0F ? 1.0F / raw : 1.0F;
                dst[i + 3] = alpha;
                for (int c = 0; c < 3; c++) {
                    dst[i + c] = Math.min(Math.max(dst[i + c] * scale, 0.0F), alpha);
                }
            }
        }
    }

    private static byte encode(float value) {
        return Tables.TO_BYTES[(int) (value * (ENCODE_STEPS - 1) + 0.5F)];
    }

    private static void write(float[] in, int w, int h, byte[] rgba, int stride, int left, int top, boolean cutout,
                              long covered, int shift) {
        int[] histogram = new int[256];
        for (int y = 0; y < h; y++) {
            int out = ((top + y) * stride + left) * 4;
            for (int i = y * w * 4; i < (y + 1) * w * 4; i += 4, out += 4) {
                float alpha = in[i + 3];
                int stored = (int) (alpha * 255.0F + 0.5F);
                histogram[stored]++;
                if (alpha >= INVISIBLE) {
                    float scale = 1.0F / alpha;
                    for (int c = 0; c < 3; c++) {
                        rgba[out + c] = encode(Math.min(in[i + c] * scale, 1.0F));
                    }
                }
                rgba[out + 3] = (byte) stored;
            }
        }
        if (!cutout) {
            return;
        }
        // Moves the threshold to one half, where the game's shaders have it.
        int threshold = coverageThreshold(histogram, covered, shift);
        for (int y = 0; y < h; y++) {
            int out = ((top + y) * stride + left) * 4 + 3;
            for (int x = 0; x < w; x++, out += 4) {
                int a = rgba[out] & 0xFF, value = (a * 128 + threshold / 2) / threshold;
                rgba[out] = (byte) (a >= threshold ? Math.min(Math.max(value, 128), 255) : Math.min(value, 127));
            }
        }
    }

    /** The alpha from which on a texel is drawn when as large a share of them is as on the first level. */
    static int coverageThreshold(int[] histogram, long covered, int shift) {
        int best = 128;
        long least = Long.MAX_VALUE, drawn = 0;
        for (int alpha = 255; alpha > 0; alpha--) {
            if (histogram[alpha] == 0) {
                continue;
            }
            drawn += histogram[alpha];
            long off = Math.abs((drawn << shift) - covered);
            if (off <= least) {
                least = off;
                best = alpha;
            }
        }
        return covered < least ? 256 : best;
    }

    /** Invisible texels take the colour around them: that of the level above, from the smallest one down. */
    private static void fill(byte[][] levels, float[][] texels, int width, int left, int top, int fw, int fh, int first) {
        int last = levels.length - 1;
        float[] sum = new float[4];
        for (int i = 0; i < texels[last].length; i++) {
            sum[i & 3] += texels[last][i];
        }
        byte[] around = new byte[3];
        for (int c = 0; c < 3 && sum[3] >= INVISIBLE; c++) {
            around[c] = encode(Math.min(sum[c] / sum[3], 1.0F));
        }
        for (int l = last; l >= first; l--) {
            int w = fw >> l, h = fh >> l;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int out = (((top >> l) + y) * (width >> l) + (left >> l) + x) * 4;
                    if (l == 0 ? levels[0][out + 3] != 0 : texels[l][(y * w + x) * 4 + 3] >= INVISIBLE) {
                        continue;
                    }
                    if (l == last) {
                        System.arraycopy(around, 0, levels[l], out, 3);
                    } else {
                        int above = (((top >> l + 1) + y / 2) * (width >> l + 1) + (left >> l + 1) + x / 2) * 4;
                        System.arraycopy(levels[l + 1], above, levels[l], out, 3);
                    }
                }
            }
        }
    }

    /** Whether every texel is opaque or invisible. */
    public static boolean noneBetween(IntBuffer texels) {
        int[] row = new int[Math.min(1024, texels.remaining())];
        while (texels.hasRemaining()) {
            int count = Math.min(row.length, texels.remaining()), between = 0;
            texels.get(row, 0, count);
            for (int i = 0; i < count; i++) {
                between |= (row[i] >>> 24) + 1 & 0xFE; // 0 only for alpha 0 and 255
            }
            if (between != 0) {
                return false;
            }
        }
        return true;
    }
}
