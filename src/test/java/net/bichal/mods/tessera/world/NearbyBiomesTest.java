//? <1.21.11 {
package net.bichal.mods.tessera.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class NearbyBiomesTest {

    private final Map<Long, Holder<Biome>> world = new HashMap<>();
    private int asked;
    private final BiomeManager all = new BiomeManager((x, y, z) -> {
        asked++;
        return world.computeIfAbsent(BlockPos.asLong(x, y, z), at -> Holder.direct(null));
    }, 0);
    private final NearbyBiomes nearby = new NearbyBiomes(all);

    /** The 6x6x6 the game looks at. */
    private void lookAround(int x, int y, int z) {
        for (int i = 0; i < 216; i++) {
            int px = x - 2 + i / 36, py = y - 2 + i / 6 % 6, pz = z - 2 + i % 6;
            Holder<Biome> found = nearby.getNoiseBiomeAtQuart(px, py, pz);
            assertSame(world.get(BlockPos.asLong(px, py, pz)), found);
        }
    }

    @Test
    void findsTheBiomeOfEachPlaceWhereverTheCameraGoes() {
        Random random = new Random(7);
        int x = -3, y = 16, z = 2;
        for (int step = 0; step < 2000; step++) {
            int far = random.nextInt(50) == 0 ? 1000 : 2;
            x += random.nextInt(2 * far + 1) - far;
            y = Math.floorMod(y + random.nextInt(5) - 2 + 16, 96) - 16;
            z += random.nextInt(2 * far + 1) - far;
            lookAround(x, y, z);
        }
    }

    @Test
    void asksForEachPlaceOnce() {
        for (int i = 0; i < 10; i++) {
            lookAround(100, 16, -100);
        }
        assertEquals(216, asked);
        lookAround(101, 16, -100);
        assertEquals(216 + 36, asked);
    }

    @Test
    void seesAnotherBiomeInTheNextTick() {
        lookAround(0, 0, 0);
        world.replaceAll((at, old) -> Holder.direct(null));
        ClientTicks.next();
        lookAround(0, 0, 0);
    }

    /** From one biome everywhere to more of them than it keeps apart. */
    @Test
    void mixesTheColoursOfTheGame() {
        Random random = new Random(11);
        for (int kinds : new int[]{1, 2, 3, 9, 16}) {
            world.clear();
            ClientTicks.next();
            List<Holder<Biome>> some = Stream.generate(() -> Holder.<Biome>direct(null)).limit(kinds).toList();
            Map<Holder<Biome>, Vec3> colors = new IdentityHashMap<>();
            some.forEach(biome -> colors.put(biome, new Vec3(random.nextDouble(), random.nextDouble(), random.nextDouble())));
            for (int i = 0; i < 40; i++) {
                Vec3 at = new Vec3(random.nextDouble() * 8 - 4, random.nextDouble() * 8 - 4, random.nextDouble() * 8 - 4);
                CubicSampler.Vec3Fetcher fetcher = (x, y, z) -> {
                    world.computeIfAbsent(BlockPos.asLong(x, y, z), place -> some.get(random.nextInt(kinds)));
                    return colors.get(all.getNoiseBiomeAtQuart(x, y, z));
                };
                Vec3 game = CubicSampler.gaussianSampleVec3(at, fetcher), ours = nearby.mixed(at, fetcher);
                assertNotNull(ours);
                assertEquals(0, game.distanceTo(ours), 1e-12, kinds + " biomes");
            }
        }
        assertNull(nearby.mixed(new Vec3(500, 0, 0), (x, y, z) -> Vec3.ZERO), "a biome for each place is too many");
    }
}
//?}
