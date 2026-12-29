//? <1.21.11 {
package net.bichal.mods.tessera.world;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Whether a biome near the player has particles of its own, as those of the Nether do. In every tick, the game takes 1334 blocks around
 * the player at random and works out the biome of each one that is not a full block, with the 8 distances that make its border uneven,
 * only to ask it that. Here the lists of the biomes that are in each section are asked first: a few comparisons for each. From 1.21.11
 * on the game finds that biome with less work.
 */
public final class AmbientParticles {

    /** How far a block can be from the player, and the biome that is taken for a block from it. */
    private static final int REACH = 31 + 2;

    /** Only while the game goes through the blocks it has chosen. Render thread. */
    private static boolean none;

    private AmbientParticles() {
    }

    /** The game is about to choose blocks around this one. */
    public static void begin(ClientLevel level, int x, int y, int z) {
        none = WorldDrawing.fast && !near(level, x, y, z);
    }

    public static void end() {
        none = false;
    }

    /** There are no such particles where the game is looking. */
    public static boolean none() {
        return none;
    }

    private static boolean near(ClientLevel level, int x, int y, int z) {
        for (int chunkX = x - REACH >> 4; chunkX <= x + REACH >> 4; chunkX++) {
            for (int chunkZ = z - REACH >> 4; chunkZ <= z + REACH >> 4; chunkZ++) {
                var chunk = level.getChunkForCollisions(chunkX, chunkZ);
                if (chunk == null) {
                    if (has(level.getUncachedNoiseBiome(chunkX << 2, y >> 2, chunkZ << 2))) {
                        return true;
                    }
                    continue;
                }
                if (!(chunk instanceof ChunkAccess blocks)) {
                    return true;
                }
                // Above and below the world, the biomes are those of its last sections.
                int last = blocks.getSectionsCount() - 1;
                int from = Math.max(0, Math.min(last, blocks.getSectionIndexFromSectionY(y - REACH >> 4)));
                int to = Math.max(0, Math.min(last, blocks.getSectionIndexFromSectionY(y + REACH >> 4)));
                for (int part = from; part <= to; part++) {
                    if (blocks.getSection(part).getBiomes().maybeHas(AmbientParticles::has)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean has(Holder<Biome> biome) {
        return biome.value().getAmbientParticle().isPresent();
    }
}
//?}
