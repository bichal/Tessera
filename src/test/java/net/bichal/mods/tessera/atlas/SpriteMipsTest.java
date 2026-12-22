package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.config.MipFilter;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SpriteMipsTest {

    private interface Filter {
        void run(long[] levels, int[] layout, float[] weights);
    }

    /** Every level of an image, the first one as it is afterwards. */
    private static byte[][] levels(byte[] base, int width, int height, int fw, int fh, int count, float[] weights, int flags,
                                   Filter filter) {
        ByteBuffer[] buffers = new ByteBuffer[count];
        long[] addresses = new long[count];
        try {
            for (int l = 0; l < count; l++) {
                buffers[l] = MemoryUtil.memCalloc((width >> l) * (height >> l) * 4);
                addresses[l] = MemoryUtil.memAddress(buffers[l]);
            }
            buffers[0].put(0, base);
            filter.run(addresses, new int[]{width, height, fw, fh, flags}, weights);
            byte[][] result = new byte[count][];
            for (int l = 0; l < count; l++) {
                result[l] = new byte[buffers[l].capacity()];
                buffers[l].get(0, result[l]);
            }
            return result;
        } finally {
            for (ByteBuffer buffer : buffers) {
                MemoryUtil.memFree(buffer);
            }
        }
    }

    private static byte[] noise(int width, int height, int seed, int alphas) {
        Random random = new Random(seed);
        byte[] rgba = new byte[width * height * 4];
        random.nextBytes(rgba);
        for (int i = 3; i < rgba.length; i += 4) {
            rgba[i] = switch (alphas) {
                case 0 -> -1;
                case 1 -> (byte) (random.nextInt(5) < 2 ? 0 : 255);
                default -> rgba[i];
            };
        }
        return rgba;
    }

    @Test
    void nativeAndJavaAgree() {
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform; run the native build first");
        // Width, height, frame width, frame height, levels.
        int[][] sizes = {{16, 16, 16, 16, 5}, {16, 64, 16, 16, 5}, {64, 96, 32, 32, 6}, {48, 40, 24, 8, 4}, {128, 128, 128, 128, 2},
                {16, 40, 16, 16, 4}};
        for (MipFilter filter : MipFilter.values()) {
            for (int sharpness : new int[]{0, 4, 10}) {
                float[] weights = SpriteMips.weights(filter, sharpness);
                for (int[] size : sizes) {
                    for (int alphas = 0; alphas < 3; alphas++) {
                        for (int flags = 0; flags < 4; flags++) {
                            byte[] base = noise(size[0], size[1], size[0] + alphas, alphas);
                            byte[][] java = levels(base, size[0], size[1], size[2], size[3], size[4], weights, flags, SpriteMips::filterInJava);
                            byte[][] bridge = levels(base, size[0], size[1], size[2], size[3], size[4], weights, flags, SpriteMips::filter);
                            for (int l = 0; l < size[4]; l++) {
                                assertArrayEquals(java[l], bridge[l], filter + " " + sharpness + " " + size[0] + "x" + size[1]
                                        + " alphas " + alphas + " flags " + flags + " level " + l);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void weightsAddUpToOne() {
        for (MipFilter filter : MipFilter.values()) {
            for (int sharpness = 0; sharpness <= 10; sharpness++) {
                double sum = 0;
                for (float weight : SpriteMips.weights(filter, sharpness)) {
                    sum += 2 * weight;
                }
                assertEquals(1.0, sum, 1e-6, filter + " " + sharpness);
            }
        }
    }

    @Test
    void aFlatColourStaysAsItIs() {
        for (int value = 0; value < 256; value++) {
            byte[] base = new byte[16 * 16 * 4];
            for (int i = 0; i < base.length; i += 4) {
                base[i] = (byte) value;
                base[i + 1] = (byte) (255 - value);
                base[i + 2] = (byte) (value / 2);
                base[i + 3] = -1;
            }
            byte[][] levels = levels(base, 16, 16, 16, 16, 5, SpriteMips.weights(MipFilter.LANCZOS, 10), 3, SpriteMips::filter);
            for (byte[] level : levels) {
                for (int i = 0; i < level.length; i++) {
                    assertEquals(base[i & 3], level[i]);
                }
            }
        }
    }

    /** Black and white in equal parts are as bright from afar as sRGB 188, not 128. */
    @Test
    void averagesInLinearLight() {
        byte[] base = new byte[16 * 16 * 4];
        for (int i = 0; i < 256; i++) {
            byte value = (byte) ((i ^ i >> 4) & 1) == 0 ? 0 : (byte) 255;
            base[i * 4] = base[i * 4 + 1] = base[i * 4 + 2] = value;
            base[i * 4 + 3] = -1;
        }
        byte[][] levels = levels(base, 16, 16, 16, 16, 2, SpriteMips.weights(MipFilter.BOX, 0), 0, SpriteMips::filter);
        assertEquals(188, levels[1][0] & 0xFF);
    }

    /** One frame red, the next green: no level of either has any of the other's colour. */
    @Test
    void framesDoNotMix() {
        byte[] base = new byte[16 * 32 * 4];
        for (int i = 0; i < 16 * 32; i++) {
            base[i * 4 + (i < 256 ? 0 : 1)] = -1;
            base[i * 4 + 3] = -1;
        }
        byte[][] levels = levels(base, 16, 32, 16, 16, 5, SpriteMips.weights(MipFilter.KAISER, 0), 0, SpriteMips::filter);
        for (byte[] level : levels) {
            for (int i = 0; i < level.length / 4; i++) {
                boolean first = i < level.length / 8;
                assertEquals(first ? -1 : 0, level[i * 4]);
                assertEquals(first ? 0 : -1, level[i * 4 + 1]);
            }
        }
    }

    @Test
    void cutoutsKeepTheirCoverageAndTakeNoInvisibleColour() {
        int size = 64;
        Random random = new Random(7);
        for (double share : new double[]{0.3, 0.5, 0.8}) {
            byte[] base = new byte[size * size * 4];
            int drawn = 0;
            for (int i = 0; i < size * size; i++) {
                boolean visible = random.nextDouble() < share;
                base[i * 4] = visible ? (byte) 40 : -1; // invisible ones are white
                base[i * 4 + 1] = visible ? (byte) 160 : -1;
                base[i * 4 + 2] = visible ? (byte) 30 : -1;
                base[i * 4 + 3] = (byte) (visible ? 255 : 0);
                drawn += visible ? 1 : 0;
            }
            byte[][] levels = levels(base, size, size, size, size, 4, SpriteMips.weights(MipFilter.KAISER, 0),
                    SpriteMips.KEEP_COVERAGE | SpriteMips.FILL_BASE, SpriteMips::filter);
            for (byte[] level : levels) {
                int here = 0, texels = level.length / 4;
                for (int i = 0; i < texels; i++) {
                    here += (level[i * 4 + 3] & 0xFF) >= 128 ? 1 : 0;
                    assertEquals(40, level[i * 4] & 0xFF, 1);
                    assertEquals(160, level[i * 4 + 1] & 0xFF, 1);
                }
                assertEquals((double) drawn / (size * size), (double) here / texels, 1.01 / texels + 0.002);
            }
            for (int i = 3; i < base.length; i += 4) {
                assertTrue(levels[0][i] == base[i], "the base level's alpha changed");
            }
        }
    }
}
