package net.bichal.mods.tessera.atlas;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpriteOrderTest {

    private static final int COLUMNS = 32, COUNT = COLUMNS * COLUMNS;

    @Test
    void everySpriteGetsAPlaceOfItsSize() {
        Random random = new Random(3);
        int[] size = new int[COUNT], x = new int[COUNT], y = new int[COUNT];
        float[] features = new float[COUNT * SpriteOrder.FEATURES];
        for (int i = 0; i < COUNT; i++) {
            size[i] = random.nextInt(4) == 0 ? 32 : 16;
            x[i] = i % COLUMNS * 32;
            y[i] = i / COLUMNS * 32;
            for (int f = 0; f < 4; f++) {
                features[i * SpriteOrder.FEATURES + f] = random.nextInt(256);
            }
        }
        int[] takes = SpriteOrder.arrange(size, size, x, y, features, new boolean[COUNT]);
        int[] sorted = takes.clone();
        Arrays.sort(sorted);
        for (int i = 0; i < COUNT; i++) {
            assertEquals(i, sorted[i], "a place given twice");
            assertEquals(size[i], size[takes[i]], "a place of another size");
        }
        assertArrayEquals(takes, SpriteOrder.arrange(size, size, x, y, features, new boolean[COUNT]), "not the same twice");
    }

    /** Random colours, one texel each on the smallest level: the spread within its 4x4 blocks falls to a fraction. */
    @Test
    void neighboursLookAlike() {
        Random random = new Random(5);
        int[] size = new int[COUNT], x = new int[COUNT], y = new int[COUNT];
        float[] features = new float[COUNT * SpriteOrder.FEATURES];
        for (int i = 0; i < COUNT; i++) {
            size[i] = 16;
            x[i] = i % COLUMNS * 16;
            y[i] = i / COLUMNS * 16;
            for (int f = 0; f < 3; f++) {
                features[i * SpriteOrder.FEATURES + f] = random.nextInt(256);
            }
            features[i * SpriteOrder.FEATURES + 3] = 255;
        }
        int[] same = new int[COUNT];
        Arrays.setAll(same, i -> i);
        double before = spread(same, x, y, features), after = spread(SpriteOrder.arrange(size, size, x, y, features, new boolean[COUNT]), x, y, features);
        assertTrue(after < before / 10, before + " -> " + after);
    }

    /** Whatever shares its block with a sprite whose colour changes changes a little with it. */
    @Test
    void spritesThatChangeKeepToThemselves() {
        Random random = new Random(7);
        int[] size = new int[COUNT], x = new int[COUNT], y = new int[COUNT];
        float[] features = new float[COUNT * SpriteOrder.FEATURES];
        boolean[] changing = new boolean[COUNT];
        int count = 0;
        for (int i = 0; i < COUNT; i++) {
            // A bigger one where the first four would be: the blocks of the others still begin where they do in the atlas.
            size[i] = i == 0 ? 32 : 16;
            x[i] = i % COLUMNS * 16;
            y[i] = (i / COLUMNS + (i % COLUMNS < 2 && i > 0 ? 2 : 0)) * 16;
            changing[i] = i > 0 && random.nextInt(20) == 0;
            count += changing[i] ? 1 : 0;
            for (int f = 0; f < 4; f++) {
                features[i * SpriteOrder.FEATURES + f] = random.nextInt(256);
            }
        }
        int[] takes = SpriteOrder.arrange(size, size, x, y, features, changing);
        Set<Integer> theirs = new HashSet<>();
        for (int i = 0; i < COUNT; i++) {
            if (changing[i]) {
                theirs.add(y[takes[i]] / 64 << 16 | x[takes[i]] / 64);
            }
        }
        assertEquals((count + 15) / 16, theirs.size());
        for (int i = 0; i < COUNT; i++) {
            if (!changing[i] && theirs.contains(y[takes[i]] / 64 << 16 | x[takes[i]] / 64)) {
                assertTrue(features[i * SpriteOrder.FEATURES + 3] < 16, "a full one was put with them");
            }
        }
    }

    /** Mean squared distance of each sprite's colour from the mean of its block's sixteen. */
    private static double spread(int[] takes, int[] x, int[] y, float[] features) {
        int blocks = COLUMNS / 4 * (COLUMNS / 4);
        double[] sum = new double[blocks * 3], squares = new double[blocks * 3];
        for (int i = 0; i < COUNT; i++) {
            int block = y[takes[i]] / 64 * (COLUMNS / 4) + x[takes[i]] / 64;
            for (int c = 0; c < 3; c++) {
                double value = features[i * SpriteOrder.FEATURES + c];
                sum[block * 3 + c] += value;
                squares[block * 3 + c] += value * value;
            }
        }
        double total = 0;
        for (int i = 0; i < sum.length; i++) {
            total += squares[i] / 16 - sum[i] * sum[i] / 256;
        }
        return total / blocks;
    }
}
