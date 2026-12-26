//? <1.21.11 {
package net.bichal.mods.tessera.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
//?}
