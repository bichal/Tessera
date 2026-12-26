package net.bichal.mods.tessera.world;

import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/** Whether there is only air where something moves, so that it cannot meet a block. */
public final class EmptySpace {

    private EmptySpace() {
    }

    /** Looks where the game would look for blocks to collide with: also one block farther, for those that stand out, as fences do. */
    public static boolean around(Level level, AABB box, double x, double y, double z) {
        int minX = first(box.minX, x), minY = first(box.minY, y), minZ = first(box.minZ, z);
        int maxX = last(box.maxX, x), maxY = last(box.maxY, y), maxZ = last(box.maxZ, z);
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                var chunk = level.getChunkForCollisions(chunkX, chunkZ);
                if (chunk == null) {
                    continue; // nothing is hit there either
                }
                if (!(chunk instanceof ChunkAccess blocks)) {
                    return false;
                }
                for (int part = minY >> 4; part <= maxY >> 4; part++) {
                    int index = blocks.getSectionIndexFromSectionY(part);
                    if (index >= 0 && index < blocks.getSectionsCount() && !air(blocks.getSection(index),
                            Math.max(minX, chunkX << 4), Math.max(minY, part << 4), Math.max(minZ, chunkZ << 4),
                            Math.min(maxX, chunkX << 4 | 15), Math.min(maxY, part << 4 | 15), Math.min(maxZ, chunkZ << 4 | 15))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static int first(double from, double move) {
        return Mth.floor(from + Math.min(move, 0) - 1.0E-7) - 1;
    }

    private static int last(double to, double move) {
        return Mth.floor(to + Math.max(move, 0) + 1.0E-7) + 1;
    }

    private static boolean air(LevelChunkSection section, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (section.hasOnlyAir()) {
            return true;
        }
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (!section.getBlockState(x & 15, y & 15, z & 15).isAir()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
