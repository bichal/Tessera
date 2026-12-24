package net.bichal.mods.tessera.compress.software;

import net.bichal.mods.tessera.util.ParallelWork;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * ASTC LDR 4x4 in plain Java, where the native astc-encoder cannot be loaded: above all Android launchers, whose bionic
 * libc does not take the bundled glibc library. The same algorithm as the GPU's encoder ({@code gpu/astc.glsl}).
 *
 * <p>A block of a single colour is exact. For any other these are tried, and the one with the smallest error is kept:
 * <ul>
 *   <li>opaque: a line of RGB colours, 192 levels per channel of its ends and 16 weights; or two of them, each for its
 *       part of the block, 40 levels and 4 weights;</li>
 *   <li>the others: a line of RGBA colours, 192 levels and 8 weights; one of RGB and alpha on its own, 48 levels and 4
 *       weights each; or two of RGBA, each for its part of the block, 16 levels and 4 weights.</li>
 * </ul>
 * Texels do not cross the cutout threshold while one of the two weights next to where they fall on the line keeps them on
 * their side.
 */
public final class SoftwareAstcEncoder {

    private static final int TEXELS = BlockMath.BLOCK_TEXELS;
    private static final float CUTOUT = 26, CROSS_PENALTY = 1 << 20, WORST = 1e30F;
    /** An opaque texel that comes back below 255 shows on translucent render types; worth some colour error. */
    private static final float OPAQUE_PENALTY = 256;
    /** What the colour of a texel with alpha 0 counts for, next to one that can be seen: filtering mixes it into the edges. */
    private static final float HIDDEN_SHARE = 0.125F;
    /** How many ways of cutting the block in two are tried in full, and the squared error below which none is. */
    private static final int SHAPES_TRIED = 3;
    private static final float GOOD_ENOUGH = 16;
    /** Blocks one worker takes at a time. */
    private static final int CHUNK = 256;

    /** The ways of cutting a block in two that are closest to BC7's 64, by the number the format has for each. */
    private static final int[] SEEDS = {
            28, 20, 16, 29, 91, 9, 107, 72, 149, 204, 50, 114, 496, 17, 78, 39, 993, 252, 828, 43, 156, 116, 210, 476,
            273, 684, 359, 159, 49, 246, 293, 99, 195, 694, 966, 14, 938, 547, 898, 713, 341, 174, 329, 730, 811, 302, 727, 144,
            326, 76, 418, 655, 524, 958, 724, 115, 471, 478, 23, 207, 578, 964, 25, 231};
    /** For each of them, 1 for the texels in the second part. */
    private static final float[][] SECOND = new float[SEEDS.length][TEXELS];

    private static final Levels L192 = new Levels(6, 3), L48 = new Levels(4, 3), L40 = new Levels(3, 5), L16 = new Levels(4, 1);
    /** The bits that five base-3 digits, or three base-5 ones, are written as. */
    private static final int[] TRITS = new int[243], QUINTS = new int[125];

    static {
        for (int shape = 0; shape < SEEDS.length; shape++) {
            for (int i = 0; i < TEXELS; i++) {
                SECOND[shape][i] = inSecondPart(SEEDS[shape], i & 3, i >> 2) ? 1 : 0;
            }
        }
        for (int bits = 255; bits >= 0; bits--) {
            TRITS[digitsOfTrits(bits)] = bits;
        }
        for (int bits = 127; bits >= 0; bits--) {
            QUINTS[digitsOfQuints(bits)] = bits;
        }
    }

    private SoftwareAstcEncoder() {
    }

    /** The blocks of an RGBA8 image, in a direct buffer. */
    public static ByteBuffer encode(ByteBuffer rgba8, int width, int height) {
        int blocksX = BlockMath.blocksAcross(width), blocks = blocksX * BlockMath.blocksAcross(height);
        ByteBuffer out = ByteBuffer.allocateDirect(blocks * 16).order(ByteOrder.LITTLE_ENDIAN);
        ParallelWork.forEach((blocks + CHUNK - 1) / CHUNK, chunk -> {
            Encoder encoder = new Encoder();
            for (int i = chunk * CHUNK, end = Math.min(blocks, i + CHUNK); i < end; i++) {
                BlockMath.readBlock(rgba8, width, height, i % blocksX, i / blocksX, encoder.rgba);
                encoder.encode();
                out.putLong(i * 16, encoder.low).putLong(i * 16 + 8, encoder.high);
            }
        });
        return out;
    }

