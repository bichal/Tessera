package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.GpuTextureSupport;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.MipFilter;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/**
 * Tessera's options as they are being edited, the sections and groups they are shown in, and the presets. Tessera's own
 * screen shows them, and Sodium's ({@link SodiumPages}).
 *
 * <p>An option that does nothing as things are (another mod does its work, or another option makes it moot) is locked, and
 * says why. Its lock only asks for options declared before it: the compiler takes no other.
 */
final class Options {

    private static final List<Integer> SIZES = List.of(0, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096);

    /** What needs OpenGL. */
    private final Supplier<Lock> inThisVersion = () -> Lock.version(GameVersions.OPENGL);
    private final Option.Bool compression = Option.Bool.inverted("compression", Config.DISABLE_NATIVE_COMPRESSION);
    private final Supplier<Lock> whileCompressing = () -> compression.value ? Lock.off(note("needsCompression")) : null;
    private final Option.Number quality = new Option.Number(Config.COMPRESSION_QUALITY, 1, whileCompressing,
            value -> value == 0 ? note("quality.fastest") : value == 8 ? note("quality.best")
                    : value.equals(Config.COMPRESSION_QUALITY.getDefault()) ? note("quality.default") : null);
    private final Option.Bool highQualityOpaque = new Option.Bool(Config.HIGH_QUALITY_OPAQUE, whileCompressing);
    private final Option.Bool arrangeAtlases = new Option.Bool(Config.ARRANGE_ATLASES, whileCompressing);
    private final Option.Bool everythingOnGpu = new Option.Bool(Config.EVERYTHING_ON_GPU,
            Lock.first(inThisVersion, whileCompressing));
    /** What only the native library or the GPU can do in time. */
    private final Supplier<Lock> withEncoder = () -> everythingOnGpu.isOn() || TesseraRuntime.isNativeActive() ? null
            : Lock.system(note("needsNativeOrGpu"));
    private final Option.Bool compressGui = new Option.Bool(Config.COMPRESS_GUI_ATLAS, Lock.first(whileCompressing,
            () -> everythingOnGpu.isOn() || GpuTextureSupport.BC7.isSupported() || GpuTextureSupport.BC1.isSupported() ? null
                    : Lock.system(note("notPossibleHere"))));
    private final Option.Bool looseTextures = new Option.Bool(Config.COMPRESS_LOOSE_TEXTURES,
            Lock.first(() -> LooseTextures.possibleHere() ? null : Lock.system(note("notPossibleHere")), whileCompressing, withEncoder));
    /** The GPU has all the work already. */
    private final Supplier<Lock> onGpuAnyway = () -> everythingOnGpu.isOn() ? Lock.on(note("includedInGpu")) : null;
    private final Supplier<Lock> withCpu = Lock.first(inThisVersion, whileCompressing, onGpuAnyway);
    private final Option.Bool gpuCompression = new Option.Bool(Config.GPU_COMPRESSION, withCpu);

