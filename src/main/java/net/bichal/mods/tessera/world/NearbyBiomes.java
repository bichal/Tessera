//? <1.21.11 {
package net.bichal.mods.tessera.world;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.CubicSampler;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.phys.Vec3;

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
     * How many of the methods that mix a colour are running: that of the fog calls that of the sky. Should one of them end halfway,
     * for an error or another mod, the next frame starts from none again. Render thread.
     */
    private static int mixing;
    /** Whose biomes are being mixed. Nothing between two colours: it would keep the world. */
    private static NearbyBiomes current;

    private final BiomeManager all;
    private final long[] positions = new long[SIZE * SIZE * SIZE];
    private final Holder<Biome>[] biomes = newBiomes(positions.length);
    /** The tick in which it was. */
    private int filled;

    /** What {@link #mix} knows of the 6x6x6 it looks at: the biomes there are, where each is first, and which one each place has. */
    private final Holder<Biome>[] kinds = newBiomes(16);
    private final int[] firsts = new int[kinds.length];
    private final double[] weights = new double[kinds.length];
    private final byte[] kindOf = new byte[AROUND * AROUND * AROUND];
    private int count, known = -1, knownX, knownY, knownZ;

    public NearbyBiomes(BiomeManager all) {
        super(all::getNoiseBiomeAtQuart, 0);
        this.all = all;
    }

    /** A frame begins, and nothing is being mixed. */
    public static void frame() {
        mixing = 0;
        current = null;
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
            if (mixing <= 0) {
                current = null;
            }
        }
    }

    /** Who mixes a colour has it now. */
    public void used() {
        current = this;
    }

    /** On each axis, what {@link CubicSampler} looks at, and how much of each: the space between two steps is even. */
    private static final int AROUND = 6;
    private static final double[] KERNEL = {0, 1, 4, 6, 4, 1, 0};

    /**
     * What {@link CubicSampler#gaussianSampleVec3} makes of a colour that only depends on the biome: that asks for 216 of them in every
     * frame, and makes two vectors of each, where there is mostly one biome, and seldom more than three.
     *
     * @return null if it has to do it itself
     */
    public static Vec3 mix(Vec3 at, CubicSampler.Vec3Fetcher colors) {
        NearbyBiomes biomes = wanted() ? current : null;
        return biomes == null ? null : biomes.mixed(at, colors);
    }

    Vec3 mixed(Vec3 at, CubicSampler.Vec3Fetcher colors) {
        int x = Mth.floor(at.x), y = Mth.floor(at.y), z = Mth.floor(at.z);
        if (!lookAround(x - 2, y - 2, z - 2)) {
            return null;
        }
        if (count == 1) {
            return colors.fetch(x, y, z);
        }
        Arrays.fill(weights, 0, count, 0);
        double fx = at.x - x, fy = at.y - y, fz = at.z - z, all = 0;
        for (int i = 0, place = 0; i < AROUND; i++) {
            double wx = Mth.lerp(fx, KERNEL[i + 1], KERNEL[i]);
            for (int j = 0; j < AROUND; j++) {
                double wy = wx * Mth.lerp(fy, KERNEL[j + 1], KERNEL[j]);
                for (int k = 0; k < AROUND; k++, place++) {
                    double weight = wy * Mth.lerp(fz, KERNEL[k + 1], KERNEL[k]);
                    weights[kindOf[place]] += weight;
                    all += weight;
                }
            }
        }
        double r = 0, g = 0, b = 0;
        for (int kind = 0; kind < count; kind++) {
            int first = firsts[kind];
            Vec3 color = colors.fetch(x - 2 + first / (AROUND * AROUND), y - 2 + first / AROUND % AROUND, z - 2 + first % AROUND);
            double part = weights[kind] / all;
            r += color.x * part;
            g += color.y * part;
            b += color.z * part;
        }
        return new Vec3(r, g, b);
    }

    /** Once per tick and place. False if there are too many biomes. */
    private boolean lookAround(int x, int y, int z) {
        if (known == ClientTicks.now && knownX == x && knownY == y && knownZ == z) {
            return count <= kinds.length;
        }
        known = ClientTicks.now;
        knownX = x;
        knownY = y;
        knownZ = z;
        count = 0;
        for (int place = 0; place < kindOf.length; place++) {
            Holder<Biome> biome = getNoiseBiomeAtQuart(x + place / (AROUND * AROUND), y + place / AROUND % AROUND, z + place % AROUND);
            int kind = 0;
            while (kind < count && kinds[kind] != biome) {
                kind++;
            }
            if (kind == count) {
                count++;
                if (kind == kinds.length) {
                    return false;
                }
                kinds[kind] = biome;
                firsts[kind] = place;
            }
            kindOf[place] = (byte) kind;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static Holder<Biome>[] newBiomes(int size) {
        return new Holder[size];
    }

    /** Whether who asks for the biomes of the world does it to mix a colour. */
    public static boolean wanted() {
        return mixing > 0 && WorldDrawing.fast && RenderSystem.isOnRenderThread();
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
