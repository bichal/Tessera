//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.minecraft.SharedConstants;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.SingleThreadedRandomSource;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
//? if neoforge {
import net.neoforged.neoforge.client.RenderTypeGroup;
import net.neoforged.neoforge.client.model.data.ModelData;
//?}
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Builds synthetic sections containing multiple biomes (radii 0..7), glass, stairs, offset plants,
 * tinted grass/leaves, water, light-emitting torches, asymmetric sky/block light, baked normals and
 * baked lightmaps through both vanilla {@link ModelBlockRenderer} and {@link FastModelRenderer} +
 * {@link BlockQuadWriter}, asserting byte-for-byte identical 32-byte BLOCK vertex buffers.
 */
class SectionMeshTest {

    @BeforeAll
    static void bootstrap() {
        //? if neoforge {
        if (net.neoforged.fml.loading.LoadingModList.get() == null) {
            net.neoforged.fml.loading.LoadingModList.of(
                    List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        //?}
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Synthetic 20x20x20 world region with custom blocks, asymmetric lighting, and multi-biome tints. */
    private static final class SyntheticRegion implements BlockAndTintGetter {
        private final int baseX, baseY, baseZ;
        private final Map<Long, BlockState> blocks = new HashMap<>();
        private final Map<Long, Integer> skyLight = new HashMap<>();
        private final Map<Long, Integer> blockLight = new HashMap<>();
        private final BiomeManager.NoiseBiomeSource biomes;
        private final long biomeSeed;
        private final int blendRadius;
        private final boolean constantAmbient;
        private final Map<ColorResolver, Map<Integer, int[]>> blendedLayers = new HashMap<>();

        SyntheticRegion(int baseX, int baseY, int baseZ, BiomeManager.NoiseBiomeSource biomes,
                        long biomeSeed, int blendRadius, boolean constantAmbient) {
            this.baseX = baseX;
            this.baseY = baseY;
            this.baseZ = baseZ;
            this.biomes = biomes;
            this.biomeSeed = biomeSeed;
            this.blendRadius = blendRadius;
            this.constantAmbient = constantAmbient;
        }

        void set(int lx, int ly, int lz, BlockState state) {
            this.blocks.put(BlockPos.asLong(this.baseX + lx, this.baseY + ly, this.baseZ + lz), state);
        }

        void setLight(int lx, int ly, int lz, int sky, int block) {
            long k = BlockPos.asLong(this.baseX + lx, this.baseY + ly, this.baseZ + lz);
            this.skyLight.put(k, sky);
            this.blockLight.put(k, block);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return this.blocks.getOrDefault(pos.asLong(), Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public float getShade(Direction dir, boolean shade) {
            if (!shade) {
                return this.constantAmbient ? 0.9F : 1.0F;
            }
            return switch (dir) {
                case DOWN -> this.constantAmbient ? 0.9F : 0.5F;
                case UP -> this.constantAmbient ? 0.9F : 1.0F;
                case NORTH, SOUTH -> 0.8F;
                case WEST, EAST -> 0.6F;
            };
        }

        @Override
        public LevelLightEngine getLightEngine() {
            throw new UnsupportedOperationException("brightness overridden directly");
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos pos) {
            return layer == LightLayer.SKY
                    ? this.skyLight.getOrDefault(pos.asLong(), 15)
                    : this.blockLight.getOrDefault(pos.asLong(), 0);
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            int cx = pos.getX() & ~15;
            int cz = pos.getZ() & ~15;
            int y = pos.getY();
            if (cx == this.baseX && cz == this.baseZ) {
                int[] layer = this.blendedLayers
                        .computeIfAbsent(resolver, r -> new HashMap<>())
                        .computeIfAbsent(y, yy -> {
                            int[] out = new int[256];
                            BiomeBlender.blendLayerForTest(this.biomes, this.biomeSeed, resolver, cx, yy, cz, this.blendRadius, out);
                            return out;
                        });
                return layer[(pos.getZ() & 15) << 4 | (pos.getX() & 15)];
            }
            int[] tmp = new int[256];
            BiomeBlender.blendLayerForTest(this.biomes, this.biomeSeed, resolver, cx, y, cz, this.blendRadius, tmp);
            return tmp[(pos.getZ() & 15) << 4 | (pos.getX() & 15)];
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
    }

    /** Off-heap 32-byte BLOCK writer mimicking {@code DirectBufferBuilderMixin} so unit tests exercise {@link BlockQuadWriter}'s fast path. */
    private static final class RawBlockWriter implements DirectVertexWriter, AutoCloseable {
        private long ptr;
        private int capacity;
        private int vertices;

        RawBlockWriter(int initialVertices) {
            this.capacity = initialVertices * BLOCK;
            this.ptr = MemoryUtil.nmemAlloc(this.capacity);
            MemoryUtil.memSet(this.ptr, 0, this.capacity);
        }

        @Override
        public int tessera$stride() {
            return BLOCK;
        }

        @Override
        public long tessera$reserveVertices(int count) {
            int need = (this.vertices + count) * BLOCK;
            if (need > this.capacity) {
                int newCap = Math.max(need, this.capacity * 2);
                this.ptr = MemoryUtil.nmemRealloc(this.ptr, newCap);
                MemoryUtil.memSet(this.ptr + this.capacity, 0, newCap - this.capacity);
                this.capacity = newCap;
            }
            long base = this.ptr + (long) this.vertices * BLOCK;
            this.vertices += count;
            return base;
        }

        byte[] toByteArray() {
            int len = this.vertices * BLOCK;
            byte[] out = new byte[len];
            for (int i = 0; i < len; i++) {
                out[i] = MemoryUtil.memGetByte(this.ptr + i);
            }
            return out;
        }

        @Override
        public void close() {
            if (this.ptr != 0L) {
                MemoryUtil.nmemFree(this.ptr);
                this.ptr = 0L;
            }
        }
    }

    private static Biome makeBiome(float temp, float downfall, int water, int grass, int foliage,
                                   BiomeSpecialEffects.GrassColorModifier modifier) {
        return new Biome.BiomeBuilder()
                .hasPrecipitation(true)
                .temperature(temp)
                .downfall(downfall)
                .specialEffects(new BiomeSpecialEffects.Builder()
                        .fogColor(0xC0D8FF).waterColor(water).waterFogColor(0x050533).skyColor(0x78A7FF)
                        .grassColorOverride(grass).foliageColorOverride(foliage).grassColorModifier(modifier).build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY)
                .generationSettings(BiomeGenerationSettings.EMPTY)
                .build();
    }

    private static BakedQuad makeQuad(Direction dir, float x0, float y0, float z0, float x1, float y1, float z1,
                                      int tintIndex, boolean shade, boolean hasAo, int bakedColor, int bakedLight, int bakedNorm) {
        int[] v = new int[32];
        float[][] pts = switch (dir) {
            case DOWN -> new float[][]{{x0, y0, z1}, {x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}};
            case UP -> new float[][]{{x0, y1, z0}, {x0, y1, z1}, {x1, y1, z1}, {x1, y1, z0}};
            case NORTH -> new float[][]{{x1, y1, z0}, {x1, y0, z0}, {x0, y0, z0}, {x0, y1, z0}};
            case SOUTH -> new float[][]{{x0, y1, z1}, {x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}};
            case WEST -> new float[][]{{x0, y1, z0}, {x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}};
            case EAST -> new float[][]{{x1, y1, z1}, {x1, y0, z1}, {x1, y0, z0}, {x1, y1, z0}};
        };
        float[][] uvs = {{0.0F, 0.0F}, {0.0F, 1.0F}, {1.0F, 1.0F}, {1.0F, 0.0F}};
        for (int i = 0; i < 4; i++) {
            int o = i * 8;
            v[o] = Float.floatToRawIntBits(pts[i][0]);
            v[o + 1] = Float.floatToRawIntBits(pts[i][1]);
            v[o + 2] = Float.floatToRawIntBits(pts[i][2]);
            v[o + 3] = bakedColor;
            v[o + 4] = Float.floatToRawIntBits(uvs[i][0]);
            v[o + 5] = Float.floatToRawIntBits(uvs[i][1]);
            v[o + 6] = bakedLight;
            v[o + 7] = bakedNorm;
        }
        //? if neoforge {
        return new BakedQuad(v, tintIndex, dir, null, shade, hasAo);
        //?} else {
        /*return new BakedQuad(v, tintIndex, dir, null, shade);*/
        //?}
    }

    private static SimpleBakedModel cubeModel(int tintIndex, boolean ao, boolean shade, int bakedColor, int bakedLight, int bakedNorm) {
        Map<Direction, List<BakedQuad>> culled = new EnumMap<>(Direction.class);
        for (Direction d : Direction.values()) {
            culled.put(d, List.of(makeQuad(d, 0, 0, 0, 1, 1, 1, tintIndex, shade, true, bakedColor, bakedLight, bakedNorm)));
        }
        //? if neoforge {
        return new SimpleBakedModel(List.of(), culled, ao, true, true, null, ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY, RenderTypeGroup.EMPTY);
        //?} else {
        /*return new SimpleBakedModel(List.of(), culled, ao, true, true, null, ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY);*/
        //?}
    }

    /** Partial geometry (like stairs): exercises non-cubic AO interpolation weights and both culled and unculled quads. */
    private static SimpleBakedModel stairModel() {
        Map<Direction, List<BakedQuad>> culled = new EnumMap<>(Direction.class);
        for (Direction d : Direction.values()) {
            culled.put(d, List.of());
        }
        culled.put(Direction.DOWN, List.of(makeQuad(Direction.DOWN, 0, 0, 0, 1, 0.5F, 1, -1, true, true, -1, 0, 0)));
        culled.put(Direction.NORTH, List.of(makeQuad(Direction.NORTH, 0, 0, 0, 1, 1, 0.5F, -1, true, true, -1, 0, 0)));
        // Partial step faces (not flush with 0..1 on all axes), plus a quad with baked normal & non-AO flag.
        List<BakedQuad> unculled = List.of(
                makeQuad(Direction.UP, 0, 0, 0.5F, 1, 0.5F, 1, -1, true, true, -1, 0, 0),
                makeQuad(Direction.SOUTH, 0, 0.5F, 0, 1, 1, 0.5F, -1, true, true, 0xCCFFEEDD, 0x00000040, 0x001D807F),
                makeQuad(Direction.EAST, 0.25F, 0.25F, 0.25F, 0.75F, 0.75F, 0.75F, -1, true, false, -1, 0, 0)
        );
        //? if neoforge {
        return new SimpleBakedModel(unculled, culled, true, true, true, null, ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY, RenderTypeGroup.EMPTY);
        //?} else {
        /*return new SimpleBakedModel(unculled, culled, true, true, true, null, ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY);*/
        //?}
    }

    /** Crossed plant quads (like short grass/poppy): exercises state.getOffset() and tinted unculled quads. */
    private static SimpleBakedModel plantModel(int tintIndex) {
        Map<Direction, List<BakedQuad>> culled = new EnumMap<>(Direction.class);
        for (Direction d : Direction.values()) {
            culled.put(d, List.of());
        }
        List<BakedQuad> unculled = List.of(
                makeQuad(Direction.NORTH, 0.15F, 0.0F, 0.5F, 0.85F, 0.8F, 0.5F, tintIndex, false, true, -1, 0, 0),
                makeQuad(Direction.EAST, 0.5F, 0.0F, 0.15F, 0.5F, 0.8F, 0.85F, tintIndex, false, true, -1, 0, 0)
        );
        //? if neoforge {
        return new SimpleBakedModel(unculled, culled, true, true, true, null, ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY, RenderTypeGroup.EMPTY);
        //?} else {
        /*return new SimpleBakedModel(unculled, culled, true, true, true, null, ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY);*/
        //?}
    }

    @Test
    void aLiveLightChangeBetweenBuildsIsVisibleEvenWithTheSameBlockSnapshot() {
        SyntheticRegion region = new SyntheticRegion(0, 0, 0, (x, y, z) -> null, 0, 0, false);
        SectionBlockCache cache = new SectionBlockCache();
        BlockPos edge = new BlockPos(16, 0, 0);
        region.setLight(16, 0, 0, 15, 0);
        cache.init(region, SectionPos.of(0, 0, 0));
        int index = SectionBlockCache.idx(16, 0, 0);
        int first = cache.getLight(index, 16, 0, 0);
        assertEquals(net.minecraft.client.renderer.LevelRenderer.getLightColor(region, edge), first);
        region.setLight(16, 0, 0, 4, 8);
        int second = net.minecraft.client.renderer.LevelRenderer.getLightColor(region, edge);
        assertTrue(first != second);
        cache.init(region, SectionPos.of(0, 0, 0));
        assertEquals(second, cache.getLight(index, 16, 0, 0));
        cache.clearRefs();
        org.junit.jupiter.api.Assertions.assertNull(cache.region);
    }

    @Test
    void verifierIgnoresOnlyVertexPadding() {
        ByteBuffer a = ByteBuffer.allocate(32), b = ByteBuffer.allocate(32);
        b.put(31, (byte) 1);
        org.junit.jupiter.api.Assertions.assertNull(MeshVerifier.diffBuffer("edge", a, b, 32));
        b.put(24, (byte) 1);
        assertTrue(MeshVerifier.diffBuffer("edge", a, b, 32).contains("byte 24"));
    }

    @Test
    void onlySimpleModelsOnFixedShapesUseDirectRendering() {
        SimpleBakedModel model = cubeModel(-1, true, true, -1, 0, 0);
        BlockState stone = Blocks.STONE.defaultBlockState();
        assertTrue(SectionMesher.simple(model, stone));
        BakedModel wrapper = new WeightedBakedModel.Builder().add(model, 1).add(model, 2).build();
        assertTrue(!SectionMesher.simple(wrapper, stone));
        var dynamic = net.minecraft.core.registries.BuiltInRegistries.BLOCK.stream()
                .filter(block -> block.hasDynamicShape()).findFirst().orElseThrow();
        assertTrue(!SectionMesher.simple(model, dynamic.defaultBlockState()));
    }

    @Test
    void fastModelRendererMatchesVanillaByteForBitAcrossBiomesAndShapes() {
        Holder<Biome>[] palette = new Holder[]{
                Holder.direct(makeBiome(0.8F, 0.4F, 0x3F76E4, 0x91BD59, 0x77AB2F, BiomeSpecialEffects.GrassColorModifier.NONE)),
                Holder.direct(makeBiome(0.7F, 0.8F, 0x3F76E4, 0x507A32, 0x59AE30, BiomeSpecialEffects.GrassColorModifier.DARK_FOREST)),
                Holder.direct(makeBiome(0.8F, 0.9F, 0x617B64, 0x6A7039, 0x6A7039, BiomeSpecialEffects.GrassColorModifier.SWAMP)),
                Holder.direct(makeBiome(2.0F, 0.0F, 0x3F76E4, 0xBFB755, 0xAEA42A, BiomeSpecialEffects.GrassColorModifier.NONE))
        };
        BiomeManager.NoiseBiomeSource biomes = (qx, qy, qz) ->
                palette[Math.floorMod(qx * 31 ^ qy * 17 ^ qz * 13, palette.length)];

        BlockColors blockColors = new BlockColors();
        blockColors.register((st, lvl, p, tint) -> lvl != null && p != null ? BiomeColors.getAverageGrassColor(lvl, p) : 0x91BD59,
                Blocks.GRASS_BLOCK, Blocks.SHORT_GRASS);
        blockColors.register((st, lvl, p, tint) -> lvl != null && p != null ? BiomeColors.getAverageFoliageColor(lvl, p) : 0x48B518,
                Blocks.OAK_LEAVES);
        ModelBlockRenderer vanilla = new ModelBlockRenderer(blockColors);
        FastModelRenderer fast = new FastModelRenderer();
        SectionBlockCache cache = new SectionBlockCache();

        SimpleBakedModel stoneModel = cubeModel(-1, true, true, -1, 0, 0);
        SimpleBakedModel tintedCube = cubeModel(0, true, true, -1, 0, 0);
        SimpleBakedModel glassModel = cubeModel(-1, true, true, -1, 0, 0);
        SimpleBakedModel torchModel = plantModel(-1);
        SimpleBakedModel stairs = stairModel();
        SimpleBakedModel grassPlant = plantModel(0);
        SimpleBakedModel flowerPlant = plantModel(-1);
        BakedModel weightedStone = new WeightedBakedModel.Builder()
                .add(stoneModel, 3)
                .add(cubeModel(-1, true, true, 0x8FEEEEEE, 0x00F000A0, 0x007F0000), 2)
                .build();

        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState grassBlock = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState();
        BlockState glass = Blocks.GLASS.defaultBlockState();
        BlockState stairState = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH);
        BlockState shortGrass = Blocks.SHORT_GRASS.defaultBlockState();
        BlockState poppy = Blocks.POPPY.defaultBlockState();
        BlockState torch = Blocks.TORCH.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();

        Map<BlockState, BakedModel> models = Map.of(
                stone, weightedStone,
                grassBlock, tintedCube,
                leaves, tintedCube,
                glass, glassModel,
                stairState, stairs,
                shortGrass, grassPlant,
                poppy, flowerPlant,
                torch, torchModel
        );

        int baseX = -16, baseY = 64, baseZ = 32;
        SectionPos sectionPos = SectionPos.of(baseX >> 4, baseY >> 4, baseZ >> 4);

        for (int blendRadius : new int[]{0, 2, 7}) {
            for (boolean constantAmbient : new boolean[]{false, true}) {
                SyntheticRegion region = new SyntheticRegion(baseX, baseY, baseZ, biomes, 424242L, blendRadius, constantAmbient);

                // Populate ground, walls, border blocks (-1 and 16), glass pairs, stairs, offset plants, water, and torches.
                for (int lz = -1; lz <= 16; lz++) {
                    for (int lx = -1; lx <= 16; lx++) {
                        region.set(lx, 0, lz, stone);
                        region.set(lx, 1, lz, ((lx + lz) & 1) == 0 ? grassBlock : stone);
                        int sky = Math.max(0, 15 - Math.abs(lx - 8) - Math.abs(lz - 8) / 2);
                        int blk = Math.max(0, 14 - Math.abs(lx - 4) - Math.abs(lz - 4));
                        for (int ly = -1; ly <= 6; ly++) {
                            region.setLight(lx, ly, lz, sky, Math.max(0, blk - Math.abs(ly - 2)));
                        }
                    }
                }
                // Glass adjacent to glass (skipRendering) and adjacent to stone (occluded)
                region.set(2, 2, 2, glass);
                region.set(3, 2, 2, glass);
                region.set(2, 2, 3, stone);
                // Stairs on corners and edges (including section boundary lx=0, lz=15)
                region.set(0, 2, 0, stairState);
                region.set(15, 2, 15, stairState);
                region.set(6, 2, 6, stairState);
                region.set(6, 3, 6, leaves);
                // Plants with BlockState.getOffset()
                region.set(5, 2, 5, shortGrass);
                region.set(7, 2, 9, poppy);
                region.set(0, 2, 15, shortGrass);
                // Light-emitting torch (flat path even when AO is on) & water neighbor
                region.set(4, 2, 4, torch);
                region.set(8, 1, 8, water);
                region.set(9, 1, 8, water);
                // Floating leaves canopy
                for (int lx = 10; lx <= 13; lx++) {
                    for (int lz = 10; lz <= 13; lz++) {
                        region.set(lx, 4, lz, leaves);
                    }
                }

                for (boolean useAo : new boolean[]{true, false}) {
                    byte[] expectedBytes;
                    try (ByteBufferBuilder rawRef = new ByteBufferBuilder(1 << 20)) {
                        BufferBuilder refBuf = new BufferBuilder(rawRef, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
                        PoseStack refPose = new PoseStack();
                        RandomSource refRand = new LegacyRandomSource(0L);
                        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                        ModelBlockRenderer.enableCaching();
                        try {
                            for (int lz = 0; lz < 16; lz++) {
                                for (int ly = 0; ly < 6; ly++) {
                                    for (int lx = 0; lx < 16; lx++) {
                                        pos.set(baseX + lx, baseY + ly, baseZ + lz);
                                        BlockState st = region.getBlockState(pos);
                                        BakedModel m = models.get(st);
                                        if (m == null) {
                                            continue;
                                        }
                                        refPose.pushPose();
                                        refPose.translate((float) lx, (float) ly, (float) lz);
                                        var off = st.getOffset(region, pos);
                                        refPose.translate(off.x, off.y, off.z);
                                        long seed = st.getSeed(pos);
                                        //? if neoforge {
                                        boolean ao = useAo && st.getLightEmission(region, pos) == 0 && m.useAmbientOcclusion();
                                        //?} else {
                                        /*boolean ao = useAo && st.getLightEmission() == 0 && m.useAmbientOcclusion();*/
                                        //?}
                                        if (ao) {
                                            //? if neoforge {
                                            vanilla.tesselateWithAO(region, m, st, pos, refPose, refBuf, true, refRand, seed, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, RenderType.solid());
                                            //?} else {
                                            /*vanilla.tesselateWithAO(region, m, st, pos, refPose, refBuf, true, refRand, seed, OverlayTexture.NO_OVERLAY);*/
                                            //?}
                                        } else {
                                            //? if neoforge {
                                            vanilla.tesselateWithoutAO(region, m, st, pos, refPose, refBuf, true, refRand, seed, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, RenderType.solid());
                                            //?} else {
                                            /*vanilla.tesselateWithoutAO(region, m, st, pos, refPose, refBuf, true, refRand, seed, OverlayTexture.NO_OVERLAY);*/
                                            //?}
                                        }
                                        refPose.popPose();
                                    }
                                }
                            }
                        } finally {
                            ModelBlockRenderer.clearCache();
                        }
                        MeshData mesh = refBuf.build();
                        assertTrue(mesh != null && mesh.drawState().vertexCount() > 0);
                        ByteBuffer vb = mesh.vertexBuffer();
                        expectedBytes = new byte[vb.remaining()];
                        vb.get(expectedBytes);
                        mesh.close();
                    }

                    byte[] actualBytes;
                    try (RawBlockWriter fastWriter = new RawBlockWriter(4096);
                         ByteBufferBuilder dummyRaw = new ByteBufferBuilder(1024)) {
                        BufferBuilder dummyConsumer = new BufferBuilder(dummyRaw, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
                        PoseStack fastPose = new PoseStack();
                        SingleThreadedRandomSource fastRand = new SingleThreadedRandomSource(0L);
                        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                        cache.init(region, sectionPos);
                        for (int lz = 0; lz < 16; lz++) {
                            for (int ly = 0; ly < 6; ly++) {
                                for (int lx = 0; lx < 16; lx++) {
                                    int pIdx = SectionBlockCache.idx(lx, ly, lz);
                                    BlockState st = cache.getState(pIdx, lx, ly, lz);
                                    BakedModel m = models.get(st);
                                    if (m == null) {
                                        continue;
                                    }
                                    pos.set(baseX + lx, baseY + ly, baseZ + lz);
                                    long seed = st.getSeed(pos);
                                    //? if neoforge {
                                    fast.tesselateBlock(cache, blockColors, m, m, st, pos, lx, ly, lz, pIdx,
                                            fastPose, dummyConsumer, fastWriter, fastRand, seed, useAo, ModelData.EMPTY, RenderType.solid());
                                    //?} else {
                                    /*fast.tesselateBlock(cache, blockColors, m, m, st, pos, lx, ly, lz, pIdx,
                                            fastPose, dummyConsumer, fastWriter, fastRand, seed, useAo);*/
                                    //?}
                                }
                            }
                        }
                        cache.clearRefs();
                        actualBytes = fastWriter.toByteArray();
                    }

                    assertEquals(expectedBytes.length, actualBytes.length,
                            () -> "Byte length mismatch for r=" + blendRadius + " amb=" + constantAmbient + " ao=" + useAo);
                    // Zero out padding byte 31 of each 32-byte vertex (uninitialized by both BufferBuilder and BlockQuadWriter).
                    for (int i = 31; i < expectedBytes.length; i += 32) {
                        expectedBytes[i] = 0;
                        actualBytes[i] = 0;
                    }
                    assertArrayEquals(expectedBytes, actualBytes,
                            () -> "Vertex byte mismatch for r=" + blendRadius + " amb=" + constantAmbient + " ao=" + useAo);
                }
            }
        }
    }
}
//?}
