package net.bichal.mods.tessera.world;

import java.util.Arrays;

/**
 * The order in which translucent quads are drawn, the farthest first. The game sorts their numbers by comparing distances, over
 * and over, with a function that looks both up. Here the distances themselves are sorted, digit by digit, in three passes. The
 * result is the same one: equal distances stay in the order they came in, and every float has the place {@link Float#compare}
 * gives it.
 */
public final class QuadOrder {

    private static final int BITS = 11;
    private static final int DIGITS = 1 << BITS;
    private static final int MASK = DIGITS - 1;
    /** Up to here, moving them one by one takes less than counting digits. */
    private static final int FEW = 40;

    /** Sections are sorted by several threads at once. */
    private static final ThreadLocal<QuadOrder> SCRATCH = ThreadLocal.withInitial(QuadOrder::new);

    private float[] distances = new float[1024];
    private int[] keys = new int[1024];
    private int[] otherKeys = new int[1024];
    private int[] other = new int[1024];
    private final int[] low = new int[DIGITS];
    private final int[] middle = new int[DIGITS];
    private final int[] high = new int[DIGITS];

    private QuadOrder() {
    }

    /** The numbers of the distances, from the largest to the smallest. */
    public static int[] farthestFirst(float[] distances) {
        return farthestFirst(distances, distances.length);
    }

    /** The same for the first {@code count} of them. */
    public static int[] farthestFirst(float[] distances, int count) {
        return count <= FEW ? few(distances, count) : SCRATCH.get().many(distances, count);
    }

    /** For {@code count} distances or more, of this thread, with whatever was there before. */
    public static float[] room(int count) {
        QuadOrder scratch = SCRATCH.get();
        if (scratch.distances.length < count) {
            scratch.distances = new float[Integer.highestOneBit(count - 1) << 1];
        }
        return scratch.distances;
    }

    /** Smaller the farther it is, compared as signed numbers. */
    private static int key(float distance) {
        int bits = Float.floatToIntBits(distance);
        // Below zero the bits grow with the size of the number, so all but the sign are turned round.
        return ~(bits ^ bits >> 31 & Integer.MAX_VALUE);
    }

    private static int[] few(float[] distances, int count) {
        int[] order = new int[count];
        int[] keys = new int[count];
        for (int i = 0; i < count; i++) {
            int key = key(distances[i]);
            int at = i;
            for (; at > 0 && keys[at - 1] > key; at--) {
                keys[at] = keys[at - 1];
                order[at] = order[at - 1];
            }
            keys[at] = key;
            order[at] = i;
        }
        return order;
    }

    private int[] many(float[] distances, int count) {
        if (keys.length < count) {
            int size = Integer.highestOneBit(count - 1) << 1;
            keys = new int[size];
            otherKeys = new int[size];
            other = new int[size];
        }
        Arrays.fill(low, 0);
        Arrays.fill(middle, 0);
        Arrays.fill(high, 0);
        int[] order = new int[count];
        for (int i = 0; i < count; i++) {
            int key = key(distances[i]) ^ Integer.MIN_VALUE;
            keys[i] = key;
            order[i] = i;
            low[key & MASK]++;
            middle[key >>> BITS & MASK]++;
            high[key >>> 2 * BITS]++;
        }
        pass(keys, order, otherKeys, other, low, 0, count);
        pass(otherKeys, other, keys, order, middle, BITS, count);
        pass(keys, order, otherKeys, other, high, 2 * BITS, count);
        System.arraycopy(other, 0, order, 0, count);
        return order;
    }

    private static void pass(int[] keys, int[] order, int[] toKeys, int[] to, int[] counts, int shift, int count) {
        for (int digit = 0, at = 0; digit < DIGITS; digit++) {
            int here = counts[digit];
            counts[digit] = at;
            at += here;
        }
        for (int i = 0; i < count; i++) {
            int key = keys[i];
            int at = counts[key >>> shift & MASK]++;
            toKeys[at] = key;
            to[at] = order[i];
        }
    }
}
