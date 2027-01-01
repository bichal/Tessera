package net.bichal.mods.tessera.config;

import net.bichal.mods.celeris.settings.Setting;
import net.bichal.mods.celeris.settings.SettingsFile;
import net.bichal.mods.tessera.health.Health;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Tessera's settings: here once, for both loaders. The order and the comments are those of the file:
 * {@code config/tessera-client.toml} on NeoForge, {@code config/tessera.properties} on Fabric.
 * The names and tooltips of the settings screen are in the language files.
 */
public final class Config {

    public static final SettingsFile FILE = SettingsFile.of("tessera", SettingsFile.Side.CLIENT, "Tessera");

    // ---- compression ----
    public static final Setting<Integer> COMPRESSION_QUALITY = FILE.integer("compression.compressionQuality", 4, 0, 8, """
            BC7 compression quality preset, 0 (fastest, lowest fidelity) to 8 (slowest, highest fidelity).
            0-1 use bc7f alone; 2-7 add bc7enc and keep the better of the two per block; 8 also tries
            every partition and refines each block bit by bit. Higher presets only slow down the first
            launch: the result is kept in the disk cache.
            Maps to a fixed preset table in the native encoder; the pure-Java fallback ignores it.
            """);
    public static final Setting<Boolean> DISABLE_NATIVE_COMPRESSION = FILE.bool("compression.disableNativeCompression", false, """
            Disables all atlas compression (native and pure-Java): atlases stay vanilla RGBA8.
            """);
    public static final Setting<Boolean> COMPRESS_ANIMATED_ATLASES = FILE.bool("compression.compressAnimatedAtlases", true, """
            Also compress atlases that hold animated textures (the block atlas): each animation frame is
            encoded once and written as compressed blocks. Off keeps those atlases RGBA8888.
            Ignored while Kerria is installed (Kerria writes frames into those atlases as RGBA8888).
            """);
    public static final Setting<Boolean> GPU_COMPRESSION = FILE.bool("compression.gpuCompression", false, """
            EXPERIMENTAL. Encodes BC7 on the GPU (compute shaders, OpenGL 4.3; not on macOS) instead of
            the CPU. It may look worse or misbehave on some drivers; Tessera checks the GPU encoder at
            startup and stays on the CPU if it fails. Also keeps animation frames in VRAM, as
            animationFramesInVram does, and copies them on the GPU instead of uploading them every tick.
            """);
    public static final Setting<Boolean> EVERYTHING_ON_GPU = FILE.bool("compression.everythingOnGpu", false, """
            VERY EXPERIMENTAL. The GPU does all of Tessera's work: it encodes every texture where the game has put
            it, checks the result, and encodes and blends the frames of animated ones. The CPU encodes nothing. The
            disk cache keeps the atlases for the next start. It needs no compute shaders, so any GPU the game runs
            on should do. While textures load, a weak GPU may drop frames. If anything goes wrong, the CPU takes
            over until the game is restarted.
            """);
    public static final Setting<Boolean> COMPRESS_GUI_ATLAS = FILE.bool("compression.compressGuiAtlas", false, """
            EXPERIMENTAL. Also compresses the GUI atlas (icons, hotbar, crosshair). Its transparent
            texels are written so they decode as exactly zero (the crosshair inverts by their colour);
            blocks that mix transparency with several colours lose some colour detail. BC formats only
            (not ASTC).
            """);
    public static final Setting<Boolean> HIGH_QUALITY_OPAQUE = FILE.bool("compression.highQualityOpaqueAtlases", false, """
            Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4
            instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's.
            """);
    public static final Setting<Boolean> ARRANGE_ATLASES = FILE.bool("compression.arrangeAtlases", true, """
            Places textures of the same size in their atlas so that those of similar colours are next to each
            other. From afar, up to sixteen of them share a compressed block, which cannot hold sixteen
            unrelated colours: bricks looked blue and planks green. It costs nothing. Off leaves the game's
            order, by name.
            """);
    public static final Setting<Boolean> COMPRESS_LOOSE_TEXTURES = FILE.bool("compression.compressLooseTextures", false, """
            EXPERIMENTAL. Also compresses textures that are not in an atlas: those of entities and the
            title screen's panorama, from 128x128 up, a few seconds after they load. Takes a quarter of
            their VRAM: 18 MB less in vanilla, hundreds with a high-resolution pack. Textures a mod
            writes to are left alone, and so is any that would not look the same. Needs the native
            library, or everythingOnGpu.
            """);

