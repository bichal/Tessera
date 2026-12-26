package net.bichal.mods.tessera.world;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;

/** One layer, in order of first appearance. The camera changes the uniform, never these two arrays. */
final class RegionCommands<R> {

    private final ArrayList<Group<R>> groups = new ArrayList<>();
    private final IdentityHashMap<R, Group<R>> byRegion = new IdentityHashMap<>();
    @SuppressWarnings("unchecked")
    private Group<R>[] bySlot = new Group[32];
    private int[] seen = new int[32];
    private int count;
    private int epoch = 1;

    void add(R region, int first, int indices) {
        Group<R> group = byRegion.get(region);
        if (group == null) {
            group = claim(region);
            byRegion.put(region, group);
        }
        group.add(first, indices);
    }

    /** Fast path when regions have dense integer slots: avoids IdentityHashMap hashing per section. */
    void add(R region, int slot, int first, int indices) {
        Group<R> group;
        if (slot < seen.length && seen[slot] == epoch) {
            group = bySlot[slot];
        } else {
            if (slot >= seen.length) {
                int next = Math.max(slot + 1, seen.length * 2);
                seen = Arrays.copyOf(seen, next);
                bySlot = Arrays.copyOf(bySlot, next);
            }
            group = claim(region);
            bySlot[slot] = group;
            seen[slot] = epoch;
        }
        group.add(first, indices);
    }

    private Group<R> claim(R region) {
        if (count == groups.size()) {
            groups.add(new Group<>());
        }
        Group<R> group = groups.get(count++);
        group.region = region;
        return group;
    }

    int size() {
        return count;
    }

    Group<R> get(int index) {
        Group<R> group = groups.get(index);
        group.sync();
        return group;
    }

    void clear() {
        for (int i = 0; i < count; i++) {
            Group<R> group = groups.get(i);
            group.region = null;
            group.size = 0;
            group.counts.limit(0);
            group.bases.limit(0);
        }
        count = 0;
        if (!byRegion.isEmpty()) {
            byRegion.clear();
        }
        if (++epoch == 0) {
            Arrays.fill(seen, 0);
            epoch = 1;
        }
    }

    static final class Group<R> {
        R region;
        IntBuffer counts = storage(16);
        IntBuffer bases = storage(16);
        private long countsAddress = MemoryUtil.memAddress(counts);
        private long basesAddress = MemoryUtil.memAddress(bases);
        private int capacity = 16;
        private int size;

        private static IntBuffer storage(int n) {
            return ByteBuffer.allocateDirect(n * Integer.BYTES).order(ByteOrder.nativeOrder()).asIntBuffer().limit(0);
        }

        private void grow() {
            int next = capacity * 2;
            IntBuffer newCounts = storage(next);
            IntBuffer newBases = storage(next);
            long newCountsAddr = MemoryUtil.memAddress(newCounts);
            long newBasesAddr = MemoryUtil.memAddress(newBases);
            long bytes = (long) size * Integer.BYTES;
            MemoryUtil.memCopy(countsAddress, newCountsAddr, bytes);
            MemoryUtil.memCopy(basesAddress, newBasesAddr, bytes);
            counts = newCounts;
            bases = newBases;
            countsAddress = newCountsAddr;
            basesAddress = newBasesAddr;
            capacity = next;
        }

        private void add(int first, int indices) {
            int i = size;
            if (i == capacity) {
                grow();
            }
            long offset = (long) i << 2;
            MemoryUtil.memPutInt(countsAddress + offset, indices);
            MemoryUtil.memPutInt(basesAddress + offset, first);
            size = i + 1;
        }

        private void sync() {
            counts.limit(size);
            bases.limit(size);
        }
    }
}
