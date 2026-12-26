package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.MipFilter;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.health.Health;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Tessera's settings, on both loaders: NeoForge's mod list opens it, and Mod Menu on Fabric. The first screen
 * has what Tessera saves now, the presets and the sections; each section is a screen with its options.
 *
 * <p>Nothing is written until the first screen closes, and then all at once; its Cancel button throws the
 * changes away. An option that does nothing as things are (another mod does its work, or another option
 * makes it moot) is locked, and says why; one that this version of Minecraft cannot have is red as well. Vanilla
 * widgets only.
 */
public final class TesseraConfigScreen extends Screen {

    private static final int WIDTH = 310;
    private static final int ROW = 24;

    private static final List<Integer> SIZES = List.of(0, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096);

    private final Screen parent;
    //? if fabric
    /*private final Config.Loaded before = Config.Loaded.capture();*/

    // ---- the options ----

    /** What needs OpenGL. */
    private final Supplier<Lock> inThisVersion = () -> Lock.version(GameVersions.OPENGL);
    private final Option.Bool compression = Option.Bool.inverted("compression", Config.DISABLE_NATIVE_COMPRESSION);
    private final Supplier<Lock> whileCompressing = () -> compression.value ? Lock.off(note("needsCompression")) : null;
    private final Option.Number quality = new Option.Number(Config.COMPRESSION_QUALITY, 0, 8, 1, whileCompressing,
            value -> value == 0 ? note("quality.fastest") : value == 8 ? note("quality.best")
                    : value.equals(Config.COMPRESSION_QUALITY.getDefault()) ? note("quality.default") : null);
    private final Option.Bool highQualityOpaque = new Option.Bool(Config.HIGH_QUALITY_OPAQUE, whileCompressing);
    private final Option.Bool arrangeAtlases = new Option.Bool(Config.ARRANGE_ATLASES, whileCompressing);
    private final Option.Bool compressGui = new Option.Bool(Config.COMPRESS_GUI_ATLAS, whileCompressing);
    private final Option.Bool looseTextures = new Option.Bool(Config.COMPRESS_LOOSE_TEXTURES,
            Lock.first(inThisVersion, whileCompressing));
    private final Option.Bool everythingOnGpu = new Option.Bool(Config.EVERYTHING_ON_GPU,
            Lock.first(inThisVersion, whileCompressing));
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
    private final Option.Bool animationsInShader = new Option.Bool(Config.ANIMATIONS_IN_SHADER,
            Lock.first(inThisVersion, withoutAnimationMod, () -> !AtlasShaders.possibleHere() ? Lock.system(note("notPossibleHere"))
                    : !compressAnimated.value ? Lock.off(note("needsAnimated")) : null)).restarts();
    /** A shader pack plays none of them, so the game's way is used then whatever the option says. */
    private final Supplier<Lock> withoutShaders = Lock.first(withoutAnimationMod, () -> !compressAnimated.value ? Lock.off(note("needsAnimated"))
            : animationsInShader.isOn() && !ShaderMods.packInUse() ? Lock.off(note("notWithShader")) : null);
    private final Option.Number animationMemory = new Option.Number(Config.ANIMATION_MEMORY_MB, 8, 2048, 8, withoutShaders,
            value -> Component.literal("MB"));
    private final Option.Bool animationsInVram = new Option.Bool(Config.ANIMATION_FRAMES_IN_VRAM,
            Lock.first(inThisVersion, withoutShaders, onGpuAnyway, () -> gpuCompression.isOn() ? Lock.on(note("onWithGpu")) : null));

    private final Option.Bool smoothAnimations = new Option.Bool(Config.SMOOTH_ANIMATIONS,
            Lock.first(animationsInShader::locked, () -> !animationsInShader.value ? Lock.off(note("needsShaderAnimations")) : null));

