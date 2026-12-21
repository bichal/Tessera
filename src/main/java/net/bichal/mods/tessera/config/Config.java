package net.bichal.mods.tessera.config;

//? if neoforge
import net.neoforged.neoforge.common.ModConfigSpec;


public final class Config {

    //? if neoforge
    public static final ModConfigSpec SPEC;

    public static final Setting<Integer> COMPRESSION_QUALITY;
    public static final Setting<Integer> DEDUP_SIMILARITY_THRESHOLD;
    public static final Setting<Integer> VRAM_BUDGET_TARGET_MB;
    public static final Setting<Boolean> VRAM_BUDGET_AUTO;
    public static final Setting<String> CACHE_DIRECTORY;
    public static final Setting<Boolean> DISABLE_NATIVE_COMPRESSION;
    public static final Setting<Boolean> COMPRESS_ANIMATED_ATLASES;
    public static final Setting<Boolean> GPU_COMPRESSION;
    public static final Setting<Boolean> COMPRESS_GUI_ATLAS;
    public static final Setting<Boolean> HIGH_QUALITY_OPAQUE;
    public static final Setting<Integer> ANIMATION_MEMORY_MB;
    public static final Setting<Boolean> ANIMATION_FRAMES_IN_VRAM;
    public static final Setting<Boolean> SHOW_EXTENDED_DEBUG_BREAKDOWN;

    //? if fabric {
    /*static {
        COMPRESSION_QUALITY = FabricConfig.integer("compression.compressionQuality", 4, 0, 8,
                "BC7 compression quality preset, 0 (fastest, lowest fidelity) to 8 (slowest, highest fidelity). 0-1 use bc7f alone; 2-7 add bc7enc and keep the better of the two per block; 8 also tries every partition and refines each block bit by bit. Higher presets only slow down the first launch: the result is kept in the disk cache.");
        DISABLE_NATIVE_COMPRESSION = FabricConfig.bool("compression.disableNativeCompression", false,
                "Disables all atlas compression (native and pure-Java): atlases stay vanilla RGBA8.");
        COMPRESS_ANIMATED_ATLASES = FabricConfig.bool("compression.compressAnimatedAtlases", true,
                "Also compress atlases that hold animated textures (the block atlas): frames are encoded once and written as compressed blocks. Off keeps those atlases RGBA8888. Ignored while Kerria is installed.");
        GPU_COMPRESSION = FabricConfig.bool("compression.gpuCompression", false,
                "EXPERIMENTAL. Encodes BC7 on the GPU (compute shaders, OpenGL 4.3; not on macOS) instead of the CPU. It may look worse or misbehave on some drivers; Tessera checks the GPU encoder at startup and stays on the CPU if it fails. Also keeps animation frames in VRAM (up to 64 MB per atlas) and copies them on the GPU instead of uploading them every tick.");
        COMPRESS_GUI_ATLAS = FabricConfig.bool("compression.compressGuiAtlas", false,
                "EXPERIMENTAL. Also compresses the GUI atlas (icons, hotbar, crosshair). Its transparent texels are written so they decode as exactly zero (the crosshair inverts by their colour); blocks that mix transparency with several colours lose some colour detail. BC formats only (not ASTC).");
        HIGH_QUALITY_OPAQUE = FabricConfig.bool("compression.highQualityOpaqueAtlases", false,
                "Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4 instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's.");
        ANIMATION_MEMORY_MB = FabricConfig.integer("animations.animationMemoryMb", 32, 8, 2048,
                "Memory in megabytes the blended steps of an atlas's animated textures may take. Vanilla's textures need about 2 and keep every step at any value. High-resolution packs blend in fewer steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much more RAM and a longer first launch.");
        ANIMATION_FRAMES_IN_VRAM = FabricConfig.bool("animations.animationFramesInVram", false,
                "EXPERIMENTAL. Keeps the animation frames drawn in VRAM and copies them on the GPU instead of uploading them every tick (OpenGL 4.3; not on macOS). Takes up to 64 MB of VRAM per atlas, or twice animationMemoryMb if that is more. Whether it is faster depends on the driver. Always on with gpuCompression.");
        DEDUP_SIMILARITY_THRESHOLD = FabricConfig.integer("deduplication.dedupSimilarityThreshold", 6, 0, 64,
                "Maximum Hamming distance, 0 to 64, between two 64-bit pHash fingerprints for sprites to count as duplicates.");
        VRAM_BUDGET_TARGET_MB = FabricConfig.integer("vramBudget.vramBudgetTargetMb", 2048, 256, 16384,
                "VRAM in megabytes Tessera may use for compressed atlases and the animation frame bank. The frame bank only grows within it; an atlas is still compressed above it (vanilla RGBA would take more), with a warning.");
        VRAM_BUDGET_AUTO = FabricConfig.bool("vramBudget.vramBudgetAuto", false,
                "Sets the budget from the GPU instead: three quarters of its dedicated VRAM (NVIDIA) or of the free VRAM at startup (AMD). Where the driver does not say, vramBudgetTargetMb is used.");
        CACHE_DIRECTORY = FabricConfig.string("cache.cacheDirectory", "tessera-cache",
                "Cache directory for compressed atlas data, relative to the game directory.");
        SHOW_EXTENDED_DEBUG_BREAKDOWN = FabricConfig.bool("debug.showExtendedDebugBreakdown", false,
                "Displays the expanded breakdown by atlas and by bucket on the F3 Debug Screen.");
    }
    *///?} else {
    private static <T> Setting<T> wrap(ModConfigSpec.ConfigValue<T> value) {
        return new Setting<>(value::get, value::getDefault, value::set, value::save);
    }

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.push("compression");