    // ---- memory ----
    public static final Setting<Boolean> RELEASE_SPRITE_MIPMAPS = FILE.bool("memory.releaseSpriteMipmaps", true, """
            Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas:
            2.5 MB in vanilla, 23 MB with a 128x pack of the blocks. Animated sprites keep theirs, unless the shaders play them.
            """);
    public static final Setting<Boolean> RELEASE_SPRITE_IMAGES = FILE.bool("memory.releaseSpriteImages", false, """
            Frees the sprites' full-size images too, but for those of items: 9 MB more in vanilla, 70 MB
            with a 128x pack. Some mods read them after loading, to find a block's colour or its transparent
            parts, and crash or misbehave without them. Try it with yours. It frees no more with ModernFix, which makes
            item models from them during play.
            """);
    //? if =1.21.1 {
    public static final Setting<Boolean> DEDUPLICATE_SPRITES = FILE.bool("memory.deduplicateSprites", true, """
            Share atlas space between identical static sprites. Disable if a mod changes textures after stitching.
            """);
    public static final Setting<Boolean> PAGED_ATLAS = FILE.bool("memory.pagedAtlas", false, """
            VERY EXPERIMENTAL. For packs whose block textures do not fit in the largest texture the GPU takes:
            instead of shrinking them, keeps the ones that do not move compressed in the layers of an array,
            and the shaders read them from there. Used only when the textures fill more than half of the
            largest atlas. Needs OpenGL 4.2 or its extensions, and BC7 (not on macOS). Does not go with texture
            filtering, shader or split animations, mip streaming, entity mipmaps or surface effects, and a mod
            that reads the block atlas itself will not find the textures. Restart the game after changing it.
            """).withoutReload();
    //?}
    public static final Setting<Boolean> TRIM_ATLASES = FILE.bool("memory.trimAtlases", false, """
            EXPERIMENTAL. Cuts the empty part off atlases. The game only doubles their size, so up to half
            of one can be empty: with a 128x pack this saves half of the block atlas's VRAM. The atlas's
            size is then no power of two, which a mod or shader pack may not expect.
            """);
    public static final Setting<Boolean> ASYNC_UPLOAD = FILE.bool("memory.asyncUpload", true, """
            Brings compressed atlases to the GPU through a buffer that a background thread writes (OpenGL 4.4),
            or a piece per frame, instead of copying all of one at once while the game waits. Takes the size of
            the atlas in memory once more for some frames.
            """).withoutReload();
    public static final Setting<Boolean> MIP_STREAMING = FILE.bool("memory.mipStreaming", false, """
            EXPERIMENTAL. Keeps the full detail of block textures in VRAM only while they are near, as the
            texture streaming of game engines: the block atlas starts at a lower mip level, and a pool of a
            fixed size has the rest of what can be seen up close, read from a file as it is needed. For packs of
            256x and up; smaller ones are left alone. Animated textures keep the lower level. Needs mipmaps,
            OpenGL 4.2 (not Vulkan), and what textureFiltering needs. With everythingOnGpu, the CPU encodes the
            block atlas while it is streamed, which needs the native library.
            """);
    public static final Setting<Integer> STREAMING_POOL_MB = FILE.integer("memory.streamingPoolMb", 64, 8, 4096, """
            VRAM in megabytes for the detail of what is near, with mipStreaming.
            """);

