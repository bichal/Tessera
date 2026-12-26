//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.bichal.mods.tessera.mixin.ModelBlockRendererAccessor;
import net.bichal.mods.tessera.mixin.WeightedBakedModelAccessor;
//? if neoforge {
import net.bichal.mods.tessera.mixin.ChunkRenderTypeSetAccessor;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.lighting.LightPipelineAwareModelBlockRenderer;
import net.neoforged.neoforge.common.NeoForgeConfig;
//?}
import net.minecraft.CrashReport;
import net.minecraft.CrashReportCategory;
import net.minecraft.ReportedException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.util.random.WeightedEntry;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SingleThreadedRandomSource;
import net.minecraft.world.level.material.FluidState;

import java.util.BitSet;
import java.util.List;

/**
 * {@code fasterWorld}: compiles section meshes on worker threads with the exact same vertices and order as
 * {@link SectionCompiler#compile}, backed by an unpacked 18x18x18 {@link SectionBlockCache}, zero-allocation
 * {@link FastModelRenderer}, and direct BLOCK {@link BlockQuadWriter}.
 */
public final class SectionMesher {

    private static final List<RenderType> CHUNK_LAYERS_LIST = RenderType.chunkBufferLayers();
    private static final RenderType[] CHUNK_LAYERS = CHUNK_LAYERS_LIST.toArray(new RenderType[0]);
    private static final RenderType TRANSLUCENT = RenderType.translucent();

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();
    private static final BlockState VOID_AIR = Blocks.VOID_AIR.defaultBlockState();

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private SectionMesher() {
    }

