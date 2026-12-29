package net.bichal.mods.tessera.compat;

import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.requiredmods.RequiredMods;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The {@code plugin} of the mixin configuration. None of it is applied while a mod Tessera needs is missing, and what draws entities
 * faster only without the mods that replace the same code: it is not in the list of the configuration, but here.
 */
public final class OptionalMixins implements IMixinConfigPlugin {

    private static volatile Set<String> targets = Set.of();

    /** The classes that Tessera's mixins are for, those that are not there included. */
    public static Set<String> targets() {
        return targets;
    }

    //? >=1.21.10 && <26.4 {
    /*private static final List<String> REGION_MIXIN_NAMES = List.of(
            //? >=26.1
            /^"RegionDispatcherMixin",^/
            "RegionLevelRendererMixin", "RegionRenderSectionMixin", "RegionDrawCallsMixin",
            "CompiledSectionMeshMixin", "ChunkSectionsToRenderMixin", "GlBufferAccessor", "GlRenderPassAccessor");
    private static volatile boolean regionUnavailable;

    public static boolean regionUnavailable() {
        return regionUnavailable;
    }

    private static boolean hasTarget(String target) {
        try {
            org.spongepowered.asm.service.MixinService.getService().getBytecodeProvider().getClassNode(target, false);
            return true;
        } catch (ClassNotFoundException | java.io.IOException | IllegalArgumentException e) {
            return false;
        }
    }
    *///?}

    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        if (RequiredMods.missing()) {
            return false;
        }
        //? >=1.21.10 && <26.4 {
        /*if (REGION_MIXIN_NAMES.contains(mixin.substring(mixin.lastIndexOf('.') + 1)) && !hasTarget(target)) {
            regionUnavailable = true;
            return false;
        }
        *///?}
        return true;
    }

    @Override
    public List<String> getMixins() {
        List<String> mixins = new ArrayList<>();
        if (MixinEnvironment.getCurrentEnvironment().getSide() != MixinEnvironment.Side.CLIENT || RequiredMods.missing()) {
            return mixins;
        }
        //? <=1.21.10 {
        if (Mods.isLoaded("sodium") || Mods.isLoaded("embeddium")) {
            mixins.add("LegacySodiumOptionsMixin");
        }
        //?}
        String game = Mods.gameVersion();
        boolean optifine = ModCompat.optifine();
        // Sodium and its forks sort quads in a way of their own. The file for 1.21.10 also loads on 1.21.5 to 1.21.8, where the
        // points to sort come in another form.
        boolean sodium = ModCompat.sodium();
        if (!sodium /*? if =1.21.10 {*//*&& (game.equals("1.21.10") || game.equals("1.21.9"))*//*?}*/) {
            mixins.add("VertexSortingMixin");
        }
        // What draws batches in a way of its own.
        boolean replaced = ModCompat.drawsBatches();
        boolean worldMod = ModCompat.drawsWorld();
        if (!worldMod) {
            mixins.addAll(List.of("BlockTintCacheDataMixin", "BlockTintCacheMixin", "BiomeTintLevelMixin"));
            //? <26.4 {
            if (Mods.compareVersions(game, "26.3") < 0) { // from there on the field has another type, and BiomeBlender goes another way
                mixins.add("BiomeManagerAccessor");
            }
            //?}
            //? >=1.21.10 && <26.4
            /*mixins.addAll(List.of("DrawCallsMixin", "VertexArrayCacheMixin"));*/
            //? >=1.21.10 && <26.4 {
            /*if (Mods.compareVersions(game, "26.2") < 0) { // from there on sections do not know it, and the game's own way is used
                mixins.add("SectionMarkedMixin");
            }
            *///?}
            //? >=26.4
            /*mixins.addAll(List.of("LevelExtractorMixin", "SectionDirtyMixin"));*/
            //? >=1.21 && <1.21.10 {
            if ((game.equals("1.21.1") || game.equals("1.21")) /*? if fabric {*//*&& !Mods.isLoaded("fabric-renderer-indigo")*//*?}*/) {
                mixins.addAll(List.of("SectionCompilerMixin", "MeshTargetsMixin", "WeightedBakedModelAccessor",
                        "RenderChunkMixin", "PalettedDataMixin", "SimpleBakedModelAccessor", "ModelBlockRendererAccessor"));
                //? if neoforge
                mixins.add("ChunkRenderTypeSetAccessor");
            }
            //?}
        }
        //? <26.4 {
        if (!sodium && !replaced) {
            mixins.add("SortedBatchMixin");
            //? >=1.21
            mixins.add("SortedBatchesMixin");
        }
        //?}
        // With Sodium as well: it mixes the colours in a way of its own, but from as many biomes.
        //? <1.21.11
        mixins.addAll(List.of("LevelBiomesMixin", "SkyColorMixin", "FogColorMixin", "CubicSamplerMixin", "AmbientParticlesMixin"));
        //? <1.21.10 {
        // The file for 1.21.1 also loads on 1.21.2 to 1.21.4, where that class has another name and the game does not need it any
        // more. Sodium has the same.
        boolean later = List.of("1.21.2", "1.21.3", "1.21.4").contains(game);
        if (!sodium && !optifine && !later) {
            mixins.add("ShaderInstanceMixin");
        }
        if (!replaced && !later) {
            mixins.add("DebugLinesMixin");
            //? >=1.21 {
            mixins.addAll(List.of("GuiGraphicsAccessor", "FrameBufferBuilderMixin", "FontReloadMixin"));
            if (!sodium) {
                mixins.add("ShaderSamplersMixin");
            }
            //?}
        }
        if (!sodium && !optifine) { // Sodium does the same
            mixins.addAll(List.of("PoseStackMixin", "PoseMixin"));
        }
        if (replaced) {
            return mixins;
        }
        // One draw call for each type of the entities (EntityBatches). Sodium and its forks draw them as the game does.
        mixins.addAll(List.of("BatchedTypeMixin", "CompositeStateAccessor", "DrawnAtOnceMixin", "EntityBatchesMixin", "EntityLoopMixin"));
        //?}
        //? >=1.21.10 && <26.4 {
        /*// Regional terrain drawing for 1.21.6–26.1. The 1.21.10 jar also loads on 1.21.5 and 1.21.6; the 26.1 jar also
        // loads on 26.2–26.3 where Vulkan/RenderPearl replaces the OpenGL backend. Missing targets turn regions off cleanly.
        boolean regionSupported = !sodium && !replaced;
        //? =1.21.10
        /^regionSupported &= !game.equals("1.21.5");^/
        //? >=26.1
        /^regionSupported &= game.startsWith("26.1");^/
        if (regionSupported) {
            mixins.addAll(REGION_MIXIN_NAMES);
        } else {
            regionUnavailable = true;
        }
        *///?}
        //? >=1.21 && <1.21.10 {
        // Their vertices written at once (DirectVertexWriter), which Sodium does as well. The file for 1.21.1 also loads on
        // 1.21.2 to 1.21.4, which have other quads.
        if ((game.equals("1.21.1") || game.equals("1.21")) && !sodium) {
            mixins.addAll(List.of("DirectBufferBuilderMixin", "SpriteCoordinatesAccessor", "VertexConsumerBulkMixin", "ModelPartCubeMixin",
                    "BakedGlyphMixin", "FontManagerMixin", "StringRenderOutputMixin", "SingleQuadParticleMixin"));
            //? if neoforge
            mixins.add("NeoForgeBulkMixin");
        }
        //?}
        //? >=1.21.10 {
        /*// The same for quads and cubes. The file for 26.1 also loads on 26.2 and 26.3, which have other buffers, and the one for
        // 1.21.10 on 1.21.5 to 1.21.8, where only the corners of a cube come in another form.
        boolean buffers = !sodium && !replaced /^? if =26.1 {^//^&& game.startsWith("26.1")^//^?}^/;
        if (buffers) {
            mixins.addAll(List.of("DirectBufferBuilderMixin", "VertexConsumerBulkMixin"));
            //? =1.21.11 || >=26.4
            mixins.add("QuadParticleStateMixin");
            //? if neoforge && <1.21.11
            mixins.add("NeoForgeBulkMixin");
            //? >=26.4
            mixins.addAll(List.of("TerrainDrawsMixin", "TerrainAllocationMixin"));
        }
        if (buffers /^? if =1.21.10 {^//^&& (game.equals("1.21.10") || game.equals("1.21.9"))^//^?}^/) {
            mixins.add("ModelPartCubeMixin");
            //? <26.4
            mixins.add("SpriteCoordinatesAccessor");
        }
        *///?}
        return mixins;
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> mine, Set<String> others) {
        targets = Set.copyOf(mine);
    }

    @Override
    public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {
    }

    @Override
    public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
        //? >=1.21 && <1.21.10 {
        switch (mixin.substring(mixin.lastIndexOf('.') + 1)) {
            case "SectionCompilerMixin", "MeshTargetsMixin", "ModelBlockRendererAccessor", "RenderChunkMixin",
                    "SimpleBakedModelAccessor", "WeightedBakedModelAccessor" ->
                    MeshCompatibility.inspect(node);
        }
        //?}
    }
}