    // ---- animations ----
    public static final Setting<Integer> ANIMATION_MEMORY_MB = FILE.integer("animations.animationMemoryMb", 32, 8, 2048, """
            Memory in megabytes the blended steps of an atlas's animated textures may take. Vanilla's
            textures need about 2 and keep every step at any value. High-resolution packs blend in fewer
            steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much
            more RAM and a longer first launch.
            """);
    public static final Setting<Boolean> ANIMATIONS_IN_SHADER = FILE.bool("animations.animationsInShader", false, """
            VERY EXPERIMENTAL. The shaders that draw the blocks play their animations, as game engines play
            flipbooks: every frame waits in VRAM, compressed, and each tick only says which one to show. Nothing
            is uploaded or copied, and no blended frame is kept in memory. Needs the native library and OpenGL
            4.2 or its extension, or Vulkan from Minecraft 26.3 on (not on macOS). Off while a shader pack is
            in use, and with Kerria installed. A mod that draws blocks with shaders of its own shows them without
            movement. Restart the game after changing it.
            """).withoutReload();
    public static final Setting<Boolean> SPLIT_ANIMATIONS = FILE.bool("animations.splitAnimations", false, """
            EXPERIMENTAL. Splits the block atlas in two. What does not move is compressed on its own, in any
            format, and never written to again. What moves is in a small texture beside it, uncompressed, with
            only the frame of each animation that is shown now, sent when it comes up. No frame is encoded,
            nor kept in VRAM, in memory or on the disk: the least VRAM, the fastest first launch, and nothing for
            drivers that are slow at writing to compressed textures (Intel's integrated GPUs) to wait for. The
            shaders that draw the blocks pick between the two. Needs OpenGL 4.2 or its extension, or
            Vulkan from Minecraft 26.3 on (not on macOS). Off while a shader pack is in use, and with Kerria installed. A mod that
            draws blocks with shaders of its own shows them without movement. It goes before
            animationsInShader. Restart the game after changing it.
            """).withoutReload();
    public static final Setting<Boolean> ANIMATION_FRAMES_IN_VRAM = FILE.bool("animations.animationFramesInVram", true, """
            Keeps drawn animation frames (both keyframes and interpolated steps) in VRAM and copies them on the GPU
            instead of re-uploading them every tick (OpenGL 4.3 / ARB_copy_image; falls back to a persistent PBO ring
            on macOS / older OpenGL). Works on both compressed and uncompressed atlases, and unlocks compressed block
            atlases on Intel integrated GPUs. Takes up to 64 MB of VRAM per atlas, or twice animationMemoryMb if larger.
            """);
    public static final Setting<Boolean> SMOOTH_ANIMATIONS = FILE.bool("animations.smoothAnimations", false, """
            EXPERIMENTAL. With splitAnimations or animationsInShader, blends every animation's frames into each other, not only of
            those whose texture asks for it (as water does not and magma does). It costs one more sample per
            animated pixel, and no memory.
            """);

    // ---- mipmaps ----
    public static final Setting<MipFilter> MIPMAP_FILTER = FILE.choice("mipmaps.mipmapFilter", MipFilter.GAME, """
            How the smaller versions of a texture that are drawn from afar are made. game: as this version of
            Minecraft does. box, mitchell, kaiser, lanczos: as game engines do when they import a texture, in
            linear light and with invisible texels left out, from the softest filter to the sharpest. It costs
            nothing while playing. From 1.21.11 on, a texture whose resource pack names a mipmap strategy
            (leaves, for one) keeps the game's.
            """);
    public static final Setting<Integer> MIPMAP_SHARPNESS = FILE.integer("mipmaps.mipmapSharpness", 0, 0, 10, """
            Sharpens those smaller versions, 0 (not at all) to 10. Too much makes distant textures flicker.
            Nothing with mipmapFilter = game.
            """);
    public static final Setting<Boolean> MIPMAP_COVERAGE = FILE.bool("mipmaps.preserveCutoutCoverage", true, """
            Keeps as much of leaves, grass and other cutout textures drawn from afar as from close by, so that
            they neither thin out nor fill up. Nothing with mipmapFilter = game.
            """);
    public static final Setting<Integer> MAX_TEXTURE_RESOLUTION = FILE.integer("mipmaps.maxTextureResolution", 0, 0, 4096, """
            Block and item textures larger than this are halved until they are not, as they load: 0 leaves them
            as they are. A 512x pack at 128 takes a sixteenth of its memory, on the GPU and off it, and loads
            that much faster. Rounded down to a power of two, 16 at least.
            """);
    public static final Setting<Boolean> EVEN_TEXTURE_SIZES = FILE.bool("mipmaps.evenTextureSizes", true, """
            The game gives an atlas no more mipmaps than its worst texture allows: a single one of 17x17, from
            any mod, leaves every block without any, and everything far away flickers. This enlarges such
            textures by a whole factor, which looks the same, and the atlas keeps its mipmaps.
            """);
    public static final Setting<Boolean> ENTITY_MIPMAPS = FILE.bool("mipmaps.entityMipmaps", false, """
            EXPERIMENTAL. Gives the textures of mobs, armor and other entities mipmaps, which the game does not,
            and filters them as textureFiltering and anisotropicFiltering say: they no longer flicker from afar.
            Needs what textureFiltering needs.
            """);

