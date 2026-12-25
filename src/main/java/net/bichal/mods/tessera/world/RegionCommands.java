package net.bichal.mods.tessera.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;

/** One layer, in order of first appearance. The camera changes the uniform, never these two arrays. */
final class RegionCommands<R> {

    private final ArrayList<Group<R>> groups = new ArrayList<>();
    private final IdentityHashMap<R, Group<R>> byRegion = new IdentityHashMap<>();

    void add(R region, int first, int indices) {
        Group<R> group = byRegion.get(region);
        if (group == null) {
            int slot = size();
            if (slot == groups.size()) {
                groups.add(new Group<>());
            }
            group = groups.get(slot);
            group.region = region;
            byRegion.put(region, group);
        }
        group.add(first, indices);
    }

    int size() {
        return byRegion.size();
    }

    Group<R> get(int index) {
        return groups.get(index);
    }

    void clear() {
        for (int i = 0; i < size(); i++) {
            Group<R> group = groups.get(i);
            group.region = null;
            group.counts.limit(0);
            group.bases.limit(0);
        }
        byRegion.clear();
    }

    static final class Group<R> {
        R region;
        IntBuffer counts = storage(16);
        IntBuffer bases = storage(16);

        private static IntBuffer storage(int n) {
            return ByteBuffer.allocateDirect(n * Integer.BYTES).order(ByteOrder.nativeOrder()).asIntBuffer().limit(0);
        }

        private static IntBuffer grow(IntBuffer old) {
            IntBuffer larger = storage(old.capacity() * 2);
            return larger.clear().put(old).flip();
        }

        private void add(int first, int indices) {
            int i = counts.limit();
            if (i == counts.capacity()) {
                counts = grow(counts);
                bases = grow(bases);
            }
            counts.limit(i + 1).put(i, indices);
            bases.limit(i + 1).put(i, first);
        }
    }
}