    @SuppressWarnings("unchecked")
    public static SectionCompiler.Results compile(
            BlockRenderDispatcher blockRenderer,
            BlockEntityRenderDispatcher blockEntityRenderer,
            SectionPos sectionPos,
            RenderChunkRegion region,
            VertexSorting vertexSorting,
            SectionBufferBuilderPack pack
    ) {
        Scratch s = SCRATCH.get();
        SectionCompiler.Results results = new SectionCompiler.Results();
        VisGraph visGraph = new VisGraph();
        PoseStack poseStack = s.poseStack;
        SingleThreadedRandomSource random = s.random;
        BlockPos.MutableBlockPos pos = s.pos;
        BufferBuilder[] builders = s.builders;
        DirectVertexWriter[] writers = s.writers;
        SectionBlockCache cache = s.blockCache;
        FastModelRenderer fastModel = s.modelRenderer;
        ModelBlockRenderer modelRenderer = blockRenderer.getModelRenderer();

        int baseX = sectionPos.minBlockX();
        int baseY = sectionPos.minBlockY();
        int baseZ = sectionPos.minBlockZ();
        boolean globalAo = Minecraft.useAmbientOcclusion();
        BlockColors blockColors = ((ModelBlockRendererAccessor) modelRenderer).tessera$blockColors();
        //? if neoforge {
        boolean useFastModel = !NeoForgeConfig.CLIENT.experimentalForgeLightPipelineEnabled.get()
                && (modelRenderer.getClass() == LightPipelineAwareModelBlockRenderer.class
                || modelRenderer.getClass() == ModelBlockRenderer.class);
        //?} else {
        /*boolean useFastModel = modelRenderer.getClass() == ModelBlockRenderer.class;*/
        //?}

        ModelBlockRenderer.enableCaching();
        try {
            boolean allAir = cache.init(region, sectionPos);
            if (!allAir) {
                // Exact same iteration order as BlockPos.betweenClosed: z outer, y middle, x inner.
                for (int lz = 0; lz < 16; lz++) {
                    int wz = baseZ + lz;
                    int zOff = (lz + 1) * SectionBlockCache.PLANE;
                    for (int ly = 0; ly < 16; ly++) {
                        int wy = baseY + ly;
                        int yOff = zOff + (ly + 1) * SectionBlockCache.SIDE + 1;
                        for (int lx = 0; lx < 16; lx++) {
                            int pIdx = yOff + lx;
                            BlockState state = cache.getState(pIdx, lx, ly, lz);
                            if (state == AIR || state == CAVE_AIR || state == VOID_AIR) {
                                continue;
                            }
                            pos.set(baseX + lx, wy, wz);
                            if (state.isSolidRender(region, pos)) {
                                visGraph.setOpaque(pos);
                            }
                            if (state.hasBlockEntity()) {
                                BlockEntity be = region.getBlockEntity(pos);
                                if (be != null) {
                                    handleBlockEntity(blockEntityRenderer, results, be);
                                }
                            }
                            FluidState fluid = state.getFluidState();
                            if (!fluid.isEmpty()) {
                                RenderType fluidType = ItemBlockRenderTypes.getRenderLayer(fluid);
                                BufferBuilder fb = getOrBeginLayer(builders, writers, pack, fluidType);
                                blockRenderer.renderLiquid(pos, region, fb, state, fluid);
                            }
                            if (state.getRenderShape() == RenderShape.MODEL) {
                                BakedModel model = blockRenderer.getBlockModel(state);
                                //? if neoforge {
                                ModelData modelData = model.getModelData(region, pos, state, region.getModelData(pos));
                                long seed = state.getSeed(pos);
                                BakedModel outerModel = model;
                                BakedModel quadModel = model;
                                ChunkRenderTypeSet renderTypes;
                                random.setSeed(seed);
                                if (model.getClass() == WeightedBakedModel.class) {
                                    BakedModel picked = pickWeighted((WeightedBakedModelAccessor) model, random);
                                    if (picked == null) {
                                        continue;
                                    }
                                    renderTypes = picked.getRenderTypes(state, random, modelData);
                                    BakedModel wrapped = ((WeightedBakedModelAccessor) model).tessera$wrapped();
                                    if (picked.getClass() == SimpleBakedModel.class) {
                                        quadModel = picked;
                                        if (wrapped.getClass() == SimpleBakedModel.class
                                                && picked.useAmbientOcclusion() == wrapped.useAmbientOcclusion()) {
                                            outerModel = picked;
                                        }
                                    }
                                } else {
                                    renderTypes = model.getRenderTypes(state, random, modelData);
                                }
                                BitSet bits = ((ChunkRenderTypeSetAccessor) (Object) renderTypes).tessera$bits();
                                for (int bit = bits.nextSetBit(0); bit >= 0; bit = bits.nextSetBit(bit + 1)) {
                                    RenderType rt = CHUNK_LAYERS[bit];
                                    BufferBuilder bb = builders[bit];
                                    if (bb == null) {
                                        bb = new BufferBuilder(pack.buffer(rt), VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
                                        builders[bit] = bb;
                                        writers[bit] = DirectVertexWriter.model(bb);
                                    }
                                    if (useFastModel && modelData == ModelData.EMPTY && simple(outerModel, state)) {
                                        renderBlockFast(fastModel, cache, blockColors, outerModel, quadModel, state, pos,
                                                lx, ly, lz, pIdx, poseStack, bb, writers[bit], random, seed, globalAo, modelData, rt);
                                    } else {
                                        poseStack.setIdentity();
                                        poseStack.translate(lx, ly, lz);
                                        blockRenderer.renderBatched(state, pos, region, poseStack, bb, true, random, modelData, rt);
                                    }
                                }
                                //?} else {
                                /*long seed = state.getSeed(pos);
                                BakedModel outerModel = model;
                                BakedModel quadModel = model;
                                if (model.getClass() == WeightedBakedModel.class) {
                                    random.setSeed(seed);
                                    BakedModel picked = pickWeighted((WeightedBakedModelAccessor) model, random);
                                    if (picked == null) {
                                        continue;
                                    }
                                    BakedModel wrapped = ((WeightedBakedModelAccessor) model).tessera$wrapped();
                                    if (picked.getClass() == SimpleBakedModel.class) {
                                        quadModel = picked;
                                        if (wrapped.getClass() == SimpleBakedModel.class
                                                && picked.useAmbientOcclusion() == wrapped.useAmbientOcclusion()) {
                                            outerModel = picked;
                                        }
                                    }
                                }
                                RenderType rt = ItemBlockRenderTypes.getChunkRenderType(state);
                                int bit = layerIndex(rt);
                                BufferBuilder bb = builders[bit];
                                if (bb == null) {
                                    bb = new BufferBuilder(pack.buffer(rt), VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
                                    builders[bit] = bb;
                                    writers[bit] = DirectVertexWriter.model(bb);
                                }
                                if (useFastModel && simple(outerModel, state)) {
                                    renderBlockFast(fastModel, cache, blockColors, outerModel, quadModel, state, pos,
                                            lx, ly, lz, pIdx, poseStack, bb, writers[bit], random, seed, globalAo);
                                } else {
                                    poseStack.setIdentity();
                                    poseStack.translate(lx, ly, lz);
                                    blockRenderer.renderBatched(state, pos, region, poseStack, bb, true, random);
                                }*/
                                //?}
                            }
                        }
                    }
                }
            }

            for (int i = 0; i < builders.length; i++) {
                BufferBuilder bb = builders[i];
                if (bb != null) {
                    builders[i] = null;
                    writers[i] = null;
                    finishLayer(CHUNK_LAYERS[i], bb, pack, vertexSorting, results);
                }
            }
            results.visibilitySet = visGraph.resolve();
            return results;
        } catch (RuntimeException | Error failure) {
            results.release();
            throw failure;
        } finally {
            for (int i = 0; i < builders.length; i++) {
                builders[i] = null;
                writers[i] = null;
            }
            cache.clearRefs();
            while (!poseStack.clear()) {
                poseStack.popPose();
            }
            poseStack.setIdentity();
            ModelBlockRenderer.clearCache();
        }
    }

    private static void finishLayer(RenderType rt, BufferBuilder bb, SectionBufferBuilderPack pack,
                                    VertexSorting vertexSorting, SectionCompiler.Results results) {
        MeshData meshData = bb.build();
        if (meshData != null) {
            results.renderedLayers.put(rt, meshData);
            if (rt == TRANSLUCENT) {
                results.transparencyState = meshData.sortQuads(pack.buffer(TRANSLUCENT), vertexSorting);
            }
        }
    }

    private static BufferBuilder getOrBeginLayer(BufferBuilder[] builders, DirectVertexWriter[] writers,
                                                 SectionBufferBuilderPack pack, RenderType rt) {
        int id = layerIndex(rt);
        BufferBuilder bb = builders[id];
        if (bb == null) {
            ByteBufferBuilder raw = pack.buffer(rt);
            bb = new BufferBuilder(raw, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            builders[id] = bb;
            writers[id] = DirectVertexWriter.model(bb);
        }
        return bb;
    }

    static boolean simple(BakedModel model, BlockState state) {
        return model.getClass() == SimpleBakedModel.class && !state.getBlock().hasDynamicShape();
    }

    private static int layerIndex(RenderType rt) {
        //? if neoforge {
        return rt.getChunkLayerId();
        //?} else {
        /*for (int i = 0; i < CHUNK_LAYERS.length; i++) {
            if (CHUNK_LAYERS[i] == rt) {
                return i;
            }
        }
        return 0;*/
        //?}
    }

    private static BakedModel pickWeighted(WeightedBakedModelAccessor weighted, RandomSource random) {
        int index = Math.abs((int) random.nextLong()) % weighted.tessera$totalWeight();
        List<WeightedEntry.Wrapper<BakedModel>> list = weighted.tessera$list();
        for (int i = 0, n = list.size(); i < n; i++) {
            WeightedEntry.Wrapper<BakedModel> entry = list.get(i);
            index -= entry.getWeight().asInt();
            if (index < 0) {
                return entry.data();
            }
        }
        return null;
    }

    //? if neoforge {
    private static void renderBlockFast(FastModelRenderer fastModel, SectionBlockCache cache, BlockColors blockColors,
                                        BakedModel outerModel, BakedModel quadModel, BlockState state, BlockPos pos,
                                        int lx, int ly, int lz, int pIdx, PoseStack poseStack, BufferBuilder buffer,
                                        DirectVertexWriter writer, RandomSource random, long seed, boolean globalAo,
                                        ModelData modelData, RenderType renderType) {
        try {
            fastModel.tesselateBlock(cache, blockColors, outerModel, quadModel, state, pos, lx, ly, lz, pIdx,
                    poseStack, buffer, writer, random, seed, globalAo, modelData, renderType);
        } catch (Throwable t) {
            CrashReport report = CrashReport.forThrowable(t, "Tesselating block in world");
            CrashReportCategory.populateBlockDetails(report.addCategory("Block being tesselated"), cache.region, pos, state);
            throw new ReportedException(report);
        }
    }

    //?} else {
    /*private static void renderBlockFast(FastModelRenderer fastModel, SectionBlockCache cache, BlockColors blockColors,
                                        BakedModel outerModel, BakedModel quadModel, BlockState state, BlockPos pos,
                                        int lx, int ly, int lz, int pIdx, PoseStack poseStack, BufferBuilder buffer,
                                        DirectVertexWriter writer, RandomSource random, long seed, boolean globalAo) {
        try {
            fastModel.tesselateBlock(cache, blockColors, outerModel, quadModel, state, pos, lx, ly, lz, pIdx,
                    poseStack, buffer, writer, random, seed, globalAo);
        } catch (Throwable t) {
            CrashReport report = CrashReport.forThrowable(t, "Tesselating block in world");
            CrashReportCategory.populateBlockDetails(report.addCategory("Block being tesselated"), cache.region, pos, state);
            throw new ReportedException(report);
        }
    }

    */
    //?}

    private static <E extends BlockEntity> void handleBlockEntity(BlockEntityRenderDispatcher dispatcher,
                                                                  SectionCompiler.Results results, E blockEntity) {
        BlockEntityRenderer<E> renderer = dispatcher.getRenderer(blockEntity);
        if (renderer != null) {
            // NeoForge excludes global renderers from the local list (MC-112730). Fabric keeps both.
            boolean global = renderer.shouldRenderOffScreen(blockEntity);
            if (global) {
                results.globalBlockEntities.add(blockEntity);
            }
            //? if neoforge
            if (!global)
            {
                results.blockEntities.add(blockEntity);
            }
        }
    }

    private static final class Scratch {
        final PoseStack poseStack = new PoseStack();
        final SingleThreadedRandomSource random = new SingleThreadedRandomSource(0L);
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        final BufferBuilder[] builders = new BufferBuilder[CHUNK_LAYERS.length];
        final DirectVertexWriter[] writers = new DirectVertexWriter[CHUNK_LAYERS.length];
        final SectionBlockCache blockCache = new SectionBlockCache();
        final FastModelRenderer modelRenderer = new FastModelRenderer();
    }
}
//?}
