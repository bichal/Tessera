package net.bichal.mods.tessera.health;

import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.celeris.settings.Setting;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.MipFilter;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** A part of Tessera that can be turned off by itself when it does not work ({@link Health}). */
public enum Module implements Failsafe.Part {

    /** Atlases: all of it but what the others are. */
    COMPRESSION(off -> {
        off.put(Config.DISABLE_NATIVE_COMPRESSION, true);
        off.put(Config.COMPRESS_GUI_ATLAS, false);
        off.put(Config.COMPRESS_LOOSE_TEXTURES, false);
        off.put(Config.MIP_STREAMING, false);
    }, "InPlaceAtlasCompressor", "AtlasPixels", "Fingerprint", "AtlasEncoder", "TiledAtlasEncoder", "StripOrder",
            "AtlasUpload", "CompressionPipeline",
            "JniCompressionBackend", "SoftwareCompressionBackend", "AtlasKernel", "TesseraRuntime", "StreamedUpload", "VulkanTextures", "AtlasFormats", "MipChainBuilder",
            "CompressedAtlas", "CompressedLevel", "CompressedAtlases", "ReusedBlocks", "BoxFilter", "TransparentTexelBleed", "ExactTransparency", "BlockMath",
            "Bc1PunchThrough", "Bc7Decoder", "SoftwareBc1Encoder", "SoftwareBc7Encoder", "SoftwareAstcEncoder"),
    ANIMATIONS(off -> off.put(Config.COMPRESS_ANIMATED_ATLASES, false), "CompressedAnimationUploader", "DeepLevels", "FrameEncoder",
            "AnimationWorker", "AnimationPrecode", "AnimationFrames", "AnimationReader", "AnimationPrecoder", "AtlasPlayer",
            "AnimationPboRing", "UncompressedAnimationBank", "BlockCache", "DynamicSprites"),
    GPU(off -> {
        off.put(Config.EVERYTHING_ON_GPU, false);
        off.put(Config.GPU_COMPRESSION, false);
        off.put(Config.ANIMATION_FRAMES_IN_VRAM, false);
    }, "GpuPipeline", "GpuEncodeJob", "GpuBlocks", "GpuQuads", "GpuAnimations", "GpuAtlasTask", "AtlasGaps", "GpuStoreTask", "GpuFrames",
            "GpuFrameBank", "ShelfPages", "UploadRelay", "GpuBc7Encoder", "ComputeBc7Encoder", "GpuEncoderCheck", "GpuDispatch", "GpuCapabilities", "GpuCompression"),
    LAYOUT(off -> {
        off.put(Config.ARRANGE_ATLASES, false);
        off.put(Config.TRIM_ATLASES, false);
        //? if =1.21.1
        off.put(Config.DEDUPLICATE_SPRITES, false);
    }, "SpriteOrder", "CompactStitcher", "SpriteDeduplication"),
    PAGES(off -> {
        //? if =1.21.1
        off.put(Config.PAGED_ATLAS, false);
    }, "PagedBlocks", "PageShader", "PageLayout"),
    SIZES(off -> {
        off.put(Config.MAX_TEXTURE_RESOLUTION, 0);
        off.put(Config.EVEN_TEXTURE_SIZES, false);
        off.put(Config.FIT_TO_BUDGET, false);
    }, "AtlasFit"),
    MIPMAPS(off -> off.put(Config.MIPMAP_FILTER, MipFilter.GAME), "SpriteMips"),
    /** What rewrites the game's shaders, and with it what the shaders read. */
    SHADERS(off -> {
        off.put(Config.ANIMATIONS_IN_SHADER, false);
        off.put(Config.SPLIT_ANIMATIONS, false);
        off.put(Config.SMOOTH_ANIMATIONS, false);
        off.put(Config.TEXTURE_FILTERING, TextureFilter.GAME);
        off.put(Config.ANISOTROPIC_FILTERING, 0);
        off.put(Config.MIPMAP_BIAS, 0);
        off.put(Config.TEXTURE_VIEW, TextureView.OFF);
        off.put(Config.ENTITY_MIPMAPS, false);
        off.put(Config.MIP_STREAMING, false);
        off.put(Config.SURFACE_RELIEF, 0);
        off.put(Config.RELIEF_OUTLINES, false);
        off.put(Config.VARIED_TEXTURES, false);
        off.put(Config.GROUND_TRANSITIONS, false);
    }, "SurfaceShaders", "SurfaceTextures", "TexturePatches", "SceneView", "GroundMap", "AtlasShaders", "ShaderUnits", "ShaderCheck", "ShaderMods",
            "FilterShaders", "AnimationShaders", "ShaderAnimations", "MovingSprites", "ShaderTexture", "VulkanShaders", "TextureFiltering"),
    STREAMING(off -> off.put(Config.MIP_STREAMING, false), "AtlasStreaming", "StreamedAtlas", "SplitAtlas", "DetailFile"),
    ENTITIES(off -> off.put(Config.ENTITY_MIPMAPS, false), "EntityMipmaps"),
    LOOSE_TEXTURES(off -> off.put(Config.COMPRESS_LOOSE_TEXTURES, false), "LooseTextures", "LooseTexture", "LooseReadback",
            "LooseGpuTask", "LooseJob", "VulkanLooseJob", "LooseEncoder", "BoundTexture"),
    MEMORY(off -> {
        off.put(Config.RELEASE_SPRITE_IMAGES, false);
        off.put(Config.RELEASE_SPRITE_MIPMAPS, false);
    }, "SpriteImages"),
    /** Without it, textures are compressed again each time. Its folder can still be changed: that may be what is wrong. */
    CACHE(off -> {
    }, "AtlasCache", "AtlasChains"),
    VRAM(off -> off.put(Config.VRAM_BUDGET_AUTO, false), "VramBudgetEngine"),
    WORLD(off -> off.put(Config.FASTER_WORLD, false), "WorldDrawing", "KnownSections", "SectionLayers", "RepeatedBinds", "LevelRendererMixin", "RenderSectionMixin",
            "DrawCallsMixin", "VertexArrayCacheMixin", "UberBufferMixin", "TerrainRegions", "RegionUpload", "RegionCommands", "TranslucentCommands",
            "RegionCheck", "RegionSection", "LayerMesh", "LayerShader", "VertexRanges", "VertexRegion", "RegionSectionMixin", "SectionMarkedMixin", "SectionUploadMixin",
            "SectionRebuildMixin", "SectionResortMixin", "VertexBufferMixin",
            "SectionRegions", "RegionArena", "QuadFaces", "RegionalMesh", "RegionalPass", "SectionBuffer", "SectionContent", "SectionMeshes", "SectionDirtyMixin",
            "RegionLevelRendererMixin", "RegionRenderSectionMixin", "RegionDispatcherMixin", "RegionDrawCallsMixin",
            "CompiledSectionMeshMixin", "ChunkSectionsToRenderMixin", "GlBufferAccessor", "GlRenderPassAccessor",
            "MeshBuilding", "BiomeBlender", "BlockTintCacheMixin", "BlockTintCacheDataMixin", "BiomeTintLevelMixin", "BiomeManagerAccessor",
            "SectionMesher", "SectionBlockCache", "FastModelRenderer", "BlockQuadWriter", "FastRenderChunk", "FastTintCache", "PalettedData",
            "TintChunkData", "MeshCompatibility", "SectionCompilerMixin", "MeshTargetsMixin", "RenderChunkMixin", "PalettedDataMixin",
            "TerrainDraws", "TerrainDrawsMixin", "TerrainAllocationMixin", "NearbyBiomes", "LevelBiomesMixin", "SkyColorMixin", "FogColorMixin", "CubicSamplerMixin",
            "AmbientParticles", "AmbientParticlesMixin", "EmptySpace", "ParticleMixin"),
    FASTER_ENTITIES(off -> off.put(Config.FASTER_ENTITIES, false), "EntityDrawing", "ReusedPose", "PoseStackMixin", "PoseMixin", "DegreesMixin", "EntityBatches", "EntityBatchesMixin", "BatchedTypeMixin", "EntityLoopMixin",
            "QuadCompiler", "ModelVertices", "CubeCompiler", "DirectVertexWriter", "DirectBufferBuilderMixin", "VertexConsumerBulkMixin",
            "NeoForgeBulkMixin", "ModelPartCubeMixin", "BatchedType", "DrawnAtOnceMixin", "GlyphCompiler", "BakedGlyphMixin", "FontManagerMixin",
            "StringRenderOutputMixin", "ParticleCompiler", "SingleQuadParticleMixin", "QuadParticleStateMixin", "QuadIndices", "SortedBatchMixin", "SortedBatchesMixin"),
    FRAMES(off -> off.put(Config.FASTER_FRAMES, false), "FrameSpeed", "FrameStartMixin", "ShaderSamplers", "ShaderSamplersMixin",
            "DebugCaches", "DebugLinesCache", "FrameBufferWriter",
            "DebugNoiseCacheMixin", "DebugBiomeCacheMixin", "GlUtilCacheMixin", "FontReloadMixin",
            "FrameBufferBuilderMixin", "GuiGraphicsAccessor", "DebugLinesMixin"),
    DEBUG(off -> off.put(Config.SHOW_EXTENDED_DEBUG_BREAKDOWN, false), "DebugOverlay");

