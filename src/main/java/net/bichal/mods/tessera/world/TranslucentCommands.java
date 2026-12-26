package net.bichal.mods.tessera.world;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * The translucent layer, grouped by 8x8x8 region and ordered region by region from far to near, and within each region in
 * vanilla's far-to-near section order.
 *
 * <p>Why region-by-region order is a valid back-to-front order for axis-aligned grid boxes:
 * Let each region occupy {@code [r_u * S, (r_u + 1) * S]} along each axis {@code u in {x, y, z}} ({@code S = 128}), and let the
 * camera lie at {@code c = (c_x, c_y, c_z)} in grid cell {@code C_u = floor(c_u / S)}. Suppose a ray {@code c + t * d}
 * ({@code t > 0}) hits an interior point of region {@code A} at {@code t_A > 0} before hitting an interior point of distinct
 * region {@code B} at {@code t_B > t_A}. Along every axis {@code u}:
 * <ul>
 *   <li>if {@code a_u > C_u}, then {@code a_u * S >= (C_u + 1) * S > c_u}, so {@code d_u > 0}, hence the ray point in {@code B}
 *       satisfies {@code (b_u + 1) * S > a_u * S}, giving {@code b_u >= a_u > C_u};</li>
 *   <li>if {@code a_u < C_u}, then {@code (a_u + 1) * S <= C_u * S <= c_u}, so {@code d_u < 0}, hence the ray point in {@code B}
 *       satisfies {@code b_u * S < (a_u + 1) * S}, giving {@code b_u <= a_u < C_u};</li>
 *   <li>if {@code a_u == C_u}, then {@code |a_u - C_u| == 0 <= |b_u - C_u|} trivially.</li>
 * </ul>
 * Therefore {@code |b_u - C_u| >= |a_u - C_u|} on all three axes, and because {@code A != B} and they cannot lie on opposite sides
 * of {@code C_u}, the inequality is strict on at least one axis. Hence the grid L1 distance
 * {@code d1(R) = |r_x - C_x| + |r_y - C_y| + |r_z - C_z|} strictly increases along every ray: {@code d1(B) > d1(A)}.
 * Drawing regions in descending {@code d1} order therefore draws {@code B} before {@code A} for every occluding pair (and no ray
 * from {@code c} can intersect two distinct regions with equal {@code d1}), while preserving vanilla's reverse-list section order
 * inside each region.
 *
 * <p>Consecutive same-region runs in vanilla's BFS section list average only 2.4-3.2 sections while turning or flying (~28-37 runs
 * across 5-6 regions), so grouping by region cuts translucent draws by ~5-6x over run-joining while keeping the same picture.
 */
final class TranslucentCommands<R, S> {

    private final ArrayList<Bucket<R, S>> buckets = new ArrayList<>();
    private final Long2ObjectOpenHashMap<Bucket<R, S>> byKey = new Long2ObjectOpenHashMap<>();
    @SuppressWarnings("unchecked")
    private Bucket<R, S>[] bySlot = new Bucket[32];
    private int[] seen = new int[32];
    private int epoch = 1;
    private int bucketCount;
    private int regionalCount;
    private int fallbackCount;
    private boolean ordered;
    private int orderX, orderY, orderZ;

    /** Exact for world coordinates within +/- 134 million blocks. */
    static long key(int rx, int ry, int rz) {
        return (((long) (rx >> 7) & 0x1FFFFFL) << 42)
                | (((long) (ry >> 7) & 0x1FFFFFL) << 21)
                | ((long) (rz >> 7) & 0x1FFFFFL);
    }

    /** Camera grid coordinate {@code floor(coord / 128)}. */
    static int cell(double coord) {
        return (int) Math.floor(coord) >> 7;
    }

    /** Grid L1 distance from camera cell {@code (cx, cy, cz)} to region at block origin {@code (rx, ry, rz)}. */
    static int distance(int rx, int ry, int rz, int cx, int cy, int cz) {
        return Math.abs((rx >> 7) - cx) + Math.abs((ry >> 7) - cy) + Math.abs((rz >> 7) - cz);
    }

