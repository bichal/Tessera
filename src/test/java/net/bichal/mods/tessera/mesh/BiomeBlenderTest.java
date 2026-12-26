//? if <26.4 && (fabric || >=1.20.2 && <1.21.10) {
package net.bichal.mods.tessera.mesh;

import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Cursor3D;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Forge, and NeoForge from 1.21.10 on, start the game's registries only with their loader, which tests do not have. The code is the same with Fabric. */
class BiomeBlenderTest {

    @Test
    void twoWorkersFinishingTheSameLayerKeepTheFirstPublishedValues() throws InterruptedException {
        int[] layer = {-1, 7, -1};
        Runnable red = () -> BiomeBlender.publish(layer, new int[]{1, 1, 1}, 0, 1);
        Runnable blue = () -> BiomeBlender.publish(layer, new int[]{2, 2, 2}, 2, 2);
        Thread other = new Thread(red);
        other.start();
        blue.run();
        other.join();
        int first = BiomeBlender.cached(layer, 0);
        assertEquals(7, layer[1]);
        assertEquals(first, BiomeBlender.cached(layer, 2));
        assertEquals(first, BiomeBlender.publish(layer, new int[]{3, 3, 3}, 0, 3));
    }

    @BeforeAll
    static void bootstrap() {
        //? if neoforge && >=1.21 {
        if (net.neoforged.fml.loading.LoadingModList.get() == null) {
            net.neoforged.fml.loading.LoadingModList.of(
                    java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.Map.of());
        }
        //?}
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Biome makeBiome(float temp, float downfall, int water, Integer grassOverride, Integer foliageOverride,
                                   BiomeSpecialEffects.GrassColorModifier modifier) {
        BiomeSpecialEffects.Builder fx = new BiomeSpecialEffects.Builder()
                //? <1.21.11
                .fogColor(0xC0D8FF)
                .waterColor(water)
                //? <1.21.11 {
                .waterFogColor(0x050533)
                .skyColor(0x78A7FF)
                //?}
                .grassColorModifier(modifier);
        if (grassOverride != null) {
            fx.grassColorOverride(grassOverride);
        }
        if (foliageOverride != null) {
            fx.foliageColorOverride(foliageOverride);
        }
        return new Biome.BiomeBuilder()
                .hasPrecipitation(true)
                .temperature(temp)
                .downfall(downfall)
                .specialEffects(fx.build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY)
                .generationSettings(BiomeGenerationSettings.EMPTY)
                .build();
    }

    /** Exact replica of ClientLevel.calculateBlockTint using vanilla BiomeManager.getBiome. */
    private static int vanillaBlend(BiomeManager manager, ColorResolver resolver, int x, int y, int z, int radius) {
        if (radius == 0) {
            return resolver.getColor(manager.getBiome(new BlockPos(x, y, z)).value(), (double) x, (double) z);
        }
        int area = (radius * 2 + 1) * (radius * 2 + 1);
        int sumR = 0, sumG = 0, sumB = 0;
        Cursor3D cursor = new Cursor3D(x - radius, y, z - radius, x + radius, y, z + radius);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (cursor.advance()) {
            pos.set(cursor.nextX(), cursor.nextY(), cursor.nextZ());
            int c = resolver.getColor(manager.getBiome(pos).value(), (double) pos.getX(), (double) pos.getZ());
            sumR += (c & 0xFF0000) >> 16;
            sumG += (c & 0xFF00) >> 8;
            sumB += c & 0xFF;
        }
        //? >=26.1
        /*return net.minecraft.util.ARGB.color(sumR / area, sumG / area, sumB / area);*/
        //? <26.1
        return (sumR / area & 0xFF) << 16 | (sumG / area & 0xFF) << 8 | sumB / area & 0xFF;
    }

    private static void verifyLayer(BiomeManager.NoiseBiomeSource source, long seed, ColorResolver resolver,
                                    int baseX, int y, int baseZ, int radius) {
        BiomeManager manager = new BiomeManager(source, seed);
        int[] actual = new int[256];
        BiomeBlender.blendLayerForTest(source, seed, resolver, baseX, y, baseZ, radius, actual);
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int wx = baseX + lx;
                int wz = baseZ + lz;
                int expected = vanillaBlend(manager, resolver, wx, y, wz, radius);
                int got = actual[lz << 4 | lx];
                assertEquals(expected, got,
                        () -> "Mismatch at (" + wx + "," + y + "," + wz + ") r=" + radius
                                + " expected=0x" + Integer.toHexString(expected) + " got=0x" + Integer.toHexString(got));
            }
        }
    }

    @Test
    void multiBiomeAllRadiiAndResolversMatchVanillaBitForBit() {
        Holder<Biome>[] palette = new Holder[]{
                Holder.direct(makeBiome(0.8F, 0.4F, 0x3F76E4, 0x91BD59, 0x77AB2F, BiomeSpecialEffects.GrassColorModifier.NONE)),
                Holder.direct(makeBiome(2.0F, 0.0F, 0x3F76E4, 0xBFB755, 0xAEA42A, BiomeSpecialEffects.GrassColorModifier.NONE)),
                Holder.direct(makeBiome(0.7F, 0.8F, 0x3F76E4, 0x507A32, 0x59AE30, BiomeSpecialEffects.GrassColorModifier.DARK_FOREST)),
                Holder.direct(makeBiome(0.8F, 0.9F, 0x617B64, 0x6A7039, 0x6A7039, BiomeSpecialEffects.GrassColorModifier.SWAMP)),
                Holder.direct(makeBiome(0.2F, 0.3F, 0x3D57D6, 0x80B497, 0x60A17B, BiomeSpecialEffects.GrassColorModifier.NONE)),
                Holder.direct(makeBiome(0.95F, 0.9F, 0x14A2C5, 0x59C93C, 0x30BB0B, BiomeSpecialEffects.GrassColorModifier.NONE))
        };

        // 3D mixed biome layout with boundaries in X, Y, and Z, including negative coordinates.
        BiomeManager.NoiseBiomeSource mixed = (qx, qy, qz) -> {
            int h = Math.floorMod(qx * 73856093 ^ qy * 19349663 ^ qz * 83492791, palette.length);
            return palette[h];
        };

        // Custom position-dependent modded ColorResolver (also sets top alpha byte to verify masking).
        ColorResolver dynamicModResolver = (biome, x, z) -> {
            int ix = (int) x;
            int iz = (int) z;
            int base = biome.getWaterColor();
            int r = ((base >> 16) + ix * 17 + iz * 31) & 0xFF;
            int g = ((base >> 8) + ix * 7 - iz * 13) & 0xFF;
            int b = (base + ix * 29 + iz * 5) & 0xFF;
            return 0xAA000000 | (r << 16) | (g << 8) | b;
        };

        ColorResolver[] resolvers = {
                BiomeColors.GRASS_COLOR_RESOLVER,
                BiomeColors.FOLIAGE_COLOR_RESOLVER,
                BiomeColors.WATER_COLOR_RESOLVER,
                dynamicModResolver
        };

        long[] seeds = {0L, 123456789012345L, -987654321098765L};
        int[][] origins = {
                {0, 64, 0},
                {-32, -17, -48},
                {16, 63, -16},
                {-16, 71, 32}
        };

        for (long seed : seeds) {
            for (int[] origin : origins) {
                for (int radius = 0; radius <= 7; radius++) {
                    for (ColorResolver resolver : resolvers) {
                        verifyLayer(mixed, seed, resolver, origin[0], origin[1], origin[2], radius);
                    }
                }
            }
        }
        // Also verify extended radius (e.g. 12) and vertical variation across all 4 offsets within a quart.
        for (int dy = 0; dy < 4; dy++) {
            verifyLayer(mixed, 42L, BiomeColors.GRASS_COLOR_RESOLVER, -16, 62 + dy, 16, 12);
        }
    }

    @Test
    void uniformBiomesIncludingSwampAndDarkForestMatchVanilla() {
        Biome[] biomes = {
                makeBiome(0.8F, 0.4F, 0x3F76E4, 0x91BD59, 0x77AB2F, BiomeSpecialEffects.GrassColorModifier.NONE),
                makeBiome(0.7F, 0.8F, 0x3F76E4, 0x507A32, 0x59AE30, BiomeSpecialEffects.GrassColorModifier.DARK_FOREST),
                makeBiome(0.8F, 0.9F, 0x617B64, 0x6A7039, 0x6A7039, BiomeSpecialEffects.GrassColorModifier.SWAMP)
        };
        for (Biome biome : biomes) {
            Holder<Biome> holder = Holder.direct(biome);
            BiomeManager.NoiseBiomeSource uniform = (qx, qy, qz) -> holder;
            for (int radius = 0; radius <= 7; radius++) {
                verifyLayer(uniform, 999L, BiomeColors.GRASS_COLOR_RESOLVER, -32, 64, 48, radius);
                verifyLayer(uniform, 999L, BiomeColors.FOLIAGE_COLOR_RESOLVER, -32, 64, 48, radius);
                verifyLayer(uniform, 999L, BiomeColors.WATER_COLOR_RESOLVER, -32, 64, 48, radius);
            }
        }
    }

    @Test
    void moddedResolverAskedWithExactArgumentsAndOncePerSampledColumn() {
        Holder<Biome> plains = Holder.direct(makeBiome(0.8F, 0.4F, 0x3F76E4, 0x91BD59, 0x77AB2F, BiomeSpecialEffects.GrassColorModifier.NONE));
        BiomeManager.NoiseBiomeSource uniform = (qx, qy, qz) -> plains;
        AtomicInteger calls = new AtomicInteger();
        Map<Long, Integer> seen = new HashMap<>();
        ColorResolver modResolver = (biome, x, z) -> {
            assertEquals(plains.value(), biome);
            int ix = (int) x;
            int iz = (int) z;
            assertEquals((double) ix, x);
            assertEquals((double) iz, z);
            calls.incrementAndGet();
            long key = ((long) ix << 32) ^ (iz & 0xFFFFFFFFL);
            seen.merge(key, 1, Integer::sum);
            return ((ix * 13 & 0xFF) << 16) | ((iz * 29 & 0xFF) << 8) | ((ix ^ iz) & 0xFF);
        };

        int radius = 3;
        int[] out = new int[256];
        BiomeBlender.blendLayerForTest(uniform, 7L, modResolver, 16, 64, -32, radius, out);

        int expectedSide = 16 + 2 * radius;
        assertEquals(expectedSide * expectedSide, calls.get());
        assertEquals(expectedSide * expectedSide, seen.size());
        for (int count : seen.values()) {
            assertEquals(1, count);
        }

        // Verify output matches vanilla bit for bit.
        BiomeManager manager = new BiomeManager(uniform, 7L);
        ColorResolver pure = (biome, x, z) -> {
            int ix = (int) x;
            int iz = (int) z;
            return ((ix * 13 & 0xFF) << 16) | ((iz * 29 & 0xFF) << 8) | ((ix ^ iz) & 0xFF);
        };
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                assertEquals(vanillaBlend(manager, pure, 16 + lx, 64, -32 + lz, radius), out[lz << 4 | lx]);
            }
        }
    }

    @Test
    void bitmaskMatchesFloorModForAllSignedSeeds() {
        Random rng = new Random(2026);
        long[] edge = {0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, -1024L, 1023L, 1024L, -1025L};
        for (long v : edge) {
            assertEquals(Math.floorMod(v >> 24, 1024), (v >> 24) & 1023L);
        }
        for (int i = 0; i < 10_000; i++) {
            long v = rng.nextLong();
            assertEquals(Math.floorMod(v >> 24, 1024), (v >> 24) & 1023L);
        }
    }
}
//?}