    // ---- what the format says ----

    /** How the ends of a line are written: some bits, and a digit in base 3 or 5 above them. */
    private static final class Levels {
        final int bits, base;
        /** The code closest to a value, and the value a code decodes to. */
        final int[] code = new int[256];
        final float[] value;

        Levels(int bits, int base) {
            this.bits = bits;
            this.base = base;
            value = new float[base << bits];
            for (int i = 0; i < value.length; i++) {
                value[i] = decoded(i);
            }
            for (int v = 0; v < 256; v++) {
                for (int i = 1; i < value.length; i++) {
                    if (Math.abs(value[i] - v) < Math.abs(value[code[v]] - v)) {
                        code[v] = i;
                    }
                }
            }
        }

        /** The digit is spread over 0 to 255, and the lowest bit mirrors the scale. */
        private int decoded(int code) {
            if (base == 1) {
                return code * 17;
            }
            int mirror = (code & 1) * 511, rest = code >> 1 & (1 << bits - 1) - 1;
            int scale = bits == 6 ? 5 : bits == 4 ? 22 : 26;
            int spread = bits == 6 ? rest << 4 | rest >> 4 : bits == 4 ? rest << 6 | rest : rest << 7 | rest << 1 | rest >> 1;
            return mirror & 128 | ((code >> bits) * scale + spread ^ mirror) >> 2;
        }
    }

    /** The format's hash of a seed, for two parts and blocks of fewer than 31 texels. */
    private static boolean inSecondPart(int seed, int x, int y) {
        int r = seed + 1024;
        r ^= r >>> 15;
        r -= r << 17;
        r += r << 7;
        r += r << 4;
        r ^= r >>> 5;
        r += r << 16;
        r ^= r >>> 7;
        r ^= r >>> 3;
        r ^= r << 6;
        r ^= r >>> 17;
        int one = (seed & 2) != 0 ? 4 : 5, odd = (seed & 1) != 0 ? 5 : one, even = (seed & 1) != 0 ? one : 5;
        int a = squared(r) >> even, b = squared(r >>> 4) >> odd, c = squared(r >>> 8) >> even, d = squared(r >>> 12) >> odd;
        return (2 * (a * x + b * y) + (r >>> 14) & 63) < (2 * (c * x + d * y) + (r >>> 10) & 63);
    }

    private static int squared(int bits) {
        return (bits & 15) * (bits & 15);
    }

    /** The number in base 3 that eight bits stand for. */
    private static int digitsOfTrits(int t) {
        int c, t0, t1, t2, t3, t4;
        if ((t >> 2 & 7) == 7) {
            c = (t >> 5) << 2 | t & 3;
            t4 = t3 = 2;
        } else {
            c = t & 31;
            boolean last = (t >> 5 & 3) == 3;
            t4 = last ? 2 : t >> 7;
            t3 = last ? t >> 7 : t >> 5 & 3;
        }
        if ((c & 3) == 3) {
            t2 = 2;
            t1 = c >> 4;
            t0 = c >> 2 & 2 | c >> 2 & ~(c >> 3) & 1;
        } else if ((c >> 2 & 3) == 3) {
            t2 = t1 = 2;
            t0 = c & 3;
        } else {
            t2 = c >> 4;
            t1 = c >> 2 & 3;
            t0 = c & 2 | c & ~(c >> 1) & 1;
        }
        return t0 + 3 * (t1 + 3 * (t2 + 3 * (t3 + 3 * t4)));
    }

    /** The number in base 5 that seven bits stand for. */
    private static int digitsOfQuints(int q) {
        if ((q >> 1 & 3) == 3 && (q >> 5 & 3) == 0) {
            int low = q & 1;
            return 24 + 25 * (low << 2 | (q >> 4 & ~low & 1) << 1 | q >> 3 & ~low & 1);
        }
        boolean last = (q >> 1 & 3) == 3;
        int q2 = last ? 4 : q >> 5 & 3, c = last ? (q >> 3 & 3) << 3 | (~(q >> 5) & 3) << 1 | q & 1 : q & 31;
        boolean middle = (c & 7) == 5;
        return (middle ? c >> 3 : c & 7) + 5 * (middle ? 4 : c >> 3) + 25 * q2;
    }

    // ---- a block ----