    private Bucket<R, S> bucket(int rx, int ry, int rz) {
        long k = key(rx, ry, rz);
        Bucket<R, S> bucket = byKey.get(k);
        if (bucket == null) {
            if (bucketCount == buckets.size()) {
                buckets.add(new Bucket<>());
            }
            bucket = buckets.get(bucketCount++);
            bucket.rx = rx;
            bucket.ry = ry;
            bucket.rz = rz;
            byKey.put(k, bucket);
        }
        return bucket;
    }

    void addRegional(int rx, int ry, int rz, R region, int first, long indexByteOffset, int indexCount, int indexType) {
        Bucket<R, S> b = bucket(rx, ry, rz);
        b.region = region;
        b.addRegional(first, indexByteOffset, indexCount, indexType, -1);
        regionalCount++;
        ordered = false;
    }

    /** Fast path when regions have dense integer slots: avoids map lookup after the first section of each region. */
    void addRegional(int rx, int ry, int rz, R region, int slot, int first, long indexByteOffset, int indexCount, int indexType) {
        addRegional(rx, ry, rz, region, slot, first, indexByteOffset, indexCount, indexType, -1);
    }

    /** Fast path with an optional step tag (such as a fading visibility uniform index); adjacent steps with different tags do not merge. */
    void addRegional(int rx, int ry, int rz, R region, int slot, int first, long indexByteOffset, int indexCount, int indexType, int tag) {
        Bucket<R, S> b;
        if (slot < seen.length && seen[slot] == epoch) {
            b = bySlot[slot];
        } else {
            if (slot >= seen.length) {
                int next = Math.max(slot + 1, seen.length * 2);
                seen = Arrays.copyOf(seen, next);
                bySlot = Arrays.copyOf(bySlot, next);
            }
            b = bucket(rx, ry, rz);
            b.region = region;
            bySlot[slot] = b;
            seen[slot] = epoch;
        }
        b.addRegional(first, indexByteOffset, indexCount, indexType, tag);
        regionalCount++;
        ordered = false;
    }

    void addFallback(int rx, int ry, int rz, S section) {
        bucket(rx, ry, rz).addFallback(section);
        fallbackCount++;
        ordered = false;
    }

    /** Orders regions in descending grid L1 distance from {@code (camX, camY, camZ)}. Zero allocation, stable for ties. */
    void order(double camX, double camY, double camZ) {
        int cx = cell(camX), cy = cell(camY), cz = cell(camZ);
        if (ordered && cx == orderX && cy == orderY && cz == orderZ) {
            return;
        }
        for (int i = 0; i < bucketCount; i++) {
            Bucket<R, S> b = buckets.get(i);
            b.distance = distance(b.rx, b.ry, b.rz, cx, cy, cz);
        }
        for (int i = 1; i < bucketCount; i++) {
            Bucket<R, S> current = buckets.get(i);
            int d = current.distance;
            int j = i - 1;
            while (j >= 0 && buckets.get(j).distance < d) {
                buckets.set(j + 1, buckets.get(j));
                j--;
            }
            buckets.set(j + 1, current);
        }
        orderX = cx;
        orderY = cy;
        orderZ = cz;
        ordered = true;
    }

    int bucketCount() {
        return bucketCount;
    }

    boolean hasRegional() {
        return regionalCount > 0;
    }

    boolean hasFallbacks() {
        return fallbackCount > 0;
    }

    Bucket<R, S> bucket(int index) {
        return buckets.get(index);
    }

    void clear() {
        for (int i = 0; i < bucketCount; i++) {
            buckets.get(i).clear();
        }
        bucketCount = 0;
        regionalCount = 0;
        fallbackCount = 0;
        ordered = false;
        byKey.clear();
        if (++epoch == 0) {
            Arrays.fill(seen, 0);
            epoch = 1;
        }
    }

