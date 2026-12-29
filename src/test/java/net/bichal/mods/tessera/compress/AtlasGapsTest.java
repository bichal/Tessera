package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasGapsTest {

    /** Every texel is either of a rectangle or of exactly one gap. */
    @Test
    void gapsAreWhatIsLeft() {
        Random random = new Random(7);
        for (int run = 0; run < 200; run++) {
            int width = 64, height = 48;
            int[][] taken = new int[random.nextInt(12)][];
            int[][] count = new int[height][width];
            for (int i = 0; i < taken.length; i++) {
                int x = random.nextInt(width), y = random.nextInt(height);
                taken[i] = new int[]{x, y, Math.min(width, x + 1 + random.nextInt(24)), Math.min(height, y + 1 + random.nextInt(24))};
            }
            for (int[] gap : AtlasGaps.between(taken, width, height)) {
                assertTrue(gap[0] < gap[2] && gap[1] < gap[3]);
                for (int y = gap[1]; y < gap[3]; y++) {
                    for (int x = gap[0]; x < gap[2]; x++) {
                        count[y][x]++;
                    }
                }
            }
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int column = x, row = y;
                    boolean covered = java.util.Arrays.stream(taken).anyMatch(r -> column >= r[0] && column < r[2] && row >= r[1] && row < r[3]);
                    assertEquals(covered ? 0 : 1, count[y][x]);
                }
            }
        }
    }

    @Test
    void oneGapBesideAColumn() {
        assertEquals(1, AtlasGaps.between(new int[][]{{0, 0, 16, 16}, {0, 16, 16, 32}}, 64, 32).size());
        assertEquals(0, AtlasGaps.between(new int[][]{{0, 0, 64, 32}}, 64, 32).size());
    }
}