    /** A line through colours: the codes of its two ends, and how far along it each texel is. */
    private static final class Line {
        final int[] lo = new int[4], hi = new int[4];
    }

    /** A way of writing the block. */
    private static final class Candidate {
        final Line[] lines = {new Line(), new Line()};
        final int[] weights = new int[TEXELS], alphas = new int[TEXELS];
        float error;
        /** Of the two parts, or -1 for one. */
        int shape;
        boolean alphaApart;

        void start(int shape, boolean alphaApart) {
            this.shape = shape;
            this.alphaApart = alphaApart;
            error = 0;
            Arrays.fill(weights, 0);
        }
    }

    /** One worker's scratch space. */
    private static final class Encoder {

        final int[] rgba = new int[TEXELS * 4];
        /** The block, from its first bit on. */
        long low, high;

        private final float[][] texels = new float[4][TEXELS];
        private final float[] shown = new float[TEXELS], all = new float[TEXELS], first = new float[TEXELS];
        private float least, most;
        private Candidate best = new Candidate(), tried = new Candidate();
        private final float[] residuals = new float[SEEDS.length];

        private final float[][] share = new float[4][TEXELS], from = new float[4][TEXELS], cov = new float[4][4];
        private final float[] along = new float[TEXELS], norm = new float[TEXELS], weight = new float[TEXELS], bestWeight = new float[TEXELS];
        private final float[][] steps = new float[2][TEXELS], errors = new float[2][TEXELS];

        Encoder() {
            Arrays.fill(all, 1);
        }

        void encode() {
            boolean flat = true;
            for (int i = 4; i < rgba.length; i++) {
                flat &= rgba[i] == rgba[i & 3];
            }
            if (flat) {
                low = 0xFFFFFFFFFFFFFDFCL; // a block of one colour, with nothing said of what is around it
                high = rgba[0] * 257L | rgba[1] * 257L << 16 | rgba[2] * 257L << 32 | rgba[3] * 257L << 48;
                return;
            }
            least = 255;
            most = 0;
            for (int i = 0; i < TEXELS; i++) {
                for (int c = 0; c < 4; c++) {
                    texels[c][i] = rgba[i * 4 + c];
                }
                float alpha = texels[3][i];
                least = Math.min(least, alpha);
                most = Math.max(most, alpha);
                shown[i] = alpha == 0 ? HIDDEN_SHARE : 1;
            }
            boolean opaque = least == 255;
            int channels = opaque ? 3 : 4;

            best.start(-1, false);
            best.error = fitLine(best, 0, all, channels, L192, opaque ? 15 : 7);
            if (!opaque && best.error > 0) {
                tried.start(-1, true);
                tried.error = fitAlpha(tried);
                if (tried.error < best.error) {
                    tried.error += fitLine(tried, 0, all, 3, L48, 3);
                    keepBetter();
                }
            }
            if (best.error > GOOD_ENOUGH) {
                rankShapes();
                for (int i = 0; i < SHAPES_TRIED && best.error > GOOD_ENOUGH; i++) {
                    int shape = 0;
                    for (int s = 1; s < residuals.length; s++) {
                        shape = residuals[s] < residuals[shape] ? s : shape;
                    }
                    residuals[shape] = WORST;
                    for (int k = 0; k < TEXELS; k++) {
                        first[k] = 1 - SECOND[shape][k];
                    }
                    tried.start(shape, false);
                    tried.error = fitLine(tried, 0, first, channels, opaque ? L40 : L16, 3);
                    if (tried.error < best.error) {
                        tried.error += fitLine(tried, 1, SECOND[shape], channels, opaque ? L40 : L16, 3);
                        keepBetter();
                    }
                }
            }
            write(best, opaque);
        }

        private void keepBetter() {
            if (tried.error < best.error) {
                Candidate worse = best;
                best = tried;
                tried = worse;
            }
        }