        COMPRESSION_QUALITY = wrap(builder
                .comment(
                        "BC7 compression quality preset, 0 (fastest, lowest fidelity) to 8 (slowest, highest fidelity).",
                        "0-1 use bc7f alone; 2-7 add bc7enc and keep the better of the two per block; 8 also tries",
                        "every partition and refines each block bit by bit. Higher presets only slow down the first",
                        "launch: the result is kept in the disk cache.",
                        "Maps to a fixed preset table in the native encoder; the pure-Java fallback ignores it."
                )
                .translation("tessera.configuration.compressionQuality")
                .defineInRange("compressionQuality", 4, 0, 8));

        DISABLE_NATIVE_COMPRESSION = wrap(builder
                .comment("Disables all atlas compression (native and pure-Java): atlases stay vanilla RGBA8.")
                .translation("tessera.configuration.disableNativeCompression")
                .define("disableNativeCompression", false));

        COMPRESS_ANIMATED_ATLASES = wrap(builder
                .comment(
                        "Also compress atlases that hold animated textures (the block atlas): each animation frame is",
                        "encoded once and written as compressed blocks. Off keeps those atlases RGBA8888.",
                        "Ignored while Kerria is installed (Kerria writes frames into those atlases as RGBA8888)."
                )
                .translation("tessera.configuration.compressAnimatedAtlases")
                .define("compressAnimatedAtlases", true));

        GPU_COMPRESSION = wrap(builder
                .comment(
                        "EXPERIMENTAL. Encodes BC7 on the GPU (compute shaders, OpenGL 4.3; not on macOS) instead of",
                        "the CPU. It may look worse or misbehave on some drivers; Tessera checks the GPU encoder at",
                        "startup and stays on the CPU if it fails. Also keeps animation frames in VRAM (up to 64 MB",
                        "per atlas) and copies them on the GPU instead of uploading them every tick."
                )
                .translation("tessera.configuration.gpuCompression")
                .define("gpuCompression", false));

        COMPRESS_GUI_ATLAS = wrap(builder
                .comment(
                        "EXPERIMENTAL. Also compresses the GUI atlas (icons, hotbar, crosshair). Its transparent",
                        "texels are written so they decode as exactly zero (the crosshair inverts by their colour);",
                        "blocks that mix transparency with several colours lose some colour detail. BC formats only",
                        "(not ASTC)."
                )
                .translation("tessera.configuration.compressGuiAtlas")
                .define("compressGuiAtlas", false));

        HIGH_QUALITY_OPAQUE = wrap(builder
                .comment(
                        "Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4",
                        "instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's."
                )
                .translation("tessera.configuration.highQualityOpaqueAtlases")
                .define("highQualityOpaqueAtlases", false));

        builder.pop();

        builder.push("animations");

        ANIMATION_MEMORY_MB = wrap(builder
                .comment(
                        "Memory in megabytes the blended steps of an atlas's animated textures may take. Vanilla's",
                        "textures need about 2 and keep every step at any value. High-resolution packs blend in fewer",
                        "steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much",
                        "more RAM and a longer first launch."
                )
                .translation("tessera.configuration.animationMemoryMb")
                .defineInRange("animationMemoryMb", 32, 8, 2048));

