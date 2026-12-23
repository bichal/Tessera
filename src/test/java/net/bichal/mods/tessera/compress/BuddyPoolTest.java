package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuddyPoolTest {

    private static final int WIDTH = 1024, HEIGHT = 768, LARGEST = 256;

    @Test
    void nothingOverlapsAndEverythingComesBack() {
        BuddyPool pool = new BuddyPool(WIDTH, HEIGHT, 16, LARGEST);
        Random random = new Random(11);
        boolean[] used = new boolean[WIDTH / 16 * (HEIGHT / 16)];
        List<long[]> taken = new ArrayList<>();
        for (int step = 0; step < 20_000; step++) {
            if (random.nextInt(5) < 3) {
                int size = 16 << random.nextInt(5);
                long square = pool.take(size);
                if (square >= 0) {
                    mark(used, square, size, true);
                    taken.add(new long[]{square, size});
                }
            } else if (!taken.isEmpty()) {
                long[] one = taken.remove(random.nextInt(taken.size()));
                mark(used, one[0], (int) one[1], false);
                pool.give(one[0], (int) one[1]);
            }
        }
        for (long[] one : taken) {
            pool.give(one[0], (int) one[1]);
        }
        for (int i = 0; i < WIDTH / LARGEST * (HEIGHT / LARGEST); i++) {
            assertTrue(pool.take(LARGEST) >= 0, "the squares did not become whole again");
        }
        assertEquals(-1, pool.take(16));
    }

    private static void mark(boolean[] used, long square, int size, boolean now) {
        int x = BuddyPool.x(square), y = BuddyPool.y(square);
        assertEquals(0, (x | y) % size);
        assertTrue(x + size <= WIDTH && y + size <= HEIGHT);
        for (int row = y / 16; row < (y + size) / 16; row++) {
            for (int column = x / 16; column < (x + size) / 16; column++) {
                assertEquals(!now, used[row * (WIDTH / 16) + column], "taken twice");
                used[row * (WIDTH / 16) + column] = now;
            }
        }
    }
}