    private final Consumer<Map<Setting<?>, Object>> values;
    /** Simple names of its classes: whose fault a crash was. */
    private final List<String> classes;
    private Map<Setting<?>, Object> off;

    Module(Consumer<Map<Setting<?>, Object>> values, String... classes) {
        this.values = values;
        this.classes = List.of(classes);
    }

    @Override
    public String check() {
        return HealthChecks.run(this);
    }

    @Override
    public synchronized Map<Setting<?>, Object> off() {
        if (off == null) {
            off = new IdentityHashMap<>();
            values.accept(off);
        }
        return off;
    }

    /** Settings that have nothing to do without it, though they need no other value. */
    private List<Setting<?>> idle() {
        return switch (this) {
            case COMPRESSION -> List.of(Config.COMPRESSION_QUALITY, Config.HIGH_QUALITY_OPAQUE, Config.ARRANGE_ATLASES,
                    Config.COMPRESS_ANIMATED_ATLASES, Config.EVERYTHING_ON_GPU, Config.GPU_COMPRESSION, Config.ANIMATION_FRAMES_IN_VRAM,
                    Config.ANIMATIONS_IN_SHADER, Config.SPLIT_ANIMATIONS, Config.SMOOTH_ANIMATIONS, Config.ANIMATION_MEMORY_MB, Config.ASYNC_UPLOAD,
                    Config.STREAMING_POOL_MB);
            case ANIMATIONS -> List.of(Config.ANIMATIONS_IN_SHADER, Config.SPLIT_ANIMATIONS, Config.SMOOTH_ANIMATIONS, Config.ANIMATION_MEMORY_MB, Config.ANIMATION_FRAMES_IN_VRAM);
            case MIPMAPS -> List.of(Config.MIPMAP_SHARPNESS, Config.MIPMAP_COVERAGE);
            case SHADERS, STREAMING -> List.of(Config.STREAMING_POOL_MB);
            default -> List.of();
        };
    }

    /** Whether a setting is of no use while this is off. */
    boolean has(Setting<?> setting) {
        return off().containsKey(setting) || idle().contains(setting);
    }

    @Override
    public boolean owns(String simpleClassName) {
        return classes.contains(simpleClassName);
    }

    List<String> classes() {
        return classes;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