    // ---- filtering ----
    public static final Setting<TextureFilter> TEXTURE_FILTERING = FILE.choice("filtering.textureFiltering", TextureFilter.GAME, """
            EXPERIMENTAL. How blocks read their textures. game: as Minecraft does. smooth: as sharp, without
            jagged or crawling edges between texels, for next to nothing. rgss: four samples per pixel, for less
            shimmer at an angle. bilinear: blurred texels, as most 3D games have them. bicubic: the same,
            sharper and slower. Nothing bleeds in from neighbouring textures. Needs OpenGL 4.2 or its extension,
            or Vulkan from Minecraft 26.3 on (not on macOS). Off while a shader pack is in use. Best with a
            mipmapFilter other than game.
            """);
    public static final Setting<Integer> ANISOTROPIC_FILTERING = FILE.integer("filtering.anisotropicFiltering", 0, 0, 16, """
            EXPERIMENTAL. Samples along the direction a texture is seen at a slant in, 2 to 16 at most, or 0 for
            none: floors and walls that lead away stay sharp instead of blurring. Only pixels seen at a slant
            cost more. Needs the same as textureFiltering.
            """);
    public static final Setting<Integer> MIPMAP_BIAS = FILE.integer("filtering.mipmapBias", 0, -20, 20, """
            EXPERIMENTAL. Tenths of a mip level to add when the shaders choose one: -10 takes textures twice as
            large from afar, which is sharper and shimmers more; 10 the opposite. Needs the same as
            textureFiltering.
            """);

    // ---- surfaces ----
    public static final Setting<Integer> SURFACE_RELIEF = FILE.integer("surfaces.surfaceRelief", 0, 0, 4, """
            EXPERIMENTAL. Gives the textures of blocks depth: their dark texels lie lower than the light ones,
            by up to this many 32nds of a block, as the parallax occlusion mapping of game engines, but texel by
            texel, and up to the outline of the block. 0 leaves them flat. CAN BE VERY INACCURATE: the depth is
            guessed from how light each texel is, so a dark spot becomes a hole and a pale one a bump, whether
            they are or not. A resource pack may say how each texture is to be taken. Costs the graphics card
            some up close. Needs the same as textureFiltering.
            """);
    public static final Setting<Boolean> RELIEF_OUTLINES = FILE.bool("surfaces.reliefOutlines", true, """
            EXPERIMENTAL. surfaceRelief also shapes the outline of a block, where its edges and corners are seen
            against the sky or whatever is behind them. Without it they are straight and flat, and the graphics
            card has less to do.
            """);
    public static final Setting<Boolean> VARIED_TEXTURES = FILE.bool("surfaces.variedTextures", false, """
            EXPERIMENTAL. Makes gravel, cobblestone, stone, dirt, sand and others that repeat look a little
            different on every block, as game engines break up the pattern. Nothing is turned: patches of the
            texture show it shifted, cut out where the joint is seen the least, and those the game itself turns,
            with a cut at every edge, fit together too. IF A RESOURCE PACK SHOWS CUTS OR ODD JOINTS WITH IT,
            TURN IT OFF. Needs the same as textureFiltering.
            """);
    public static final Setting<Boolean> GROUND_TRANSITIONS = FILE.bool("surfaces.groundTransitions", false, """
            EXPERIMENTAL. Grass, dirt, sand, stone and other ground run into each other over the edge of the
            block, the higher texels first, as the layers of an engine's terrain, instead of stopping at a
            straight line. Within 54 blocks. Needs the same as textureFiltering.
            """);

    // ---- world ----
    public static final Setting<Boolean> FASTER_WORLD = FILE.bool("world.fasterWorld", true, """
            Draws the world with less work for the processor, which is what limits the frame rate wherever the
            graphics card is not: its sections share what the game sets up again for each one, and those with
            nothing in them are skipped. The world looks the same. A mod that draws the world itself, such as
            Sodium, leaves it nothing to do.
            """).withoutReload();
    public static final Setting<Boolean> FASTER_ENTITIES = FILE.bool("world.fasterEntities", true, """
            Draws mobs, chests, signs, dropped items and particles with less work for the processor: with one draw
            call for all that have the same texture instead of several for each, and their vertices written in one step.
            They look the same. From Minecraft 1.21.5 on the game itself draws them together, and only the second part is left.
            """).withoutReload();

    public static final Setting<Boolean> FASTER_FRAMES = FILE.bool("world.fasterFrames", true,
            "Reduces the per-frame work of binding shader textures and drawing text and the debug screen. Everything looks the same.").withoutReload();

