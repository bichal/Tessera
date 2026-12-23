package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import java.nio.IntBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TexturePatchesTest {

    /** Gravel: every grain by itself, and blobs a few texels wide, which go on over the edges. */
    private static int[] noise(int size, long seed) {
        Random random = new Random(seed);
        double[] value = new double[size * size];
        for (int blob = 0; blob < 60; blob++) {
            double x = random.nextDouble() * size, y = random.nextDouble() * size, light = random.nextDouble() * 40 - 20, wide = size / 10.0;
            for (int i = 0; i < value.length; i++) {
                double dx = Math.abs(i % size - x), dy = Math.abs(i / size - y);
                dx = Math.min(dx, size - dx);
                dy = Math.min(dy, size - dy);
                value[i] += light * Math.exp(-(dx * dx + dy * dy) / (wide * wide));
            }
        }
        int[] texels = new int[value.length];
        for (int i = 0; i < texels.length; i++) {
            int light = (int) Math.max(0, Math.min(255, 98 + value[i] + random.nextInt(60)));
            texels[i] = 0xFF000000 | light << 16 | light << 8 | light;
        }
        return texels;
    }

    private static boolean covered(float[] patches, int cell, int way) {
        return ((int) patches[cell * TexturePatches.WAYS / 16] >> cell * TexturePatches.WAYS % 16 + way & 1) != 0;
    }

    @Test
    void theCutsAreNoRougherThanTheTexture() {
        for (int size : new int[]{16, 32, 64}) {
            int[] texels = noise(size, size);
            float[] patches = TexturePatches.cut(IntBuffer.wrap(texels), size, size);
            assertNotNull(patches, size + " texels");
            assertEquals(TexturePatches.FLOATS, patches.length);
            int n = Math.min(size, TexturePatches.CELLS), each = size / n;
            for (int way = 0; way < TexturePatches.WAYS; way++) {
                int middle = (int) patches[TexturePatches.FLOATS - 2 * TexturePatches.WAYS + way], corner = (int) patches[TexturePatches.FLOATS - TexturePatches.WAYS + way];
                assertTrue(middle > 0 && middle % 64 < n && middle / 64 < n && corner > 0 && corner % 64 < n && corner / 64 < n);
                assertTrue(covered(patches, n / 2 * n + n / 2, way) && covered(patches, 0, way), "the middle of a block and its corner are shifted");
                double[] sum = new double[2];
                int[] count = new int[2];
                int shifted = 0;
                for (int i = 0; i < n * n; i++) {
                    boolean own = covered(patches, i, way);
                    shifted += own ? 1 : 0;
                    for (int next : new int[]{i / n * n + (i + 1) % n, (i + n) % (n * n)}) {
                        int kind = own == covered(patches, next, way) ? 0 : 1;
                        sum[kind] += Math.abs(shown(texels, patches, size, n, each, i, way) - shown(texels, patches, size, n, each, next, way));
                        count[kind]++;
                    }
                }
                assertTrue(shifted > n * n / 3 && count[1] > 0, shifted + " cells are shifted");
                assertTrue(sum[1] / count[1] < 2.2 * sum[0] / count[0] + 4, size + ": " + sum[1] / count[1] + " along the cut, " + sum[0] / count[0] + " elsewhere");
            }
        }
    }

    /** The lightness of the first texel of a cell, as the shaders find it. */
    private static int shown(int[] texels, float[] patches, int size, int n, int each, int cell, int way) {
        int x = cell % n, y = cell / n;
        if (covered(patches, cell, way)) {
            boolean middle = Math.abs(x + 0.5 - n / 2.0) + Math.abs(y + 0.5 - n / 2.0) < n / 2.0;
            int shift = (int) patches[TexturePatches.FLOATS - (middle ? 2 : 1) * TexturePatches.WAYS + way];
            x = (x + shift % 64) % n;
            y = (y + shift / 64) % n;
        }
        return texels[y * each * size + x * each] & 255;
    }

    @Test
    void whatWouldShowACutIsLeftAlone() {
        int[] slope = new int[256], flat = new int[256], tile = new int[256];
        for (int i = 0; i < 256; i++) {
            slope[i] = 0xFF000000 | i % 16 * 15 * 0x10101;
            flat[i] = 0xFF7F7F7F;
            tile[i] = i % 16 == 0 || i < 16 ? 0xFF202020 : 0xFFC0C0C0;
        }
        assertNull(TexturePatches.cut(IntBuffer.wrap(slope), 16, 16), "it does not go on over its edge");
        assertNull(TexturePatches.cut(IntBuffer.wrap(flat), 16, 16), "nothing to shift");
        assertNull(TexturePatches.cut(IntBuffer.wrap(tile), 16, 16), "a joint would end in the middle of a tile");
        assertNull(TexturePatches.cut(IntBuffer.wrap(new int[16 * 32]), 16, 32));
    }
}
