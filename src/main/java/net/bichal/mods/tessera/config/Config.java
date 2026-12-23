package net.bichal.mods.tessera.config;

//? if neoforge
import net.neoforged.neoforge.common.ModConfigSpec;


public final class Config {

    //? if neoforge
    public static final ModConfigSpec SPEC;

    public static final Setting<Integer> COMPRESSION_QUALITY;
    public static final Setting<Integer> VRAM_BUDGET_TARGET_MB;
    public static final Setting<Boolean> VRAM_BUDGET_AUTO;
    public static final Setting<String> CACHE_DIRECTORY;
    public static final Setting<Boolean> DISABLE_NATIVE_COMPRESSION;
    public static final Setting<Boolean> COMPRESS_ANIMATED_ATLASES;
    public static final Setting<Boolean> GPU_COMPRESSION;
    public static final Setting<Boolean> EVERYTHING_ON_GPU;
    public static final Setting<Boolean> COMPRESS_GUI_ATLAS;
    public static final Setting<Boolean> HIGH_QUALITY_OPAQUE;
    public static final Setting<Boolean> ANIMATIONS_IN_SHADER;
    public static final Setting<Boolean> ARRANGE_ATLASES;
    public static final Setting<Boolean> COMPRESS_LOOSE_TEXTURES;
    public static final Setting<Boolean> TRIM_ATLASES;
    public static final Setting<Boolean> RELEASE_SPRITE_MIPMAPS;
    public static final Setting<Boolean> RELEASE_SPRITE_IMAGES;
    public static final Setting<Integer> ANIMATION_MEMORY_MB;
    public static final Setting<Boolean> ANIMATION_FRAMES_IN_VRAM;
    public static final Setting<MipFilter> MIPMAP_FILTER;
    public static final Setting<Integer> MIPMAP_SHARPNESS;
    public static final Setting<Boolean> MIPMAP_COVERAGE;
    public static final Setting<Integer> MAX_TEXTURE_RESOLUTION;
    public static final Setting<TextureFilter> TEXTURE_FILTERING;
    public static final Setting<Integer> ANISOTROPIC_FILTERING;
    public static final Setting<Integer> MIPMAP_BIAS;
    public static final Setting<Boolean> SMOOTH_ANIMATIONS;
    public static final Setting<Boolean> EVEN_TEXTURE_SIZES;
    public static final Setting<Boolean> FIT_TO_BUDGET;
    public static final Setting<Boolean> ASYNC_UPLOAD;
    public static final Setting<Boolean> FASTER_WORLD;
    public static final Setting<Integer> SURFACE_RELIEF;
    public static final Setting<Boolean> RELIEF_OUTLINES;
    public static final Setting<Boolean> VARIED_TEXTURES;
    public static final Setting<Boolean> GROUND_TRANSITIONS;
    public static final Setting<TextureView> TEXTURE_VIEW;
    public static final Setting<Boolean> MIP_STREAMING;
    public static final Setting<Boolean> ENTITY_MIPMAPS;
    public static final Setting<Integer> STREAMING_POOL_MB;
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
                "EXPERIMENTAL. Encodes BC7 on the GPU (compute shaders, OpenGL 4.3; not on macOS) instead of the CPU. It may look worse or misbehave on some drivers; Tessera checks the GPU encoder at startup and stays on the CPU if it fails. Also keeps animation frames in VRAM, as animationFramesInVram does, and copies them on the GPU instead of uploading them every tick.");
        EVERYTHING_ON_GPU = FabricConfig.bool("compression.everythingOnGpu", false,
                "VERY EXPERIMENTAL. The GPU does all of Tessera's work: it encodes every texture where the game has put it, checks the result, and encodes and blends the frames of animated ones. The CPU encodes nothing. The disk cache keeps the atlases for the next start. It needs no compute shaders, so any GPU the game runs on should do. While textures load, a weak GPU may drop frames. If anything goes wrong, the CPU takes over until the game is restarted.");
        COMPRESS_GUI_ATLAS = FabricConfig.bool("compression.compressGuiAtlas", false,
                "EXPERIMENTAL. Also compresses the GUI atlas (icons, hotbar, crosshair). Its transparent texels are written so they decode as exactly zero (the crosshair inverts by their colour); blocks that mix transparency with several colours lose some colour detail. BC formats only (not ASTC).");
        HIGH_QUALITY_OPAQUE = FabricConfig.bool("compression.highQualityOpaqueAtlases", false,
                "Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4 instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's.");
        ARRANGE_ATLASES = FabricConfig.bool("compression.arrangeAtlases", true,
                "Places textures of the same size in their atlas so that those of similar colours are next to each other. From afar, up to sixteen of them share a compressed block, which cannot hold sixteen unrelated colours: bricks looked blue and planks green. It costs nothing. Off leaves the game's order, by name.");
        COMPRESS_LOOSE_TEXTURES = FabricConfig.bool("compression.compressLooseTextures", false,
                "EXPERIMENTAL. Also compresses textures that are not in an atlas: those of entities and the title screen's panorama, from 128x128 up, a few seconds after they load. Takes a quarter of their VRAM: 18 MB less in vanilla, hundreds with a high-resolution pack. Textures a mod writes to are left alone, and so is any that would not look the same.");
        TRIM_ATLASES = FabricConfig.bool("memory.trimAtlases", false,
                "EXPERIMENTAL. Cuts the empty part off atlases. The game only doubles their size, so up to half of one can be empty: with a 128x pack this saves half of the block atlas's VRAM. The atlas's size is then no power of two, which a mod or shader pack may not expect.");
        RELEASE_SPRITE_MIPMAPS = FabricConfig.bool("memory.releaseSpriteMipmaps", true,
                "Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas: 2.5 MB in vanilla, 23 MB with a 128x pack of the blocks. Animated sprites keep theirs, unless the shaders play them.");
        RELEASE_SPRITE_IMAGES = FabricConfig.bool("memory.releaseSpriteImages", false,
                "Frees the sprites' full-size images too, but for those of items: 9 MB more in vanilla, 70 MB with a 128x pack. Some mods read them after loading, to find a block's colour or its transparent parts, and crash or misbehave without them. Try it with yours.");
        ANIMATIONS_IN_SHADER = FabricConfig.bool("animations.animationsInShader", false,
                "VERY EXPERIMENTAL. The shaders that draw the blocks play their animations, as game engines play flipbooks: every frame waits in VRAM, compressed, and each tick only says which one to show. Nothing is uploaded or copied, and no blended frame is kept in memory. Needs the native library and OpenGL 4.2 or its extension (not on macOS, nor with Vulkan). Off while a shader pack is in use, and with Kerria installed. A mod that draws blocks with shaders of its own shows them without movement. Restart the game after changing it.");
        ANIMATION_MEMORY_MB = FabricConfig.integer("animations.animationMemoryMb", 32, 8, 2048,
                "Memory in megabytes the blended steps of an atlas's animated textures may take. Vanilla's textures need about 2 and keep every step at any value. High-resolution packs blend in fewer steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much more RAM and a longer first launch.");
        ANIMATION_FRAMES_IN_VRAM = FabricConfig.bool("animations.animationFramesInVram", false,
                "EXPERIMENTAL. Keeps the animation frames drawn in VRAM and copies them on the GPU instead of uploading them every tick (OpenGL 4.3; not on macOS). Takes up to 64 MB of VRAM per atlas, or twice animationMemoryMb if that is more. Whether it is faster depends on the driver. Always on with gpuCompression.");
        MIPMAP_FILTER = FabricConfig.choice("mipmaps.mipmapFilter", MipFilter.GAME,
                "How the smaller versions of a texture that are drawn from afar are made. game: as this version of Minecraft does. box, mitchell, kaiser, lanczos: as game engines do when they import a texture, in linear light and with invisible texels left out, from the softest filter to the sharpest. It costs nothing while playing. From 1.21.11 on, a texture whose resource pack names a mipmap strategy (leaves, for one) keeps the game's.");
        MIPMAP_SHARPNESS = FabricConfig.integer("mipmaps.mipmapSharpness", 0, 0, 10,
                "Sharpens those smaller versions, 0 (not at all) to 10. Too much makes distant textures flicker. Nothing with mipmapFilter = game.");
        MIPMAP_COVERAGE = FabricConfig.bool("mipmaps.preserveCutoutCoverage", true,
                "Keeps as much of leaves, grass and other cutout textures drawn from afar as from close by, so that they neither thin out nor fill up. Nothing with mipmapFilter = game.");
        MAX_TEXTURE_RESOLUTION = FabricConfig.integer("mipmaps.maxTextureResolution", 0, 0, 4096,
                "Block and item textures larger than this are halved until they are not, as they load: 0 leaves them as they are. A 512x pack at 128 takes a sixteenth of its memory, on the GPU and off it, and loads that much faster. Rounded down to a power of two, 16 at least.");
        TEXTURE_FILTERING = FabricConfig.choice("filtering.textureFiltering", TextureFilter.GAME,
                "EXPERIMENTAL. How blocks read their textures. game: as Minecraft does. smooth: as sharp, without jagged or crawling edges between texels, for next to nothing. rgss: four samples per pixel, for less shimmer at an angle. bilinear: blurred texels, as most 3D games have them. bicubic: the same, sharper and slower. Nothing bleeds in from neighbouring textures. Needs OpenGL 4.2 or its extension (not on macOS, nor with Vulkan). Off while a shader pack is in use. Best with a mipmapFilter other than game.");
        ANISOTROPIC_FILTERING = FabricConfig.integer("filtering.anisotropicFiltering", 0, 0, 16,
                "EXPERIMENTAL. Samples along the direction a texture is seen at a slant in, 2 to 16 at most, or 0 for none: floors and walls that lead away stay sharp instead of blurring. Only pixels seen at a slant cost more. Needs the same as textureFiltering.");
        MIPMAP_BIAS = FabricConfig.integer("filtering.mipmapBias", 0, -20, 20,
                "EXPERIMENTAL. Tenths of a mip level to add when the shaders choose one: -10 takes textures twice as large from afar, which is sharper and shimmers more; 10 the opposite. Needs the same as textureFiltering.");
        SMOOTH_ANIMATIONS = FabricConfig.bool("animations.smoothAnimations", false,
                "EXPERIMENTAL. With animationsInShader, blends every animation's frames into each other, not only of those whose texture asks for it (as water does not and magma does). It costs one more sample per animated pixel, and no memory.");
        VRAM_BUDGET_TARGET_MB = FabricConfig.integer("vramBudget.vramBudgetTargetMb", 2048, 64, 16384,
                "VRAM in megabytes Tessera may use for compressed atlases and the animation frame bank. The frame bank only grows within it; an atlas is still compressed above it (vanilla RGBA would take more), with a warning.");
        VRAM_BUDGET_AUTO = FabricConfig.bool("vramBudget.vramBudgetAuto", false,
                "Sets the budget from the GPU instead: three quarters of its dedicated VRAM (NVIDIA) or of the free VRAM at startup (AMD). Where the driver does not say, vramBudgetTargetMb is used.");
        CACHE_DIRECTORY = FabricConfig.string("cache.cacheDirectory", "tessera-cache",
                "Cache directory for compressed atlas data, relative to the game directory.");
        EVEN_TEXTURE_SIZES = FabricConfig.bool("mipmaps.evenTextureSizes", true,
                "The game gives an atlas no more mipmaps than its worst texture allows: a single one of 17x17, from any mod, leaves every block without any, and everything far away flickers. This enlarges such textures by a whole factor, which looks the same, and the atlas keeps its mipmaps.");
        FIT_TO_BUDGET = FabricConfig.bool("vramBudget.fitToBudget", false,
                "Makes the largest textures of blocks and items smaller until their atlas fits the VRAM budget, with the filter of the mipmaps, as game engines do with their streaming pool. An atlas too large for the GPU, which would crash the game, is always made to fit.");
        ASYNC_UPLOAD = FabricConfig.bool("memory.asyncUpload", true,
                "Brings compressed atlases to the GPU through a buffer that a background thread writes (OpenGL 4.4), or a piece per frame, instead of copying all of one at once while the game waits. Takes the size of the atlas in memory once more for some frames.");
        SURFACE_RELIEF = FabricConfig.integer("surfaces.surfaceRelief", 0, 0, 4,
                "EXPERIMENTAL. Gives the textures of blocks depth: their dark texels lie lower than the light ones, by up to this many 32nds of a block, as the parallax occlusion mapping of game engines, but texel by texel, and up to the outline of the block. 0 leaves them flat. CAN BE VERY INACCURATE: the depth is guessed from how light each texel is, so a dark spot becomes a hole and a pale one a bump, whether they are or not. A resource pack may say how each texture is to be taken. Costs the graphics card some up close. Needs the same as textureFiltering.");
        RELIEF_OUTLINES = FabricConfig.bool("surfaces.reliefOutlines", true,
                "EXPERIMENTAL. surfaceRelief also shapes the outline of a block, where its edges and corners are seen against the sky or whatever is behind them. Without it they are straight and flat, and the graphics card has less to do.");
        VARIED_TEXTURES = FabricConfig.bool("surfaces.variedTextures", false,
                "EXPERIMENTAL. Makes gravel, cobblestone, stone, dirt, sand and others that repeat look a little different on every block, as game engines break up the pattern. Nothing is turned: patches of the texture show it shifted, cut out where the joint is seen the least, and those the game itself turns, with a cut at every edge, fit together too. IF A RESOURCE PACK SHOWS CUTS OR ODD JOINTS WITH IT, TURN IT OFF. Needs the same as textureFiltering.");
        GROUND_TRANSITIONS = FabricConfig.bool("surfaces.groundTransitions", false,
                "EXPERIMENTAL. Grass, dirt, sand, stone and other ground run into each other over the edge of the block, the higher texels first, as the layers of an engine's terrain, instead of stopping at a straight line. Within 54 blocks. Needs the same as textureFiltering.");
        FASTER_WORLD = FabricConfig.bool("world.fasterWorld", true,
                "Draws the world with less work for the processor, which is what limits the frame rate wherever the graphics card is not: its sections share what the game sets up again for each one, and those with nothing in them are skipped. The world looks the same. A mod that draws the world itself, such as Sodium, leaves it nothing to do.");
        TEXTURE_VIEW = FabricConfig.choice("debug.textureView", TextureView.OFF,
                "EXPERIMENTAL. Shows what the shaders do with the block atlas, as the view modes of game engines: mipmaps colours each pixel by the mip level it is read from (as it is, green, yellow, orange, red), samples by how many samples anisotropicFiltering takes (red for 16), streaming by whether mipStreaming has the detail that is asked for (green, or red until it arrives). Needs the same as textureFiltering.");
        MIP_STREAMING = FabricConfig.bool("memory.mipStreaming", false,
                "EXPERIMENTAL. Keeps the full detail of block textures in VRAM only while they are near, as the texture streaming of game engines: the block atlas starts at a lower mip level, and a pool of a fixed size has the rest of what can be seen up close, read from a file as it is needed. For packs of 256x and up; smaller ones are left alone. Animated textures keep the lower level. Needs mipmaps, OpenGL 4.2, and what textureFiltering needs. Not with everythingOnGpu.");
        ENTITY_MIPMAPS = FabricConfig.bool("mipmaps.entityMipmaps", false,
                "EXPERIMENTAL. Gives the textures of mobs, armor and other entities mipmaps, which the game does not, and filters them as textureFiltering and anisotropicFiltering say: they no longer flicker from afar. Needs what textureFiltering needs.");
        STREAMING_POOL_MB = FabricConfig.integer("memory.streamingPoolMb", 64, 8, 4096,
                "VRAM in megabytes for the detail of what is near, with mipStreaming.");
        SHOW_EXTENDED_DEBUG_BREAKDOWN = FabricConfig.bool("debug.showExtendedDebugBreakdown", false,
                "Displays the expanded breakdown by atlas and by bucket on the F3 Debug Screen.");
        FabricConfig.complete();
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
                        "startup and stays on the CPU if it fails. Also keeps animation frames in VRAM, as",
                        "animationFramesInVram does, and copies them on the GPU instead of uploading them every tick."
                )
                .translation("tessera.configuration.gpuCompression")
                .define("gpuCompression", false));

        EVERYTHING_ON_GPU = wrap(builder
                .comment(
                        "VERY EXPERIMENTAL. The GPU does all of Tessera's work: it encodes every texture where the game has put",
                        "it, checks the result, and encodes and blends the frames of animated ones. The CPU encodes nothing. The",
                        "disk cache keeps the atlases for the next start. It needs no compute shaders, so any GPU the game runs",
                        "on should do. While textures load, a weak GPU may drop frames. If anything goes wrong, the CPU takes",
                        "over until the game is restarted."
                )
                .translation("tessera.configuration.everythingOnGpu")
                .define("everythingOnGpu", false));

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

        ARRANGE_ATLASES = wrap(builder
                .comment(
                        "Places textures of the same size in their atlas so that those of similar colours are next to each",
                        "other. From afar, up to sixteen of them share a compressed block, which cannot hold sixteen",
                        "unrelated colours: bricks looked blue and planks green. It costs nothing. Off leaves the game's",
                        "order, by name."
                )
                .translation("tessera.configuration.arrangeAtlases")
                .define("arrangeAtlases", true));

        COMPRESS_LOOSE_TEXTURES = wrap(builder
                .comment(
                        "EXPERIMENTAL. Also compresses textures that are not in an atlas: those of entities and the",
                        "title screen's panorama, from 128x128 up, a few seconds after they load. Takes a quarter of",
                        "their VRAM: 18 MB less in vanilla, hundreds with a high-resolution pack. Textures a mod",
                        "writes to are left alone, and so is any that would not look the same."
                )
                .translation("tessera.configuration.compressLooseTextures")
                .define("compressLooseTextures", false));

        builder.pop();

        builder.push("memory");

        RELEASE_SPRITE_MIPMAPS = wrap(builder
                .comment(
                        "Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas:",
                        "2.5 MB in vanilla, 23 MB with a 128x pack of the blocks. Animated sprites keep theirs, unless the shaders play them."
                )
                .translation("tessera.configuration.releaseSpriteMipmaps")
                .define("releaseSpriteMipmaps", true));

        RELEASE_SPRITE_IMAGES = wrap(builder
                .comment(
                        "Frees the sprites' full-size images too, but for those of items: 9 MB more in vanilla, 70 MB",
                        "with a 128x pack. Some mods read them after loading, to find a block's colour or its transparent",
                        "parts, and crash or misbehave without them. Try it with yours."
                )
                .translation("tessera.configuration.releaseSpriteImages")
                .define("releaseSpriteImages", false));

        TRIM_ATLASES = wrap(builder
                .comment(
                        "EXPERIMENTAL. Cuts the empty part off atlases. The game only doubles their size, so up to half",
                        "of one can be empty: with a 128x pack this saves half of the block atlas's VRAM. The atlas's",
                        "size is then no power of two, which a mod or shader pack may not expect."
                )
                .translation("tessera.configuration.trimAtlases")
                .define("trimAtlases", false));

        ASYNC_UPLOAD = wrap(builder
                .comment(
                        "Brings compressed atlases to the GPU through a buffer that a background thread writes (OpenGL 4.4),",
                        "or a piece per frame, instead of copying all of one at once while the game waits. Takes the size of",
                        "the atlas in memory once more for some frames."
                )
                .translation("tessera.configuration.asyncUpload")
                .define("asyncUpload", true));

        MIP_STREAMING = wrap(builder
                .comment(
                        "EXPERIMENTAL. Keeps the full detail of block textures in VRAM only while they are near, as the",
                        "texture streaming of game engines: the block atlas starts at a lower mip level, and a pool of a",
                        "fixed size has the rest of what can be seen up close, read from a file as it is needed. For packs of",
                        "256x and up; smaller ones are left alone. Animated textures keep the lower level. Needs mipmaps,",
                        "OpenGL 4.2, and what textureFiltering needs. Not with everythingOnGpu."
                )
                .translation("tessera.configuration.mipStreaming")
                .define("mipStreaming", false));

        STREAMING_POOL_MB = wrap(builder
                .comment(
                        "VRAM in megabytes for the detail of what is near, with mipStreaming."
                )
                .translation("tessera.configuration.streamingPoolMb")
                .defineInRange("streamingPoolMb", 64, 8, 4096));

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

        ANIMATIONS_IN_SHADER = wrap(builder
                .comment(
                        "VERY EXPERIMENTAL. The shaders that draw the blocks play their animations, as game engines play",
                        "flipbooks: every frame waits in VRAM, compressed, and each tick only says which one to show. Nothing",
                        "is uploaded or copied, and no blended frame is kept in memory. Needs the native library and OpenGL",
                        "4.2 or its extension (not on macOS, nor with Vulkan). Off while a shader pack is in use,",
                        "and with Kerria installed. A mod that draws blocks with shaders of its own shows them without",
                        "movement. Restart the game after changing it."
                )
                .translation("tessera.configuration.animationsInShader")
                .define("animationsInShader", false));

        ANIMATION_FRAMES_IN_VRAM = wrap(builder
                .comment(
                        "EXPERIMENTAL. Keeps the animation frames drawn in VRAM and copies them on the GPU instead of",
                        "uploading them every tick (OpenGL 4.3; not on macOS). Takes up to 64 MB of VRAM per atlas, or",
                        "twice animationMemoryMb if that is more. Whether it is faster depends on the driver. Always on",
                        "with gpuCompression."
                )
                .translation("tessera.configuration.animationFramesInVram")
                .define("animationFramesInVram", false));

        SMOOTH_ANIMATIONS = wrap(builder
                .comment(
                        "EXPERIMENTAL. With animationsInShader, blends every animation's frames into each other, not only of",
                        "those whose texture asks for it (as water does not and magma does). It costs one more sample per",
                        "animated pixel, and no memory."
                )
                .translation("tessera.configuration.smoothAnimations")
                .define("smoothAnimations", false));

        builder.pop();

        builder.push("mipmaps");

        MIPMAP_FILTER = wrap(builder
                .comment(
                        "How the smaller versions of a texture that are drawn from afar are made. game: as this version of",
                        "Minecraft does. box, mitchell, kaiser, lanczos: as game engines do when they import a texture, in",
                        "linear light and with invisible texels left out, from the softest filter to the sharpest. It costs",
                        "nothing while playing. From 1.21.11 on, a texture whose resource pack names a mipmap strategy",
                        "(leaves, for one) keeps the game's."
                )
                .translation("tessera.configuration.mipmapFilter")
                .defineEnum("mipmapFilter", MipFilter.GAME));

        MIPMAP_SHARPNESS = wrap(builder
                .comment(
                        "Sharpens those smaller versions, 0 (not at all) to 10. Too much makes distant textures flicker.",
                        "Nothing with mipmapFilter = game."
                )
                .translation("tessera.configuration.mipmapSharpness")
                .defineInRange("mipmapSharpness", 0, 0, 10));

        MIPMAP_COVERAGE = wrap(builder
                .comment(
                        "Keeps as much of leaves, grass and other cutout textures drawn from afar as from close by, so that",
                        "they neither thin out nor fill up. Nothing with mipmapFilter = game."
                )
                .translation("tessera.configuration.preserveCutoutCoverage")
                .define("preserveCutoutCoverage", true));

        MAX_TEXTURE_RESOLUTION = wrap(builder
                .comment(
                        "Block and item textures larger than this are halved until they are not, as they load: 0 leaves them",
                        "as they are. A 512x pack at 128 takes a sixteenth of its memory, on the GPU and off it, and loads",
                        "that much faster. Rounded down to a power of two, 16 at least."
                )
                .translation("tessera.configuration.maxTextureResolution")
                .defineInRange("maxTextureResolution", 0, 0, 4096));

        EVEN_TEXTURE_SIZES = wrap(builder
                .comment(
                        "The game gives an atlas no more mipmaps than its worst texture allows: a single one of 17x17, from",
                        "any mod, leaves every block without any, and everything far away flickers. This enlarges such",
                        "textures by a whole factor, which looks the same, and the atlas keeps its mipmaps."
                )
                .translation("tessera.configuration.evenTextureSizes")
                .define("evenTextureSizes", true));

        ENTITY_MIPMAPS = wrap(builder
                .comment(
                        "EXPERIMENTAL. Gives the textures of mobs, armor and other entities mipmaps, which the game does not,",
                        "and filters them as textureFiltering and anisotropicFiltering say: they no longer flicker from afar.",
                        "Needs what textureFiltering needs."
                )
                .translation("tessera.configuration.entityMipmaps")
                .define("entityMipmaps", false));

        builder.pop();

        builder.push("filtering");

        TEXTURE_FILTERING = wrap(builder
                .comment(
                        "EXPERIMENTAL. How blocks read their textures. game: as Minecraft does. smooth: as sharp, without",
                        "jagged or crawling edges between texels, for next to nothing. rgss: four samples per pixel, for less",
                        "shimmer at an angle. bilinear: blurred texels, as most 3D games have them. bicubic: the same,",
                        "sharper and slower. Nothing bleeds in from neighbouring textures. Needs OpenGL 4.2 or its extension",
                        "(not on macOS, nor with Vulkan). Off while a shader pack is in use. Best with a",
                        "mipmapFilter other than game."
                )
                .translation("tessera.configuration.textureFiltering")
                .defineEnum("textureFiltering", TextureFilter.GAME));

        ANISOTROPIC_FILTERING = wrap(builder
                .comment(
                        "EXPERIMENTAL. Samples along the direction a texture is seen at a slant in, 2 to 16 at most, or 0 for",
                        "none: floors and walls that lead away stay sharp instead of blurring. Only pixels seen at a slant",
                        "cost more. Needs the same as textureFiltering."
                )
                .translation("tessera.configuration.anisotropicFiltering")
                .defineInRange("anisotropicFiltering", 0, 0, 16));

        MIPMAP_BIAS = wrap(builder
                .comment(
                        "EXPERIMENTAL. Tenths of a mip level to add when the shaders choose one: -10 takes textures twice as",
                        "large from afar, which is sharper and shimmers more; 10 the opposite. Needs the same as",
                        "textureFiltering."
                )
                .translation("tessera.configuration.mipmapBias")
                .defineInRange("mipmapBias", 0, -20, 20));

        builder.pop();

        builder.push("surfaces");

        SURFACE_RELIEF = wrap(builder
                .comment(
                        "EXPERIMENTAL. Gives the textures of blocks depth: their dark texels lie lower than the light ones,",
                        "by up to this many 32nds of a block, as the parallax occlusion mapping of game engines, but texel by",
                        "texel, and up to the outline of the block. 0 leaves them flat. CAN BE VERY INACCURATE: the depth is",
                        "guessed from how light each texel is, so a dark spot becomes a hole and a pale one a bump, whether",
                        "they are or not. A resource pack may say how each texture is to be taken. Costs the graphics card",
                        "some up close. Needs the same as textureFiltering.")
                .translation("tessera.configuration.surfaceRelief")
                .defineInRange("surfaceRelief", 0, 0, 4));

        RELIEF_OUTLINES = wrap(builder
                .comment(
                        "EXPERIMENTAL. surfaceRelief also shapes the outline of a block, where its edges and corners are seen",
                        "against the sky or whatever is behind them. Without it they are straight and flat, and the graphics",
                        "card has less to do.")
                .translation("tessera.configuration.reliefOutlines")
                .define("reliefOutlines", true));

        VARIED_TEXTURES = wrap(builder
                .comment(
                        "EXPERIMENTAL. Makes gravel, cobblestone, stone, dirt, sand and others that repeat look a little",
                        "different on every block, as game engines break up the pattern. Nothing is turned: patches of the",
                        "texture show it shifted, cut out where the joint is seen the least, and those the game itself turns,",
                        "with a cut at every edge, fit together too. IF A RESOURCE PACK SHOWS CUTS OR ODD JOINTS WITH IT,",
                        "TURN IT OFF. Needs the same as textureFiltering.")
                .translation("tessera.configuration.variedTextures")
                .define("variedTextures", false));

        GROUND_TRANSITIONS = wrap(builder
                .comment(
                        "EXPERIMENTAL. Grass, dirt, sand, stone and other ground run into each other over the edge of the",
                        "block, the higher texels first, as the layers of an engine's terrain, instead of stopping at a",
                        "straight line. Within 54 blocks. Needs the same as textureFiltering."
                )
                .translation("tessera.configuration.groundTransitions")
                .define("groundTransitions", false));

        builder.pop();

        builder.push("world");

        FASTER_WORLD = wrap(builder
                .comment(
                        "Draws the world with less work for the processor, which is what limits the frame rate wherever the",
                        "graphics card is not: its sections share what the game sets up again for each one, and those with",
                        "nothing in them are skipped. The world looks the same. A mod that draws the world itself, such as",
                        "Sodium, leaves it nothing to do."
                )
                .translation("tessera.configuration.fasterWorld")
                .define("fasterWorld", true));

        builder.pop();

        builder.push("vramBudget");

        VRAM_BUDGET_TARGET_MB = wrap(builder
                .comment(
                        "VRAM in megabytes Tessera may use for compressed atlases and the animation frame bank.",
                        "The frame bank only grows within it. An atlas is still compressed above it, with a",
                        "warning: BC1/BC7 are fixed-rate formats, and leaving it vanilla RGBA would take more."
                )
                .translation("tessera.configuration.vramBudgetTargetMb")
                .defineInRange("vramBudgetTargetMb", 2048, 64, 16384));

        VRAM_BUDGET_AUTO = wrap(builder
                .comment(
                        "Sets the budget from the GPU instead: three quarters of its dedicated VRAM (NVIDIA) or of",
                        "the free VRAM at startup (AMD). Where the driver does not say, vramBudgetTargetMb is used."
                )
                .translation("tessera.configuration.vramBudgetAuto")
                .define("vramBudgetAuto", false));


        FIT_TO_BUDGET = wrap(builder
                .comment(
                        "Makes the largest textures of blocks and items smaller until their atlas fits the VRAM budget, with",
                        "the filter of the mipmaps, as game engines do with their streaming pool. An atlas too large for the",
                        "GPU, which would crash the game, is always made to fit."
                )
                .translation("tessera.configuration.fitToBudget")
                .define("fitToBudget", false));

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

        TEXTURE_VIEW = wrap(builder
                .comment(
                        "EXPERIMENTAL. Shows what the shaders do with the block atlas, as the view modes of game engines:",
                        "mipmaps colours each pixel by the mip level it is read from (as it is, green, yellow, orange, red),",
                        "samples by how many samples anisotropicFiltering takes (red for 16), streaming by whether",
                        "mipStreaming has the detail that is asked for (green, or red until it arrives). Needs the same as",
                        "textureFiltering."
                )
                .translation("tessera.configuration.textureView")
                .defineEnum("textureView", TextureView.OFF));

        builder.pop();

        SPEC = builder.build();
    }
    //?}

    private Config() {
    }

    /**
     * The settings that only take effect when atlases are compressed again (a resource reload):
     * everything but the debug overlay. A change of any of them reloads resources.
     */
    public record ReloadSensitiveSnapshot(String cacheDirectory, int compressionQuality, boolean disableNativeCompression,
                                          boolean compressAnimatedAtlases, boolean gpuCompression, boolean everythingOnGpu,
                                          boolean compressGuiAtlas, boolean highQualityOpaque,
                                          boolean compressLooseTextures, boolean trimAtlases,
                                          boolean releaseSpriteMipmaps, boolean releaseSpriteImages,
                                          int animationMemoryMb, boolean animationFramesInVram, int vramBudgetTargetMb,
                                          boolean vramBudgetAuto, MipFilter mipmapFilter, int mipmapSharpness,
                                          boolean mipmapCoverage, int maxTextureResolution, TextureFilter textureFiltering,
                                          int anisotropicFiltering, int mipmapBias, boolean smoothAnimations,
                                          boolean arrangeAtlases, boolean evenTextureSizes, boolean fitToBudget,
                                          TextureView textureView, boolean mipStreaming, int streamingPoolMb, boolean entityMipmaps,
                                          int surfaceRelief, boolean reliefOutlines, boolean variedTextures, boolean groundTransitions) {
        public static ReloadSensitiveSnapshot capture() {
            return new ReloadSensitiveSnapshot(get(CACHE_DIRECTORY), get(COMPRESSION_QUALITY),
                    get(DISABLE_NATIVE_COMPRESSION), get(COMPRESS_ANIMATED_ATLASES), get(GPU_COMPRESSION),
                    get(EVERYTHING_ON_GPU),
                    get(COMPRESS_GUI_ATLAS), get(HIGH_QUALITY_OPAQUE), get(COMPRESS_LOOSE_TEXTURES), get(TRIM_ATLASES),
                    get(RELEASE_SPRITE_MIPMAPS), get(RELEASE_SPRITE_IMAGES), get(ANIMATION_MEMORY_MB),
                    get(ANIMATION_FRAMES_IN_VRAM),
                    get(VRAM_BUDGET_TARGET_MB), get(VRAM_BUDGET_AUTO), get(MIPMAP_FILTER), get(MIPMAP_SHARPNESS),
                    get(MIPMAP_COVERAGE), get(MAX_TEXTURE_RESOLUTION), get(TEXTURE_FILTERING), get(ANISOTROPIC_FILTERING),
                    get(MIPMAP_BIAS), get(SMOOTH_ANIMATIONS), get(ARRANGE_ATLASES),
                    get(EVEN_TEXTURE_SIZES), get(FIT_TO_BUDGET), get(TEXTURE_VIEW), get(MIP_STREAMING), get(STREAMING_POOL_MB),
                    get(ENTITY_MIPMAPS), get(SURFACE_RELIEF), get(RELIEF_OUTLINES), get(VARIED_TEXTURES), get(GROUND_TRANSITIONS));
        }
    }

    /** Writes the values set since the last time to the file. */
    public static void save() {
        //? if fabric {
        /*FabricConfig.write();
        *///?} else
        SPEC.save();
    }

    /**
     * A switch that only counts when the game starts: {@link #get}, or what the file says while it is not loaded yet.
     */
    public static boolean atStartup(Setting<Boolean> value, String key) {
        //? if neoforge {
        if (!SPEC.isLoaded()) {
            var on = java.util.regex.Pattern.compile("\\s*" + key + "\\s*=\\s*true\\s*(#.*)?");
            try (var lines = java.nio.file.Files.lines(net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("tessera-client.toml"))) {
                return lines.anyMatch(line -> on.matcher(line).matches());
            } catch (java.io.IOException | java.io.UncheckedIOException e) {
                return value.getDefault(); // no file yet
            }
        }
        //?}
        return stored(value);
    }

    private static volatile ReloadSensitiveSnapshot usedEarly;

    /**
     * Textures or shaders are being loaded with the settings as they are now. Where the client config is not read yet,
     * that is with the defaults: {@link #usedEarly} says so once it is. Any thread.
     */
    public static void inUse() {
        //? if neoforge {
        if (usedEarly == null && !SPEC.isLoaded()) {
            usedEarly = ReloadSensitiveSnapshot.capture();
        }
        //?}
    }

    /** The settings textures were loaded with before the file was read, or null when none were. */
    public static ReloadSensitiveSnapshot usedEarly() {
        return usedEarly;
    }

    /**
     * The value, or its default while the client config is not loaded yet: some
     * versions (1.21.7) stitch atlases before NeoForge loads client configs.
     */
    public static <T> T get(Setting<T> value) {
        T off = net.bichal.mods.tessera.health.Health.override(value);
        return off != null ? off : stored(value);
    }

    /** What the file says, even if the part of Tessera it is for has been turned off. */
    public static <T> T stored(Setting<T> value) {
        //? if neoforge {
        return SPEC.isLoaded() ? value.get() : value.getDefault();
        //?} else
        /*return value.get();*/
    }
}