    static final class Bucket<R, S> {
        int rx, ry, rz;
        int distance;
        R region;
        private final ArrayList<Step<S>> steps = new ArrayList<>();
        private int stepCount;

        int stepCount() {
            return stepCount;
        }

        Step<S> step(int index) {
            Step<S> s = steps.get(index);
            s.sync();
            return s;
        }

        private Step<S> nextStep() {
            if (stepCount == steps.size()) {
                steps.add(new Step<>());
            }
            return steps.get(stepCount++);
        }

        private void addRegional(int first, long indexByteOffset, int indexCount, int indexType, int tag) {
            Step<S> step = stepCount > 0 ? steps.get(stepCount - 1) : null;
            if (step == null || step.fallback != null || step.indexType != indexType || step.tag != tag) {
                step = nextStep();
                step.fallback = null;
                step.indexType = indexType;
                step.tag = tag;
            }
            step.add(first, indexByteOffset, indexCount);
        }

        private void addFallback(S section) {
            Step<S> step = nextStep();
            step.fallback = section;
            step.indexType = 0;
            step.tag = -1;
        }

        private void clear() {
            region = null;
            for (int i = 0; i < stepCount; i++) {
                steps.get(i).clear();
            }
            stepCount = 0;
        }
    }

    static final class Step<S> {
        S fallback;
        int indexType;
        int tag = -1;
        IntBuffer counts = ints(16);
        PointerBuffer offsets = pointers(16);
        IntBuffer bases = ints(16);
        private long countsAddress = MemoryUtil.memAddress(counts);
        private long offsetsAddress = offsets.address0();
        private long basesAddress = MemoryUtil.memAddress(bases);
        private int capacity = 16;
        private int size;

        private static IntBuffer ints(int n) {
            return ByteBuffer.allocateDirect(n * Integer.BYTES).order(ByteOrder.nativeOrder()).asIntBuffer().limit(0);
        }

        private static PointerBuffer pointers(int n) {
            PointerBuffer buf = BufferUtils.createPointerBuffer(n);
            buf.limit(0);
            return buf;
        }

        private void grow() {
            int next = capacity * 2;
            IntBuffer newCounts = ints(next);
            PointerBuffer newOffsets = pointers(next);
            IntBuffer newBases = ints(next);
            long newCountsAddr = MemoryUtil.memAddress(newCounts);
            long newOffsetsAddr = newOffsets.address0();
            long newBasesAddr = MemoryUtil.memAddress(newBases);
            long intBytes = (long) size * Integer.BYTES;
            MemoryUtil.memCopy(countsAddress, newCountsAddr, intBytes);
            MemoryUtil.memCopy(offsetsAddress, newOffsetsAddr, (long) size * PointerBuffer.POINTER_SIZE);
            MemoryUtil.memCopy(basesAddress, newBasesAddr, intBytes);
            counts = newCounts;
            offsets = newOffsets;
            bases = newBases;
            countsAddress = newCountsAddr;
            offsetsAddress = newOffsetsAddr;
            basesAddress = newBasesAddr;
            capacity = next;
        }

        private void add(int first, long indexByteOffset, int indexCount) {
            int i = size;
            if (i == capacity) {
                grow();
            }
            long intOffset = (long) i << 2;
            MemoryUtil.memPutInt(countsAddress + intOffset, indexCount);
            MemoryUtil.memPutAddress(offsetsAddress + (long) i * PointerBuffer.POINTER_SIZE, indexByteOffset);
            MemoryUtil.memPutInt(basesAddress + intOffset, first);
            size = i + 1;
        }

        private void sync() {
            counts.limit(size);
            offsets.limit(size);
            bases.limit(size);
        }

        private void clear() {
            fallback = null;
            indexType = 0;
            tag = -1;
            size = 0;
            counts.limit(0);
            offsets.limit(0);
            bases.limit(0);
        }
    }
}
