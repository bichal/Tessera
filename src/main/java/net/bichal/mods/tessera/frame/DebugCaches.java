package net.bichal.mods.tessera.frame;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared state for F3 debug screen caches: pure-function debug lines and font reload tracking.
 */
public final class DebugCaches {

    /**
     * Last {@code NoiseBasedChunkGenerator.addDebugScreenInfo} result for a {@code (RandomState, BlockPos)}.
     * The noise router at an integer block coordinate is pure for a given {@code RandomState}.
     */
    public record NoiseLine(Object random, int x, int y, int z, String line) {
        public boolean matches(Object random, int x, int y, int z) {
            return this.random == random && this.x == x && this.y == y && this.z == z;
        }
    }

    /**
     * Last {@code MultiNoiseBiomeSource.addDebugInfo} result for a {@code (Climate.Sampler, QuartPos)}.
     * The biome builder debug line depends only on the quart coordinates (4x4x4 blocks) and the sampler.
     */
    public record BiomeLine(Object sampler, int qx, int qy, int qz, String line) {
        public boolean matches(Object sampler, int qx, int qy, int qz) {
            return this.sampler == sampler && this.qx == qx && this.qy == qy && this.qz == qz;
        }
    }

    private static final AtomicInteger FONT_GENERATION = new AtomicInteger();

    private DebugCaches() {
    }

    public static void fontReloaded() {
        FONT_GENERATION.incrementAndGet();
    }

    public static int fontGeneration() {
        return FONT_GENERATION.get();
    }
}