    // ---- vramBudget ----
    public static final Setting<Integer> VRAM_BUDGET_TARGET_MB = FILE.integer("vramBudget.vramBudgetTargetMb", 2048, 64, 16384, """
            VRAM in megabytes Tessera may use for compressed atlases and the animation frame bank.
            The frame bank only grows within it. An atlas is still compressed above it, with a
            warning: BC1/BC7 are fixed-rate formats, and leaving it vanilla RGBA would take more.
            """);
    public static final Setting<Boolean> VRAM_BUDGET_AUTO = FILE.bool("vramBudget.vramBudgetAuto", false, """
            Sets the budget from the GPU instead: three quarters of its dedicated VRAM (NVIDIA) or of
            the free VRAM at startup (AMD). Where the driver does not say, vramBudgetTargetMb is used.
            """);
    public static final Setting<Boolean> FIT_TO_BUDGET = FILE.bool("vramBudget.fitToBudget", false, """
            Makes the largest textures of blocks and items smaller until their atlas fits the VRAM budget, with
            the filter of the mipmaps, as game engines do with their streaming pool. An atlas too large for the
            GPU, which would crash the game, is always made to fit.
            """);

    // ---- cache ----
    public static final Setting<String> CACHE_DIRECTORY = FILE.string("cache.cacheDirectory", "tessera-cache", """
            Cache directory for compressed atlas data, relative to the game directory.
            """);

    // ---- debug ----
    public static final Setting<Boolean> SHOW_EXTENDED_DEBUG_BREAKDOWN = FILE.bool("debug.showExtendedDebugBreakdown", false, """
            Displays the expanded breakdown by atlas on the F3 Debug Screen.
            """).withoutReload();
    public static final Setting<TextureView> TEXTURE_VIEW = FILE.choice("debug.textureView", TextureView.OFF, """
            EXPERIMENTAL. Shows what the shaders do with the block atlas, as the view modes of game engines:
            mipmaps colours each pixel by the mip level it is read from (as it is, green, yellow, orange, red),
            samples by how many samples anisotropicFiltering takes (red for 16), streaming by whether
            mipStreaming has the detail that is asked for (green, or red until it arrives). Needs the same as
            textureFiltering.
            """);

    /** Every setting, in the order of the file. */
    private static final List<Setting<?>> ALL = FILE.settings();

    static {
        FILE.complete();
    }

    private Config() {
    }

    /**
     * The values of the settings that only take effect when the textures are loaded again (all but those marked
     * {@link Setting#withoutReload()}): a change of any of them reloads resources.
     */
    public record Loaded(Map<Setting<?>, Object> values) {

        public static Loaded capture() {
            Map<Setting<?>, Object> values = new LinkedHashMap<>();
            // As stored: a part that has failed can be turned on again, and is then loaded with those.
            ALL.stream().filter(Setting::reloads).forEach(setting -> values.put(setting, stored(setting)));
            return new Loaded(values);
        }

        public boolean changed(Loaded previous, Setting<?> setting) {
            return !Objects.equals(values.get(setting), previous.values.get(setting));
        }

        /** What is not as in {@code previous}, for the log. */
        public String changes(Loaded previous) {
            return values.keySet().stream().filter(setting -> changed(previous, setting))
                    .map(setting -> setting.name() + " " + previous.values.get(setting) + " -> " + values.get(setting))
                    .collect(Collectors.joining(", "));
        }
    }

    /** Writes the values set since the last time to the file. */
    public static void save() {
        FILE.save();
    }

    /**
     * A switch that only counts when the game starts: {@link #get}, or what the file says while it is not loaded yet.
     */
    public static boolean atStartup(Setting<Boolean> value) {
        return FILE.atStartup(value);
    }

    private static volatile Loaded usedEarly;

    /**
     * Textures or shaders are being loaded with the settings as they are now. Where the client config is not read yet,
     * that is with the defaults: {@link #usedEarly} says so once it is. Any thread.
     */
    public static void inUse() {
        if (usedEarly == null && !FILE.isLoaded()) {
            usedEarly = Loaded.capture();
        }
    }

    /** The settings textures were loaded with before the file was read, or null when none were. */
    public static Loaded usedEarly() {
        return usedEarly;
    }

    /**
     * The value, or its default while the client config is not loaded yet: some
     * versions (1.21.7) stitch atlases before NeoForge loads client configs.
     */
    public static <T> T get(Setting<T> value) {
        T off = Health.override(value);
        return off != null ? off : stored(value);
    }

    /** What the file says, even if the part of Tessera it is for has been turned off. */
    public static <T> T stored(Setting<T> value) {
        return FILE.get(value);
    }
}
