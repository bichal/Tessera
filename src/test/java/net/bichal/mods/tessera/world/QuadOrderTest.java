package net.bichal.mods.tessera.world;

import it.unimi.dsi.fastutil.ints.IntArrays;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class QuadOrderTest {

    private static final float[] ODD = {0f, -0f, 1f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
            Float.MIN_VALUE, -Float.MIN_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, Float.intBitsToFloat(0xFFC12345)};

    /** What the game does. */
    private static int[] game(float[] distances) {
        int[] order = new int[distances.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        IntArrays.mergeSort(order, (a, b) -> Float.compare(distances[b], distances[a]));
        return order;
    }

    @Test
    void sameOrderAsTheGame() {
        Random random = new Random(42);
        for (int count : new int[]{0, 1, 2, 7, 39, 40, 41, 64, 1000, 1024, 1025, 5000, 70000, 100}) {
            for (int kind = 0; kind < 6; kind++) {
                float[] distances = new float[count];
                for (int i = 0; i < count; i++) {
                    distances[i] = switch (kind) {
                        case 0 -> random.nextFloat() * 40000;
                        case 1 -> random.nextInt(12);
                        case 2 -> ODD[random.nextInt(ODD.length)];
                        case 3 -> Float.intBitsToFloat(random.nextInt());
                        case 4 -> i;
                        default -> 7f;
                    };
                }
                float[] before = distances.clone();
                assertArrayEquals(game(distances), QuadOrder.farthestFirst(distances), count + " of kind " + kind);
                assertArrayEquals(before, distances);
            }
        }
    }
}