        /**
         * Fits a line to the texels whose {@code in} is 1, and writes how far along it they are.
         *
         * @param channels 3 for the colour alone, 4 with alpha
         * @param top      the largest weight: 3, 7 or 15
         * @return the squared error
         */
        private float fitLine(Candidate to, int part, float[] in, int channels, Levels levels, int top) {
            Line line = to.lines[part];
            float[] mean = new float[4], axis = new float[4], lo = new float[4], hi = new float[4];
            for (int c = 0; c < channels; c++) {
                float[] texel = texels[c], counts = share[c], off = from[c];
                float sum = 0, total = 1e-6F;
                for (int i = 0; i < TEXELS; i++) {
                    counts[i] = c < 3 ? in[i] * shown[i] : in[i];
                    sum += texel[i] * counts[i];
                    total += counts[i];
                }
                mean[c] = sum / total;
                for (int i = 0; i < TEXELS; i++) {
                    off[i] = (texel[i] - mean[c]) * counts[i];
                }
            }
            int widest = 0;
            for (int a = 0; a < channels; a++) {
                for (int b = a; b < channels; b++) {
                    float sum = 0;
                    for (int i = 0; i < TEXELS; i++) {
                        sum += from[a][i] * from[b][i];
                    }
                    cov[a][b] = cov[b][a] = sum;
                }
                widest = cov[a][a] > cov[widest][widest] ? a : widest;
            }
            // From the row of the channel that varies most: the main axis is never at right angles to it.
            System.arraycopy(cov[widest], 0, axis, 0, channels);
            for (int round = 0; round < 4; round++) {
                float[] next = new float[4];
                float length = 0;
                for (int a = 0; a < channels; a++) {
                    for (int b = 0; b < channels; b++) {
                        next[a] += cov[a][b] * axis[b];
                    }
                    length += next[a] * next[a];
                }
                length = Math.max((float) Math.sqrt(length), 1e-9F);
                for (int a = 0; a < channels; a++) {
                    axis[a] = next[a] / length;
                }
            }
            float start = 0, end = 0;
            for (int i = 0; i < TEXELS; i++) {
                float at = 0;
                for (int c = 0; c < channels; c++) {
                    at += from[c][i] * axis[c];
                }
                start = Math.min(start, at);
                end = Math.max(end, at);
            }
            for (int c = 0; c < channels; c++) {
                lo[c] = clamp(mean[c] + axis[c] * start);
                hi[c] = clamp(mean[c] + axis[c] * end);
            }

            float bestError = WORST;
            for (int pass = 0; pass < 3 && bestError > 0; pass++) {
                if (pass > 0) {
                    refit(channels, top, lo, hi);
                }
                float error = weigh(in, channels, levels, top, lo, hi);
                if (error < bestError) {
                    bestError = error;
                    System.arraycopy(weight, 0, bestWeight, 0, TEXELS);
                    for (int c = 0; c < channels; c++) {
                        line.lo[c] = levels.code[(int) (lo[c] + 0.5F)];
                        line.hi[c] = levels.code[(int) (hi[c] + 0.5F)];
                    }
                }
            }
            for (int i = 0; i < TEXELS; i++) {
                to.weights[i] += (int) (bestWeight[i] * in[i]);
            }
            return bestError;
        }

        /** The better of the two weights around where each texel falls on the line, into {@link #weight}; the error of all. */
        private float weigh(float[] in, int channels, Levels levels, int top, float[] lo, float[] hi) {
            Arrays.fill(along, 0);
            Arrays.fill(norm, 1e-6F);
            for (int c = 0; c < channels; c++) {
                float e0 = levels.value[levels.code[(int) (lo[c] + 0.5F)]], d = levels.value[levels.code[(int) (hi[c] + 0.5F)]] - e0;
                float[] texel = texels[c], counts = share[c];
                for (int i = 0; i < TEXELS; i++) {
                    along[i] += (texel[i] - e0) * counts[i] * d;
                    norm[i] += d * counts[i] * d;
                }
            }
            for (int i = 0; i < TEXELS; i++) {
                steps[0][i] = (int) (Math.min(Math.max(along[i] / norm[i], 0), 1) * top);
                steps[1][i] = Math.min(steps[0][i] + 1, top);
            }
            for (int side = 0; side < 2; side++) {
                float[] step = steps[side], error = errors[side];
                Arrays.fill(error, 0);
                for (int c = 0; c < channels; c++) {
                    int e0 = (int) levels.value[levels.code[(int) (lo[c] + 0.5F)]] * 257, d = (int) levels.value[levels.code[(int) (hi[c] + 0.5F)]] * 257 - e0;
                    float[] texel = texels[c], counts = share[c];
                    for (int i = 0; i < TEXELS; i++) {
                        float got = e0 * 64 + d * unquantized((int) step[i], top) + 32 >> 14;
                        error[i] += (got - texel[i]) * (got - texel[i]) * counts[i];
                        if (c == 3) {
                            error[i] += penalty(got, texel[i]) * in[i];
                        }
                    }
                }
            }
            float sum = 0;
            for (int i = 0; i < TEXELS; i++) {
                boolean second = errors[1][i] < errors[0][i];
                weight[i] = second ? steps[1][i] : steps[0][i];
                sum += second ? errors[1][i] : errors[0][i];
            }
            return sum;
        }

