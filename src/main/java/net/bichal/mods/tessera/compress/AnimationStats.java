package net.bichal.mods.tessera.compress;

/**
 * Self-test only: animation encoding time since the last {@link #reset}, on the
 * render thread (what a tick pays) and on the background thread (best-quality keyframes).
 */
public final class AnimationStats {
    public static long calls, nanos, maxNanos, found;
    /** Keyframes not in the cache yet, blended frames looked up, and those that were not in it. */
    public static long keyframeMisses, blendLookups, blendMisses;
    /** Smallest-level patches on the worker, how many needed a new encode, and the time it took. */
    private static long deepPatches, deepMisses, deepNanos;
    /** Everything animations cost the render thread: building frames, lookups, encodes, uploads. */
    public static long drawNanos, maxDrawNanos;
    /** Blends found by frame and progress, without building their pixels. */
    public static long foundByFrame;
    /** Compressed sub-image uploads (one per region and mip level drawn). */
    public static long uploads;
    /** Regions and levels drawn with the blocks they already held, so not uploaded. */
    public static long unchanged;
    /** Of those, copied from the GPU frame bank, and frames put in the bank (experimental). */
    public static long bankCopies, bankFills;
    private static long bestCalls, bestNanos;

    private AnimationStats() {
    }

    static void addFast(long used) {
        calls++;
        nanos += used;
        maxNanos = Math.max(maxNanos, used);
    }

    static void countBlend(boolean known) {
        blendLookups++;
        if (known) {
            found++;
            foundByFrame++;
        } else {
            blendMisses++;
        }
    }

    static void addDraw(long used) {
        drawNanos += used;
        maxDrawNanos = Math.max(maxDrawNanos, used);
    }

    static synchronized void addDeep(int patches, int encodes, long used) {
        deepPatches += patches;
        deepMisses += encodes;
        deepNanos += used;
    }

    public static synchronized long deepPatches() {
        return deepPatches;
    }

    public static synchronized long deepMisses() {
        return deepMisses;
    }

    public static synchronized long deepNanos() {
        return deepNanos;
    }

    static synchronized void addBest(long used) {
        bestCalls++;
        bestNanos += used;
    }

    public static synchronized long bestCalls() {
        return bestCalls;
    }

    public static synchronized long bestNanos() {
        return bestNanos;
    }

    public static synchronized void reset() {
        calls = nanos = maxNanos = found = 0;
        keyframeMisses = blendLookups = blendMisses = 0;
        deepPatches = deepMisses = deepNanos = 0;
        drawNanos = maxDrawNanos = 0;
        foundByFrame = 0;
        uploads = unchanged = bankCopies = bankFills = 0;
        bestCalls = bestNanos = 0;
    }
}