    private final Option.Choice<MipFilter> mipmapFilter = new Option.Choice<>(Config.MIPMAP_FILTER, null);
    private final Supplier<Lock> withOwnMips = () -> mipmapFilter.value == MipFilter.GAME ? Lock.off(note("needsMipmapFilter")) : null;
    private final Option.Number mipmapSharpness = new Option.Number(Config.MIPMAP_SHARPNESS, 0, 10, 1, withOwnMips, value -> null);
    private final Option.Bool mipmapCoverage = new Option.Bool(Config.MIPMAP_COVERAGE, withOwnMips);
    private final Option.Number maxResolution = new Option.Number(Config.MAX_TEXTURE_RESOLUTION, SIZES, null,
            value -> value == 0 ? note("noLimit") : Component.literal("x"));
    private final Supplier<Lock> withOwnShaders = Lock.first(inThisVersion, () -> !AtlasShaders.possibleHere() ? Lock.system(note("notPossibleHere"))
            : ShaderMods.packInUse() ? Lock.off(note("notWithShaderPack")) : null);
    private final Option.Choice<TextureFilter> textureFiltering = new Option.Choice<>(Config.TEXTURE_FILTERING, withOwnShaders);
    private final Option.Number anisotropy = new Option.Number(Config.ANISOTROPIC_FILTERING, List.of(0, 2, 4, 8, 16), withOwnShaders,
            value -> value == 0 ? note("off") : Component.literal("x"));
    private final Option.Number mipmapBias = new Option.Number(Config.MIPMAP_BIAS, -20, 20, 1, withOwnShaders,
            value -> value == 0 ? null : Component.literal(String.format("(%+.1f)", value / 10.0)));

    private final Option.Bool evenSizes = new Option.Bool(Config.EVEN_TEXTURE_SIZES, null);
    private final Option.Choice<TextureView> textureView = new Option.Choice<>(Config.TEXTURE_VIEW, withOwnShaders);
    private final Option.Bool fitToBudget = new Option.Bool(Config.FIT_TO_BUDGET, null);
    private final Option.Bool asyncUpload = new Option.Bool(Config.ASYNC_UPLOAD, withCpu);

    private final Option.Number surfaceRelief = new Option.Number(Config.SURFACE_RELIEF, 0, 4, 1, withOwnShaders,
            value -> value == 0 ? note("off") : null);
    private final Option.Bool reliefOutlines = new Option.Bool(Config.RELIEF_OUTLINES,
            Lock.first(surfaceRelief::locked, () -> surfaceRelief.value == 0 ? Lock.off(note("needsRelief")) : null));
    private final Option.Bool variedTextures = new Option.Bool(Config.VARIED_TEXTURES, withOwnShaders);
    private final Option.Bool groundTransitions = new Option.Bool(Config.GROUND_TRANSITIONS, withOwnShaders);
    private final Option.Bool fasterFrames = new Option.Bool(Config.FASTER_FRAMES, null);
    private final Option.Bool fasterEntities = new Option.Bool(Config.FASTER_ENTITIES, null);
    private final Option.Bool fasterWorld = new Option.Bool(Config.FASTER_WORLD, () -> ModCompat.worldMod() == null ? null
            : Lock.otherMod("locked.worldMod", ModCompat.worldMod()));

    private final Option.Bool entityMipmaps = new Option.Bool(Config.ENTITY_MIPMAPS, withOwnShaders);
    private final Option.Bool mipStreaming = new Option.Bool(Config.MIP_STREAMING,
            Lock.first(withOwnShaders, whileCompressing, () -> everythingOnGpu.isOn() ? Lock.off(note("notOnGpu")) : null));
    private final Option.Number streamingPool = new Option.Number(Config.STREAMING_POOL_MB, List.of(8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096),
            Lock.first(mipStreaming::locked, () -> !mipStreaming.value ? Lock.off(note("needsStreaming")) : null),
            value -> Component.literal("MB"));

    private final Option.Bool releaseImages = new Option.Bool(Config.RELEASE_SPRITE_IMAGES, null);
    private final Option.Bool releaseMipmaps = new Option.Bool(Config.RELEASE_SPRITE_MIPMAPS,
            () -> releaseImages.value ? Lock.on(note("includedInImages")) : null);
    private final Option.Bool trimAtlases = new Option.Bool(Config.TRIM_ATLASES, null);
    private final Option.Bool vramBudgetAuto = new Option.Bool(Config.VRAM_BUDGET_AUTO, inThisVersion);
    private final Option.Number vramBudget = new Option.Number(Config.VRAM_BUDGET_TARGET_MB, 64, 16384, 64, null,
            value -> Component.literal("MB"));
    private final Option.Text cacheDirectory = new Option.Text(Config.CACHE_DIRECTORY);
    private final Option.Bool extendedDebug = new Option.Bool(Config.SHOW_EXTENDED_DEBUG_BREAKDOWN, null);