    /** Another mod that draws the animations: ours stay off, whatever they say. */
    private final String animationMod = ModCompat.animationMod();
    private final Supplier<Lock> withoutAnimationMod = () -> animationMod != null
            ? Lock.otherMod("locked.otherMod", animationMod) : whileCompressing.get();
    private final Option.Bool compressAnimated = new Option.Bool(Config.COMPRESS_ANIMATED_ATLASES,
            withoutAnimationMod);
    //? if =1.21.1 {
    private final Option.Bool pagedAtlas = new Option.Bool(Config.PAGED_ATLAS,
            () -> net.bichal.mods.tessera.atlas.PagedBlocks.conflicting() ? Lock.off(note("notWithPages")) : null).restarts();
    //?}
    private final Supplier<Lock> shadersChange = Lock.first(() -> !AtlasShaders.possibleHere() || AtlasShaders.refused() ? Lock.system(note("notPossibleHere")) : null,
            () -> {
                //? if =1.21.1 {
                if (net.bichal.mods.tessera.atlas.PagedBlocks.enabled()) {
                    return Lock.off(note("notWhilePaged"));
                }
                //?}
                return null;
            });
    /** Another mod draws the blocks with shaders that stay as they are. */
    private final Supplier<Lock> blocksInReach = () -> ShaderMods.blockShaderMod() == null ? null
            : Lock.otherMod("locked.shaderMod", ShaderMods.blockShaderMod());
    private final Supplier<Lock> playedByShaders = Lock.first(shadersChange, withoutAnimationMod, blocksInReach,
            () -> !compressAnimated.value ? Lock.off(note("needsAnimated")) : null);
    private final Option.Bool splitAnimations = new Option.Bool(Config.SPLIT_ANIMATIONS,
            Lock.first(playedByShaders, () -> ShaderAnimations.splitPossible() ? null : Lock.system(note("notPossibleHere")))).restarts();
    private final Option.Bool animationsInShader = new Option.Bool(Config.ANIMATIONS_IN_SHADER,
            Lock.first(playedByShaders, withEncoder, () -> splitAnimations.isOn() ? Lock.off(note("notWithSplit")) : null)).restarts();
    /** A shader pack plays none of them, so the game's way is used then whatever the option says. */
    private final Supplier<Lock> withoutShaders = Lock.first(withoutAnimationMod, () -> !compressAnimated.value ? Lock.off(note("needsAnimated"))
            : (animationsInShader.isOn() || splitAnimations.isOn()) && !ShaderMods.packInUse() ? Lock.off(note("notWithShader")) : null);
    private final Option.Number animationMemory = new Option.Number(Config.ANIMATION_MEMORY_MB, 8, withoutShaders,
            value -> Component.literal("MB"));
    private final Option.Bool animationsInVram = new Option.Bool(Config.ANIMATION_FRAMES_IN_VRAM,
            Lock.first(inThisVersion, () -> animationMod != null ? Lock.otherMod("locked.otherMod", animationMod) : null,
                    onGpuAnyway, () -> gpuCompression.isOn() ? Lock.on(note("onWithGpu")) : null,
                    () -> (animationsInShader.isOn() || splitAnimations.isOn()) && !ShaderMods.packInUse() ? Lock.off(note("notWithShader")) : null));

    private final Option.Bool smoothAnimations = new Option.Bool(Config.SMOOTH_ANIMATIONS,
            Lock.first(playedByShaders, () -> !animationsInShader.isOn() && !splitAnimations.isOn() ? Lock.off(note("needsShaderAnimations")) : null));

    private final Option.Choice<MipFilter> mipmapFilter = new Option.Choice<>(Config.MIPMAP_FILTER, null);
    private final Supplier<Lock> withOwnMips = () -> mipmapFilter.value == MipFilter.GAME ? Lock.off(note("needsMipmapFilter")) : null;
    private final Option.Number mipmapSharpness = new Option.Number(Config.MIPMAP_SHARPNESS, 1, withOwnMips, value -> null);
    private final Option.Bool mipmapCoverage = new Option.Bool(Config.MIPMAP_COVERAGE, withOwnMips);
    private final Option.Number maxResolution = new Option.Number(Config.MAX_TEXTURE_RESOLUTION, SIZES, null,
            value -> value == 0 ? note("noLimit") : Component.literal("x"));
    private final Supplier<Lock> withoutPack = Lock.first(shadersChange, () -> ShaderMods.packInUse() ? Lock.off(note("notWithShaderPack")) : null);
    private final Supplier<Lock> withOwnShaders = Lock.first(withoutPack, blocksInReach);
    private final Supplier<Lock> onSurfaces = Lock.first(withOwnShaders, () -> AtlasShaders.cannotPlace() ? Lock.system(note("notPossibleHere")) : null);
    /** The game's shaders draw the entities, whoever draws the blocks. */
    private final Option.Bool entityMipmaps = new Option.Bool(Config.ENTITY_MIPMAPS, withoutPack);
    private final Supplier<Lock> onAnything = Lock.first(withoutPack, () -> entityMipmaps.isOn() ? null : blocksInReach.get());
    private final Option.Choice<TextureFilter> textureFiltering = new Option.Choice<>(Config.TEXTURE_FILTERING, onAnything);
    private final Option.Number anisotropy = new Option.Number(Config.ANISOTROPIC_FILTERING, List.of(0, 2, 4, 8, 16), onAnything,
            value -> value == 0 ? note("off") : Component.literal("x"));
    private final Option.Number mipmapBias = new Option.Number(Config.MIPMAP_BIAS, 1, onAnything,
            value -> value == 0 ? null : Component.literal(String.format("(%+.1f)", value / 10.0)));

