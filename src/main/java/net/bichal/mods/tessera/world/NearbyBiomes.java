//? <1.21.11 {
package net.bichal.mods.tessera.world;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;

import java.util.Arrays;

/**
 * The biomes around the camera, which the colours of the sky and the fog are mixed from. In every frame, the game looks for 216 of
 * them for each colour, through the chunks, and so does Sodium. Here they are found in a table, filled again once per tick, which is
 * how often the game itself looks from 1.21.11 on. The colours are still mixed for each frame, by whoever does it.
 */
public final class NearbyBiomes extends BiomeManager {

    /** On each axis. The game looks at six in a row, so no two of them share a place. */
    private static final int SIZE = 8;

    /**
     * How many of the methods that mix a colour are running: that of the fog calls that of the sky. If another mod leaves one of them
     * halfway this stays above zero, and other questions get their answers from the table as well, which are the same. Render thread.
     */
    private static int mixing;

    private final BiomeManager all;
    private final long[] positions = new long[SIZE * SIZE * SIZE];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] biomes = new Holder[positions.length];
    /** The tick in which it was. */
    private int filled;

    public NearbyBiomes(BiomeManager all) {
        super(all::getNoiseBiomeAtQuart, 0);
        this.all = all;
    }

    /** A colour is about to be mixed. */
    public static void begin() {
        if (RenderSystem.isOnRenderThread()) {
            mixing++;
        }
    }

    public static void end() {
        if (RenderSystem.isOnRenderThread()) {
            mixing--;
        }
    }

    /** Whether who asks for the biomes of the world does it to mix a colour. */
    public static boolean wanted() {
        return mixing > 0 && RenderSystem.isOnRenderThread();
    }

    @Override
    public Holder<Biome> getNoiseBiomeAtQuart(int x, int y, int z) {
        if (filled != ClientTicks.now) {
            filled = ClientTicks.now;
            Arrays.fill(biomes, null);
        }
        int at = ((x & SIZE - 1) * SIZE + (y & SIZE - 1)) * SIZE + (z & SIZE - 1);
        long position = BlockPos.asLong(x, y, z);
        Holder<Biome> biome = biomes[at];
        if (biome == null || positions[at] != position) {
            biome = all.getNoiseBiomeAtQuart(x, y, z);
            positions[at] = position;
            biomes[at] = biome;
        }
        return biome;
    }

    /** That of a block, for the fog in water: its border is not where that of the table is. */
    @Override
    public Holder<Biome> getBiome(BlockPos pos) {
        return all.getBiome(pos);
    }

    @Override
    public BiomeManager withDifferentSource(NoiseBiomeSource source) {
        return all.withDifferentSource(source);
    }
}
//?}