    private final List<Section> sections = List.of(
            new Section("compression", List.of(compression, quality, highQualityOpaque, arrangeAtlases, looseTextures, compressGui)),
            new Section("animations", List.of(compressAnimated, animationsInShader, animationMemory, animationsInVram, smoothAnimations)),
            new Section("quality", List.of(mipmapFilter, mipmapSharpness, mipmapCoverage, evenSizes, entityMipmaps)),
            new Section("filtering", List.of(textureFiltering, anisotropy, mipmapBias, textureView)),
            new Section("surfaces", List.of(surfaceRelief, reliefOutlines, variedTextures, groundTransitions)),
            new Section("memory", List.of(maxResolution, mipStreaming, streamingPool, releaseMipmaps, releaseImages, trimAtlases)),
            new Section("gpu", List.of(fasterFrames, fasterWorld, fasterEntities, everythingOnGpu, gpuCompression, asyncUpload, vramBudgetAuto,
                    vramBudget, fitToBudget)),
            new Section("cacheAndDebug", List.of(cacheDirectory, extendedDebug)));

    /** What each preset changes; everything else goes to its default. */
    private final Map<String, Map<Option<?>, Object>> presets = new LinkedHashMap<>();

    {
        presets.put("default", Map.of());
        presets.put("quality", Map.of(quality, 8, highQualityOpaque, true, animationMemory, 128,
                mipmapFilter, MipFilter.KAISER, entityMipmaps, true, textureFiltering, TextureFilter.SMOOTH, anisotropy, 8));
        presets.put("gpu", Map.of(everythingOnGpu, true, animationsInShader, true, looseTextures, true));
        presets.put("memory", Map.of(mipStreaming, true, looseTextures, true, compressGui, true, trimAtlases, true, animationMemory, 8));
    }

    public TesseraConfigScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private List<Option<?>> options() {
        List<Option<?>> all = new ArrayList<>();
        sections.forEach(section -> all.addAll(section.options));
        return all;
    }

    // ---- the first screen ----

