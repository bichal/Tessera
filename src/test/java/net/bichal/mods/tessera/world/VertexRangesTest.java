package net.bichal.mods.tessera.world;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class VertexRangesTest {

    @Test
    void mergesBothNeighboursAndTrimsTheTail() {
        VertexRanges ranges = new VertexRanges();
        for (int i = 0; i < 4; i++) {
            assertEquals(i * 20, ranges.take(20));
        }
        ranges.release(0, 20);
        ranges.release(40, 20);
        ranges.release(20, 20);
        assertEquals(0, ranges.take(52));
        ranges.release(60, 20);
        assertEquals(52, ranges.end());
        ranges.release(0, 52);
        assertEquals(0, ranges.end());
        assertThrows(IllegalArgumentException.class, () -> ranges.release(0, 52));
    }

    @Test
    void repeatedReplacementNeverOverlapsLiveData() {
        record Mesh(int first, int count) {}
        Random random = new Random(42);
        VertexRanges ranges = new VertexRanges();
        BitSet busy = new BitSet();
        ArrayList<Mesh> live = new ArrayList<>();
        for (int i = 0; i < 20000 || !live.isEmpty(); i++) {
            if (i < 20000 && (live.isEmpty() || random.nextBoolean())) {
                int count = 4 * (1 + random.nextInt(500));
                int first = ranges.take(count);
                assertEquals(0, first % 4);
                assertTrue(busy.get(first, first + count).isEmpty());
                busy.set(first, first + count);
                live.add(new Mesh(first, count));
            } else {
                Mesh mesh = live.remove(random.nextInt(live.size()));
                ranges.release(mesh.first, mesh.count);
                busy.clear(mesh.first, mesh.first + mesh.count);
            }
            assertEquals(busy.length(), ranges.end());
        }
    }
}