        /** The ends that suit the weights chosen best; one stays as it is where they do not determine it. */
        private void refit(int channels, int top, float[] lo, float[] hi) {
            for (int c = 0; c < channels; c++) {
                float vv = 0, vw = 0, ww = 0, x0 = 0, x1 = 0;
                for (int i = 0; i < TEXELS; i++) {
                    float w = weight[i] / top, v = 1 - w, counts = share[c][i];
                    vv += v * v * counts;
                    vw += v * w * counts;
                    ww += w * w * counts;
                    x0 += v * counts * texels[c][i];
                    x1 += w * counts * texels[c][i];
                }
                float det = vv * ww - vw * vw;
                if (Math.abs(det) > 1e-3F) {
                    lo[c] = clamp((ww * x0 - vw * x1) / det);
                    hi[c] = clamp((vv * x1 - vw * x0) / det);
                }
            }
        }

        /** Alpha on its own, from the least to the most there is; the squared error. */
        private float fitAlpha(Candidate to) {
            Line line = to.lines[0];
            line.lo[3] = L48.code[(int) least];
            line.hi[3] = L48.code[(int) most];
            int e0 = (int) L48.value[line.lo[3]] * 257, d = (int) L48.value[line.hi[3]] * 257 - e0;
            float sum = 0;
            for (int i = 0; i < TEXELS; i++) {
                float closest = WORST, alpha = texels[3][i];
                for (int k = 0; k < 4; k++) {
                    float got = e0 * 64 + d * unquantized(k, 3) + 32 >> 14, error = (got - alpha) * (got - alpha) + penalty(got, alpha);
                    if (error < closest) {
                        closest = error;
                        to.alphas[i] = k;
                    }
                }
                sum += closest;
            }
            return sum;
        }

        private static float penalty(float got, float alpha) {
            return ((got >= CUTOUT) != (alpha >= CUTOUT) ? CROSS_PENALTY : 0) + (alpha == 255 && got < 255 ? OPAQUE_PENALTY : 0);
        }

        /** A weight as the decoder takes it, 0 to 64. */
        private static int unquantized(int weight, int top) {
            int w = top == 15 ? weight * 4 + (weight >> 2) : top == 7 ? weight * 9 : weight * 21;
            return w > 32 ? w + 1 : w;
        }

        private static float clamp(float v) {
            return Math.min(Math.max(v, 0), 255);
        }

        /** What is left of the variance of each way of cutting the block, once the main axis of each part is taken out. */
        private void rankShapes() {
            float[] r = texels[0], g = texels[1], b = texels[2], a = texels[3];
            for (int shape = 0; shape < SEEDS.length; shape++) {
                float left = 0;
                for (int part = 0; part < 2; part++) {
                    float n = 0, sr = 0, sg = 0, sb = 0, sa = 0, rr = 0, gg = 0, bb = 0, aa = 0, rg = 0, rb = 0, gb = 0;
                    for (int i = 0; i < TEXELS; i++) {
                        float in = part == 1 ? SECOND[shape][i] : 1 - SECOND[shape][i], x = r[i] * in, y = g[i] * in, z = b[i] * in, w = a[i] * in;
                        n += in;
                        sr += x;
                        sg += y;
                        sb += z;
                        sa += w;
                        rr += x * x;
                        gg += y * y;
                        bb += z * z;
                        aa += w * w;
                        rg += x * y;
                        rb += x * z;
                        gb += y * z;
                    }
                    n = Math.max(n, 1);
                    rr = Math.max(rr - sr * sr / n, 0);
                    gg = Math.max(gg - sg * sg / n, 0);
                    bb = Math.max(bb - sb * sb / n, 0);
                    rg -= sr * sg / n;
                    rb -= sr * sb / n;
                    gb -= sg * sb / n;
                    boolean red = rr > Math.max(gg, bb), green = !red && gg > bb;
                    float x = red ? rr : green ? rg : rb, y = red ? rg : green ? gg : gb, z = red ? rb : green ? gb : bb, main = 0;
                    for (int round = 0; round < 3; round++) {
                        float nx = rr * x + rg * y + rb * z, ny = rg * x + gg * y + gb * z, nz = rb * x + gb * y + bb * z;
                        main = (x * nx + y * ny + z * nz) / Math.max(x * x + y * y + z * z, 1e-9F);
                        float scale = 1 / Math.max(Math.max(Math.abs(nx), Math.abs(ny)), Math.max(Math.abs(nz), 1e-6F));
                        x = nx * scale;
                        y = ny * scale;
                        z = nz * scale;
                    }
                    left += Math.max(rr + gg + bb - main, 0) + Math.max(aa - sa * sa / n, 0);
                }
                residuals[shape] = left;
            }
        }