    @Override
    protected void init() {
        int x = this.width / 2 - WIDTH / 2, half = (WIDTH - 10) / 2;
        int rows = sections.size() / 2 + 1; // the links and credits come after them
        int failed = Health.failures().size();
        int y = Math.max(8, (this.height - (rows + (failed > 0 ? 3 : 2)) * ROW - 78) / 2);
        addRenderableWidget(new StringWidget(x, y, WIDTH, 9, this.title, this.font));
        addRenderableWidget(new StringWidget(x, y + 14, WIDTH, 9, saved(), this.font));
        y += 32;
        if (failed > 0) {
            addRenderableWidget(Button.builder(text("problems", failed).withStyle(ChatFormatting.RED),
                            button -> TesseraCompat.setScreen(new ProblemsScreen(this)))
                    .bounds(x, y, WIDTH, 20)
                    .tooltip(Tooltip.create(text("problems.tooltip")))
                    .build());
            y += ROW;
        }
        String preset = preset();
        addRenderableWidget(Button.builder(Component.translatable("options.generic_value", text("preset"), text("preset." + preset)),
                        button -> { nextPreset(preset); rebuildWidgets(); })
                .bounds(x, y, WIDTH, 20)
                .tooltip(Tooltip.create(text("preset." + preset + ".tooltip")))
                .build());
        y += ROW + 6;
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            boolean broken = section.options.stream().allMatch(Option::broken); // nothing in it could be changed
            Component label = broken ? text(section.key).withStyle(ChatFormatting.RED)
                    : section.options.stream().anyMatch(Option::changed)
                    ? text(section.key).append(" *").withStyle(ChatFormatting.YELLOW) : text(section.key);
            Button open = Button.builder(label, button -> TesseraCompat.setScreen(new SectionScreen(section)))
                    .bounds(x + i % 2 * (half + 10), y + i / 2 * ROW, half, 20)
                    .tooltip(Tooltip.create(broken ? section.options.get(0).reason() : text(section.key + ".tooltip")))
                    .build();
            open.active = !broken;
            addRenderableWidget(open);
        }
        addRenderableWidget(Button.builder(text("about"), button -> TesseraCompat.setScreen(new AboutScreen(this)))
                .bounds(x + sections.size() % 2 * (half + 10), y + sections.size() / 2 * ROW, half, 20)
                .tooltip(Tooltip.create(text("about.tooltip")))
                .build());
        y += rows * ROW + 4;
        addRenderableWidget(new StringWidget(x, y, WIDTH, 9, consequence(), this.font));
        y += 14;
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> leave())
                .bounds(x, y, half, 20)
                .build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(x + half + 10, y, half, 20)
                .build());
    }

    /** What the textures take now, and without Tessera. */
    private static Component saved() {
        double now = DebugOverlay.totalCompressedAtlasBytes / 1048576.0, before = now + DebugOverlay.bytesSavedByBC7 / 1048576.0;
        return DebugOverlay.isCompressedAtlasActive && before > now
                ? text("saved", String.format("%.1f", now), String.format("%.1f", before),
                        Math.round(100 - now * 100 / before)).withStyle(ChatFormatting.GREEN)
                : text("savedNothing").withStyle(ChatFormatting.GRAY);
    }

    /** What closing this screen will do. */
    private Component consequence() {
        List<Option<?>> changed = options().stream().<Option<?>>map(option -> option).filter(Option::changed).toList();
        if (changed.stream().anyMatch(option -> option.restarts)) {
            return text("needsRestart").withStyle(ChatFormatting.GOLD);
        }
        return changed.stream().anyMatch(option -> option.setting.reloads())
                ? text("reloads").withStyle(ChatFormatting.YELLOW) : Component.empty();
    }

    private String preset() {
        for (Map.Entry<String, Map<Option<?>, Object>> preset : presets.entrySet()) {
            if (options().stream().filter(TesseraConfigScreen.this::inPresets)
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

    private void nextPreset(String current) {
        List<String> names = List.copyOf(presets.keySet());
        usePreset(names.get((names.indexOf(current) + 1) % names.size()));
    }

    public void usePreset(String name) {
        Map<Option<?>, Object> preset = presets.get(name);
        for (Option<?> option : options()) {
            if (inPresets(option)) {
                option.take(preset.getOrDefault(option, option.setting.getDefault()));
            }
        }
    }

    @Override
    public void onClose() {
        boolean changed = false;
        for (Option<?> option : options()) {
            changed |= option.commit();
        }
        if (changed) {
            Config.save();
            //? if fabric
            /*Tessera.applySettingsChange(before, Config.Loaded.capture());*/
        }
        leave();
    }

    private void leave() {
        TesseraCompat.setScreen(this.parent);
    }

    /** Every screen that opens from this one, without going through its button: the sections, the problems, the credits and a notice. */
    public List<Screen> screens() {
        AboutScreen about = new AboutScreen(this);
        List<Screen> screens = new ArrayList<>();
        sections.forEach(section -> screens.add(new SectionScreen(section)));
        screens.addAll(List.of(new ProblemsScreen(this), about,
                new NoticeScreen(about, "Tessera", Notices.license(), Links.file("LICENSE"), Notices.OWN_NAMES)));
        return screens;
    }

    static MutableComponent text(String key, Object... values) {
        return Component.translatable("tessera.configuration." + key, values);
    }

    private static Component note(String key) {
        return text("note." + key);
    }

    /** A group of options with a screen of their own. */
    private record Section(String key, List<Option<?>> options) {
    }

    // ---- the screen of one section ----

    private final class SectionScreen extends Screen {

        private final Section section;
        private final List<Runnable> refreshers = new ArrayList<>();

        SectionScreen(Section section) {
            super(text(section.key));
            this.section = section;
        }

        @Override
        protected void init() {
            int x = this.width / 2 - WIDTH / 2, controlWidth = WIDTH - 2 * 22;
            // The one reason all its locked options share is said once, above them.
            Component shared = section.options.stream().map(Option::reason).filter(Objects::nonNull).findFirst().orElse(null);
            boolean above = shared != null && section.options.stream().allMatch(option -> shared.equals(option.reason()));
            MultiLineTextWidget notice = above ? new MultiLineTextWidget(
                    Component.empty().append(shared).withStyle(ChatFormatting.GOLD), this.font).setMaxWidth(WIDTH).setCentered(true) : null;
            int noticeHeight = notice == null ? 0 : notice.getHeight() + 6;
            int rows = section.options.size() + (section.options.contains(cacheDirectory) ? 1 : 0);
            int y = Math.max(8, (this.height - (rows + 2) * ROW - 28 - noticeHeight) / 2);
            addRenderableWidget(new StringWidget(x, y, WIDTH, 9, this.title, this.font));
            y += 16;
            if (notice != null) {
                notice.setPosition(this.width / 2 - notice.getWidth() / 2, y);
                addRenderableWidget(notice);
                y += noticeHeight;
            }
            refreshers.clear();
            for (Option<?> option : section.options) {
                AbstractWidget control = option.control(this.font, x, y, controlWidth, this::rebuildWidgets, this::refresh);
                if (option.broken()) {
                    control.setMessage(Component.empty().append(control.getMessage()).withStyle(ChatFormatting.RED));
                }
                refreshers.add(() -> {
                    // Why, and on which versions it works, is all there is to say about one that cannot be had; with more, a small window cuts it off.
                    Component locked = option.reason();
                    control.active = locked == null; // grey when it is not
                    control.setTooltip(Tooltip.create(locked == null ? option.tooltip() : option.broken() ? locked
                            : Component.empty().append(Component.empty().append(locked).withStyle(ChatFormatting.GOLD)).append("\n\n").append(option.tooltip())));
                });
                addRenderableWidget(control);
                icon("↶", "undo", x + controlWidth + 2, y, () -> option.locked() == null && option.changed(), option::undo);
                icon("↺", "reset", x + controlWidth + 24, y, () -> option.locked() == null && !option.isDefault(), option::reset);
                y += ROW;
            }
            int half = (WIDTH - 10) / 2;
            if (section.options.contains(cacheDirectory)) {
                addRenderableWidget(Button.builder(text("openCache"), button -> AtlasChains.cache().openFolder())
                        .bounds(x, y, half, 20)
                        .tooltip(Tooltip.create(text("openCache.tooltip")))
                        .build());
                addRenderableWidget(Button.builder(text("clearCache",
                                String.format("%.1f", AtlasChains.cache().sizeBytes() / 1048576.0)),
                                button -> { AtlasChains.cache().prune(0); rebuildWidgets(); })
                        .bounds(x + half + 10, y, half, 20)
                        .tooltip(Tooltip.create(text("clearCache.tooltip")))
                        .build());
                y += ROW;
            }
            y += 6;
            Button resetAll = Button.builder(text("resetAll"), button -> {
                        // In order: compression back on unlocks the rest of its section.
                        section.options.stream().filter(option -> option.locked() == null).forEach(Option::reset);
                        rebuildWidgets();
                    })
                    .bounds(x, y, half, 20)
                    .build();
            refreshers.add(() -> resetAll.active = section.options.stream().anyMatch(option -> option.locked() == null && !option.isDefault()));
            addRenderableWidget(resetAll);
            addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                    .bounds(x + half + 10, y, half, 20)
                    .build());
            refresh();
        }

        /** A slider moved, which would lose hold of itself if the widgets were made again: what can be changed now, and which buttons have something to do. */
        private void refresh() {
            refreshers.forEach(Runnable::run);
        }

        private void icon(String symbol, String key, int x, int y, BooleanSupplier active, Runnable action) {
            Button button = Button.builder(Component.literal(symbol), pressed -> { action.run(); rebuildWidgets(); })
                    .bounds(x, y, 20, 20)
                    .tooltip(Tooltip.create(text(key)))
                    .build();
            refreshers.add(() -> button.active = active.getAsBoolean());
            addRenderableWidget(button);
        }

        @Override
        public void onClose() {
            TesseraCompat.setScreen(TesseraConfigScreen.this);
        }
    }
}