    private final Option.Bool evenSizes = new Option.Bool(Config.EVEN_TEXTURE_SIZES, null);
    private final Option.Choice<TextureView> textureView = new Option.Choice<>(Config.TEXTURE_VIEW, withOwnShaders);
    private final Option.Bool fitToBudget = new Option.Bool(Config.FIT_TO_BUDGET, null);
    private final Option.Bool asyncUpload = new Option.Bool(Config.ASYNC_UPLOAD, withCpu);

    private final Option.Number surfaceRelief = new Option.Number(Config.SURFACE_RELIEF, 1, onSurfaces,
            value -> value == 0 ? note("off") : null);
    private final Option.Bool reliefOutlines = new Option.Bool(Config.RELIEF_OUTLINES,
            Lock.first(surfaceRelief::locked, () -> surfaceRelief.value == 0 ? Lock.off(note("needsRelief")) : null));
    private final Option.Bool variedTextures = new Option.Bool(Config.VARIED_TEXTURES, onSurfaces);
    private final Option.Bool groundTransitions = new Option.Bool(Config.GROUND_TRANSITIONS, onSurfaces);
    private final Option.Bool fasterFrames = new Option.Bool(Config.FASTER_FRAMES, null);
    private final Option.Bool fasterEntities = new Option.Bool(Config.FASTER_ENTITIES, null);
    private final Option.Bool fasterWorld = new Option.Bool(Config.FASTER_WORLD, () -> ModCompat.worldMod() == null ? null
            : Lock.otherMod("locked.worldMod", ModCompat.worldMod()));

    private final Option.Bool mipStreaming = new Option.Bool(Config.MIP_STREAMING,
            Lock.first(withOwnShaders, whileCompressing, () -> AtlasShaders.cannotStream() ? Lock.system(note("notPossibleHere"))
                    : everythingOnGpu.isOn() && !TesseraRuntime.isNativeActive() ? Lock.off(note("notOnGpu")) : null));
    private final Option.Number streamingPool = new Option.Number(Config.STREAMING_POOL_MB, List.of(8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096),
            Lock.first(mipStreaming::locked, () -> !mipStreaming.value ? Lock.off(note("needsStreaming")) : null),
            value -> Component.literal("MB"));

    private final Option.Bool releaseImages = new Option.Bool(Config.RELEASE_SPRITE_IMAGES, null);
    private final Option.Bool releaseMipmaps = new Option.Bool(Config.RELEASE_SPRITE_MIPMAPS,
            () -> releaseImages.value ? Lock.on(note("includedInImages")) : null);
    //? if =1.21.1
    private final Option.Bool deduplicateSprites = new Option.Bool(Config.DEDUPLICATE_SPRITES, null);
    private final Option.Bool trimAtlases = new Option.Bool(Config.TRIM_ATLASES, null);
    private final Option.Bool vramBudgetAuto = new Option.Bool(Config.VRAM_BUDGET_AUTO, inThisVersion);
    private final Option.Number vramBudget = new Option.Number(Config.VRAM_BUDGET_TARGET_MB, 64, null,
            value -> Component.literal("MB"));
    final Option.Text cacheDirectory = new Option.Text(Config.CACHE_DIRECTORY);
    private final Option.Bool extendedDebug = new Option.Bool(Config.SHOW_EXTENDED_DEBUG_BREAKDOWN, null);