        // ---- the bits ----

        private int at;

        private void put(long value, int count) {
            if (at < 64) {
                low |= value << at;
                high |= at + count > 64 ? value >>> 64 - at : 0;
            } else {
                high |= value << at - 64;
            }
            at += count;
        }

        private void write(Candidate c, boolean opaque) {
            boolean pair = c.shape >= 0;
            Levels levels = pair ? (opaque ? L40 : L16) : c.alphaApart ? L48 : L192;
            int bits = pair || c.alphaApart ? 2 : opaque ? 4 : 3, top = (1 << bits) - 1, channels = opaque ? 3 : 4;
            int count = 0;
            int[] ends = new int[16];
            boolean[] turned = new boolean[2]; // ends in the other order would mean another way of reading them
            for (int part = 0; part < (pair ? 2 : 1); part++) {
                int[] lo = c.lines[part].lo, hi = c.lines[part].hi;
                turned[part] = brightness(hi, levels) < brightness(lo, levels);
                for (int channel = 0; channel < channels; channel++) {
                    ends[count++] = turned[part] ? hi[channel] : lo[channel];
                    ends[count++] = turned[part] ? lo[channel] : hi[channel];
                }
            }

            // The weights go from the last bit of the block backwards.
            low = high = 0;
            at = 0;
            for (int i = 0; i < TEXELS; i++) {
                boolean turn = turned[pair ? (int) SECOND[c.shape][i] : 0];
                put(turn ? top - c.weights[i] : c.weights[i], bits);
                if (c.alphaApart) {
                    put(turn ? 3 - c.alphas[i] : c.alphas[i], 2);
                }
            }
            long weightsLow = Long.reverse(high), weightsHigh = Long.reverse(low);

            low = high = 0;
            at = 0;
            int kind = opaque ? 8 : 12; // RGB or RGBA ends
            // A 4x4 grid of weights, of two, three or four bits; bit 10 says that alpha has its own.
            int grid = c.alphaApart ? 0x442 : bits == 2 ? 0x042 : bits == 3 ? 0x053 : 0x242;
            if (pair) {
                put(grid | 1 << 11 | SEEDS[c.shape] << 13, 23);
                put(kind << 2, 6);
            } else {
                put(grid | kind << 13, 17);
            }
            putEnds(ends, count, levels);
            if (c.alphaApart) {
                low |= 3L << 62; // the second set of weights is alpha's
            }
            low |= weightsLow;
            high |= weightsHigh;
        }

        private static float brightness(int[] end, Levels levels) {
            return levels.value[end[0]] + levels.value[end[1]] + levels.value[end[2]];
        }

        /** Each one's bits, with those of its digit and its neighbours', written as one number, between. */
        private void putEnds(int[] ends, int count, Levels levels) {
            int together = levels.base == 3 ? 5 : levels.base == 5 ? 3 : 1;
            for (int first = 0; first < count; first += together) {
                int number = 0;
                for (int k = Math.min(together, count - first) - 1; k >= 0; k--) {
                    number = number * levels.base + (ends[first + k] >> levels.bits);
                }
                int digits = levels.base == 3 ? TRITS[number] : levels.base == 5 ? QUINTS[number] : 0;
                for (int k = 0; k < together && first + k < count; k++) {
                    put(ends[first + k] & (1 << levels.bits) - 1, levels.bits);
                    int taken = levels.base == 3 ? (k == 2 || k == 4 ? 1 : 2) : levels.base == 5 ? (k == 0 ? 3 : 2) : 0;
                    put(digits & (1 << taken) - 1, taken);
                    digits >>= taken;
                }
            }
        }
    }
}
