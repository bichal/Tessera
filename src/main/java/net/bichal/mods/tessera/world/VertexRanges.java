package net.bichal.mods.tessera.world;

import java.util.Map;
import java.util.TreeMap;

/** Space in a region, in vertices. Growing the store must leave the first vertex of every mesh where it was. */
final class VertexRanges {

    private final TreeMap<Integer, Integer> free = new TreeMap<>();
    private int end;

    int end() {
        return end;
    }

    int take(int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("Empty mesh");
        }
        for (Map.Entry<Integer, Integer> gap : free.entrySet()) {
            if (gap.getValue() >= count) {
                int first = gap.getKey();
                int left = free.remove(first) - count;
                if (left > 0) {
                    free.put(first + count, left);
                }
                return first;
            }
        }
        int first = end;
        end = Math.addExact(first, count);
        return first;
    }

    void release(int first, int count) {
        int after = Math.addExact(first, count);
        Map.Entry<Integer, Integer> before = free.floorEntry(first);
        Map.Entry<Integer, Integer> next = free.ceilingEntry(first);
        if (first < 0 || count <= 0 || after > end || before != null && before.getKey() + before.getValue() > first
                || next != null && after > next.getKey()) {
            throw new IllegalArgumentException("Invalid vertex range");
        }
        if (before != null && before.getKey() + before.getValue() == first) {
            first = before.getKey();
            free.remove(first);
        }
        if (next != null && after == next.getKey()) {
            after += free.remove(after);
        }
        if (after == end) {
            end = first;
        } else {
            free.put(first, after - first);
        }
    }
}