        ANIMATION_FRAMES_IN_VRAM = wrap(builder
                .comment(
                        "EXPERIMENTAL. Keeps the animation frames drawn in VRAM and copies them on the GPU instead of",
                        "uploading them every tick (OpenGL 4.3; not on macOS). Takes up to 64 MB of VRAM per atlas, or",
                        "twice animationMemoryMb if that is more. Whether it is faster depends on the driver. Always on",
                        "with gpuCompression."
                )
                .translation("tessera.configuration.animationFramesInVram")
                .define("animationFramesInVram", false));

        builder.pop();

        builder.push("deduplication");

        DEDUP_SIMILARITY_THRESHOLD = wrap(builder
                .comment(
                        "Maximum Hamming distance, 0 to 64, between two 64-bit pHash fingerprints for two sprites",
                        "to be treated as duplicates. Lower is stricter."
                )
                .translation("tessera.configuration.dedupSimilarityThreshold")
                .defineInRange("dedupSimilarityThreshold", 6, 0, 64));

        builder.pop();

        builder.push("vramBudget");

        VRAM_BUDGET_TARGET_MB = wrap(builder
                .comment(
                        "VRAM in megabytes Tessera may use for compressed atlases and the animation frame bank.",
                        "The frame bank only grows within it. An atlas is still compressed above it, with a",
                        "warning: BC1/BC7 are fixed-rate formats, and leaving it vanilla RGBA would take more."
                )
                .translation("tessera.configuration.vramBudgetTargetMb")
                .defineInRange("vramBudgetTargetMb", 2048, 256, 16384));

        VRAM_BUDGET_AUTO = wrap(builder
                .comment(
                        "Sets the budget from the GPU instead: three quarters of its dedicated VRAM (NVIDIA) or of",
                        "the free VRAM at startup (AMD). Where the driver does not say, vramBudgetTargetMb is used."
                )
                .translation("tessera.configuration.vramBudgetAuto")
                .define("vramBudgetAuto", false));

        builder.pop();

        builder.push("cache");

        CACHE_DIRECTORY = wrap(builder
                .comment("Cache directory for compressed atlas data, relative to the game directory.")
                .translation("tessera.configuration.cacheDirectory")
                .define("cacheDirectory", "tessera-cache"));

        builder.pop();

        builder.push("debug");

        SHOW_EXTENDED_DEBUG_BREAKDOWN = wrap(builder
                .comment("Displays the expanded breakdown by atlas and by bucket on the F3 Debug Screen.")
                .translation("tessera.configuration.showExtendedDebugBreakdown")
                .define("showExtendedDebugBreakdown", false));

        builder.pop();

        SPEC = builder.build();
    }
    //?}

    private Config() {
    }

    /**
     * The settings that only take effect when atlases are compressed again (a resource reload):
     * everything but the debug overlay and the near-duplicate report's threshold. A change of any of them reloads resources.
     */
    public record ReloadSensitiveSnapshot(String cacheDirectory, int compressionQuality, boolean disableNativeCompression,
                                          boolean compressAnimatedAtlases, boolean gpuCompression,
                                          boolean compressGuiAtlas, boolean highQualityOpaque,
                                          int animationMemoryMb, boolean animationFramesInVram, int vramBudgetTargetMb,
                                          boolean vramBudgetAuto) {
        public static ReloadSensitiveSnapshot capture() {
            return new ReloadSensitiveSnapshot(get(CACHE_DIRECTORY), get(COMPRESSION_QUALITY),
                    get(DISABLE_NATIVE_COMPRESSION), get(COMPRESS_ANIMATED_ATLASES), get(GPU_COMPRESSION),
                    get(COMPRESS_GUI_ATLAS), get(HIGH_QUALITY_OPAQUE), get(ANIMATION_MEMORY_MB),
                    get(ANIMATION_FRAMES_IN_VRAM),
                    get(VRAM_BUDGET_TARGET_MB), get(VRAM_BUDGET_AUTO));
        }
    }

    /**
     * The value, or its default while the client config is not loaded yet: some
     * versions (1.21.7) stitch atlases before NeoForge loads client configs.
     */
    public static <T> T get(Setting<T> value) {
        //? if neoforge {
        return SPEC.isLoaded() ? value.get() : value.getDefault();
        //?} else
        /*return value.get();*/
    }
}
