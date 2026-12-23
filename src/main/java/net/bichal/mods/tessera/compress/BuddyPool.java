package net.bichal.mods.tessera.compress;

import java.util.TreeSet;

/**
 * Squares of a texture, each a power of two: a large one is split in four for smaller ones, and four free ones become
 * one again. No square ever overlaps another, or straddles the edge of a larger one.
 */
final class BuddyPool {

    private final int smallest, largest;
    /** Free squares by size: from {@link #smallest}, each twice the one before. In order, so that what is used stays together. */
    private final TreeSet<Long>[] free;

    /** @param width a multiple of {@code largest}, as {@code height}; {@code smallest} and {@code largest} are powers of two */
    @SuppressWarnings("unchecked")
    BuddyPool(int width, int height, int smallest, int largest) {
        this.smallest = smallest;
        this.largest = largest;
        this.free = new TreeSet[index(largest) + 1];
        for (int i = 0; i < free.length; i++) {
            free[i] = new TreeSet<>();
        }
        for (int y = 0; y + largest <= height; y += largest) {
            for (int x = 0; x + largest <= width; x += largest) {
                free[index(largest)].add(at(x, y));
            }
        }
    }

    private int index(int size) {
        return Integer.numberOfTrailingZeros(size) - Integer.numberOfTrailingZeros(smallest);
    }

    private static long at(int x, int y) {
        return (long) y << 32 | x;
    }

    static int x(long square) {
        return (int) square;
    }

    static int y(long square) {
        return (int) (square >>> 32);
    }

    /** A square of that size, or -1 when there is none. */
    long take(int size) {
        int index = index(size), from = index;
        while (from < free.length && free[from].isEmpty()) {
            from++;
        }
        if (from == free.length) {
            return -1;
        }
        long square = free[from].pollFirst();
        for (; from > index; from--) {
            int half = smallest << from - 1, x = x(square), y = y(square);
            free[from - 1].add(at(x + half, y));
            free[from - 1].add(at(x, y + half));
            free[from - 1].add(at(x + half, y + half));
        }
        return square;
    }

    void give(long square, int size) {
        for (int index = index(size); ; index++, size *= 2) {
            int x = x(square) & -2 * size, y = y(square) & -2 * size;
            long[] all = {at(x, y), at(x + size, y), at(x, y + size), at(x + size, y + size)};
            boolean whole = size < largest;
            for (long one : all) {
                whole &= one == square || free[index].contains(one);
            }
            if (!whole) {
                free[index].add(square);
                return;
            }
            for (long one : all) {
                free[index].remove(one);
            }
            square = all[0];
        }
    }
}