    final List<Section> sections = List.of(
            new Section("compression",
                    new Group("general", compression, quality),
                    new Group("atlases", highQualityOpaque, arrangeAtlases, compressGui),
                    new Group("otherTextures", looseTextures)),
            new Section("animations",
                    new Group("playback", compressAnimated, splitAnimations, animationsInShader, smoothAnimations),
                    new Group("frames", animationMemory, animationsInVram)),
            new Section("quality",
                    new Group("mipmapFilter", mipmapFilter, mipmapSharpness, mipmapCoverage),
                    new Group("mipmappedTextures", evenSizes, entityMipmaps)),
            new Section("filtering",
                    new Group("sampling", textureFiltering, anisotropy, mipmapBias),
                    new Group("inspection", textureView)),
            new Section("surfaces",
                    new Group("relief", surfaceRelief, reliefOutlines),
                    new Group("ground", variedTextures, groundTransitions)),
            new Section("memory",
                    new Group("videoMemory", maxResolution, mipStreaming, streamingPool,
                            //? if =1.21.1
                            deduplicateSprites,
                            //? if =1.21.1
                            pagedAtlas,
                            trimAtlases),
                    new Group("systemMemory", releaseMipmaps, releaseImages)),
            new Section("gpu",
                    new Group("frameRate", fasterFrames, fasterWorld, fasterEntities),
                    new Group("gpuWork", everythingOnGpu, gpuCompression, asyncUpload),
                    new Group("budget", vramBudgetAuto, vramBudget, fitToBudget)),
            new Section("cacheAndDebug",
                    new Group("diskCache", cacheDirectory),
                    new Group("debugScreen", extendedDebug)));

    /** What each preset changes; everything else goes to its default. */
    private final Map<String, Map<Option<?>, Object>> presets = new LinkedHashMap<>();

    {
        presets.put("default", Map.of());
        presets.put("quality", Map.of(quality, 8, highQualityOpaque, true, animationMemory, 128,
                mipmapFilter, MipFilter.KAISER, entityMipmaps, true, textureFiltering, TextureFilter.SMOOTH, anisotropy, 8));
        presets.put("gpu", Map.of(everythingOnGpu, true, animationsInShader, true, looseTextures, true));
        presets.put("memory", Map.of(mipStreaming, true, splitAnimations, true, looseTextures, true, compressGui, true, trimAtlases, true, animationMemory, 8));
    }

    /** All of them, in the order of the screens. */
    List<Option<?>> all() {
        List<Option<?>> all = new ArrayList<>();
        sections.forEach(section -> all.addAll(section.options()));
        return all;
    }

    /** Those whose values the lock of {@code option} may ask for, and more: the ones declared before it. */
    List<Option<?>> before(Option<?> option) {
        return all().stream().<Option<?>>map(other -> other).filter(other -> other.order < option.order).toList();
    }

    /** The preset they are all as, or "custom". */
    String preset() {
        for (Map.Entry<String, Map<Option<?>, Object>> preset : presets.entrySet()) {
            if (all().stream().filter(this::inPresets)
                    .allMatch(option -> option.value.equals(preset.getValue().getOrDefault(option, option.setting.getDefault())))) {
                return preset.getKey();
            }
        }
        return "custom";
    }

    /** Where the cache is and what F3 shows are nobody's preset, and what another mod, the driver or this version has locked stays as it is. */
    private boolean inPresets(Option<?> option) {
        Lock locked = option.locked();
        return option != cacheDirectory && option != extendedDebug && option != textureView && option != vramBudget && option != vramBudgetAuto
                && (locked == null || locked.kind() == Lock.Kind.AS_THINGS_ARE);
    }

    void nextPreset(String current) {
        List<String> names = List.copyOf(presets.keySet());
        usePreset(names.get((names.indexOf(current) + 1) % names.size()));
    }

    void usePreset(String name) {
        Map<Option<?>, Object> preset = presets.get(name);
        for (Option<?> option : all()) {
            if (inPresets(option)) {
                option.take(preset.getOrDefault(option, option.setting.getDefault()));
            }
        }
    }

    private static Component note(String key) {
        return text("note." + key);
    }

    /** Options with a screen or page of their own. */
    record Section(String key, List<Group> groups) {

        Section(String key, Group... groups) {
            this(key, List.of(groups));
        }

        List<Option<?>> options() {
            return groups.stream().<Option<?>>flatMap(group -> group.options().stream()).toList();
        }
    }

    /** Those of a section that are about the same, under a heading where there is room for it. */
    record Group(String key, List<Option<?>> options) {

        Group(String key, Option<?>... options) {
            this(key, List.of(options));
        }
    }
}
