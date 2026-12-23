package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.MipFilter;
import net.bichal.mods.tessera.config.Setting;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.health.Health;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final Config.ReloadSensitiveSnapshot before = Config.ReloadSensitiveSnapshot.capture();

    // ---- the options ----

    /** What needs OpenGL. */
    private final Supplier<Lock> inThisVersion = () -> Lock.version(GameVersions.OPENGL);
    private final BoolOption compression = new BoolOption("compression", Config.DISABLE_NATIVE_COMPRESSION, true, null);
    private final Supplier<Lock> whileCompressing = () -> compression.value ? Lock.off(note("needsCompression")) : null;
    private final IntOption quality = new IntOption("compressionQuality", Config.COMPRESSION_QUALITY, 0, 8, 1, whileCompressing,
            value -> value == 0 ? note("quality.fastest") : value == 8 ? note("quality.best")
                    : value.equals(Config.COMPRESSION_QUALITY.getDefault()) ? note("quality.default") : null);
    private final BoolOption highQualityOpaque = new BoolOption("highQualityOpaqueAtlases", Config.HIGH_QUALITY_OPAQUE, false, whileCompressing);
    private final BoolOption arrangeAtlases = new BoolOption("arrangeAtlases", Config.ARRANGE_ATLASES, false, whileCompressing);
    private final BoolOption compressGui = new BoolOption("compressGuiAtlas", Config.COMPRESS_GUI_ATLAS, false, whileCompressing);
    private final BoolOption looseTextures = new BoolOption("compressLooseTextures", Config.COMPRESS_LOOSE_TEXTURES, false,
            () -> inThisVersion.get() != null ? inThisVersion.get() : whileCompressing.get());
    private final BoolOption everythingOnGpu = new BoolOption("everythingOnGpu", Config.EVERYTHING_ON_GPU, false,
            () -> inThisVersion.get() != null ? inThisVersion.get() : whileCompressing.get());
    /** The GPU has all the work already. */
    private final Supplier<Lock> withCpu = () -> inThisVersion.get() != null ? inThisVersion.get() : whileCompressing.get() != null ? whileCompressing.get()
            : everythingOnGpu.value && everythingOnGpu.locked() == null ? Lock.on(note("includedInGpu")) : null;
    private final BoolOption gpuCompression = new BoolOption("gpuCompression", Config.GPU_COMPRESSION, false, withCpu);

    /** Another mod that draws the animations: ours stay off, whatever they say. */
    private final String animationMod = ModCompat.animationMod();
    private final Supplier<Lock> withoutAnimationMod = () -> animationMod != null
            ? Lock.off(Component.translatable("tessera.configuration.locked.otherMod", animationMod)) : whileCompressing.get();
    private final BoolOption compressAnimated = new BoolOption("compressAnimatedAtlases", Config.COMPRESS_ANIMATED_ATLASES, false,
            withoutAnimationMod);
    private final BoolOption animationsInShader = new BoolOption("animationsInShader", Config.ANIMATIONS_IN_SHADER, false,
            () -> inThisVersion.get() != null ? inThisVersion.get() : withoutAnimationMod.get() != null ? withoutAnimationMod.get()
                    : !AtlasShaders.possibleHere() ? Lock.off(note("notPossibleHere"))
                    : !compressAnimated.value ? Lock.off(note("needsAnimated")) : null).restarts();
    /** A shader pack plays none of them, so the game's way is used then whatever the option says. */
    private final Supplier<Lock> withoutShaders = () -> withoutAnimationMod.get() != null ? withoutAnimationMod.get()
            : !compressAnimated.value ? Lock.off(note("needsAnimated"))
            : animationsInShader.value && animationsInShader.locked() == null && !AtlasShaders.shaderPackInUse()
            ? Lock.off(note("notWithShader")) : null;
    private final Supplier<Lock> withFrames = () -> inThisVersion.get() != null ? inThisVersion.get() : withoutShaders.get() != null ? withoutShaders.get()
            : everythingOnGpu.value && everythingOnGpu.locked() == null ? Lock.on(note("includedInGpu")) : null;
    private final IntOption animationMemory = new IntOption("animationMemoryMb", Config.ANIMATION_MEMORY_MB, 8, 2048, 8, withoutShaders,
            value -> Component.literal("MB"));
    private final BoolOption animationsInVram = new BoolOption("animationFramesInVram", Config.ANIMATION_FRAMES_IN_VRAM, false,
            () -> withFrames.get() != null ? withFrames.get() : gpuCompression.value && gpuCompression.locked() == null
                    ? Lock.on(note("onWithGpu")) : null);

    private final BoolOption smoothAnimations = new BoolOption("smoothAnimations", Config.SMOOTH_ANIMATIONS, false,
            () -> animationsInShader.locked() != null ? animationsInShader.locked()
                    : !animationsInShader.value ? Lock.off(note("needsShaderAnimations")) : null);

    private final EnumOption<MipFilter> mipmapFilter = new EnumOption<>("mipmapFilter", Config.MIPMAP_FILTER, null);
    private final Supplier<Lock> withOwnMips = () -> mipmapFilter.value == MipFilter.GAME ? Lock.off(note("needsMipmapFilter")) : null;
    private final IntOption mipmapSharpness = new IntOption("mipmapSharpness", Config.MIPMAP_SHARPNESS, 0, 10, 1, withOwnMips, value -> null);
    private final BoolOption mipmapCoverage = new BoolOption("preserveCutoutCoverage", Config.MIPMAP_COVERAGE, false, withOwnMips);
    private final IntOption maxResolution = new IntOption("maxTextureResolution", Config.MAX_TEXTURE_RESOLUTION, SIZES, null,
            value -> value == 0 ? note("noLimit") : Component.literal("x"));
    private final Supplier<Lock> withOwnShaders = () -> inThisVersion.get() != null ? inThisVersion.get()
            : !AtlasShaders.possibleHere() ? Lock.off(note("notPossibleHere"))
            : AtlasShaders.shaderPackInUse() ? Lock.off(note("notWithShaderPack")) : null;
    private final EnumOption<TextureFilter> textureFiltering = new EnumOption<>("textureFiltering", Config.TEXTURE_FILTERING, withOwnShaders);
    private final IntOption anisotropy = new IntOption("anisotropicFiltering", Config.ANISOTROPIC_FILTERING, List.of(0, 2, 4, 8, 16), withOwnShaders,
            value -> value == 0 ? note("off") : Component.literal("x"));
    private final IntOption mipmapBias = new IntOption("mipmapBias", Config.MIPMAP_BIAS, -20, 20, 1, withOwnShaders,
            value -> value == 0 ? null : Component.literal(String.format("(%+.1f)", value / 10.0)));

    private final BoolOption evenSizes = new BoolOption("evenTextureSizes", Config.EVEN_TEXTURE_SIZES, false, null);
    private final EnumOption<TextureView> textureView = new EnumOption<>("textureView", Config.TEXTURE_VIEW, withOwnShaders);
    private final BoolOption fitToBudget = new BoolOption("fitToBudget", Config.FIT_TO_BUDGET, false, null);
    private final BoolOption asyncUpload = new BoolOption("asyncUpload", Config.ASYNC_UPLOAD, false, withCpu);

    private final IntOption surfaceRelief = new IntOption("surfaceRelief", Config.SURFACE_RELIEF, 0, 4, 1, withOwnShaders,
            value -> value == 0 ? note("off") : null);
    private final BoolOption reliefOutlines = new BoolOption("reliefOutlines", Config.RELIEF_OUTLINES, false,
            () -> surfaceRelief.locked() != null ? surfaceRelief.locked() : surfaceRelief.value == 0 ? Lock.off(note("needsRelief")) : null);
    private final BoolOption variedTextures = new BoolOption("variedTextures", Config.VARIED_TEXTURES, false, withOwnShaders);
    private final BoolOption groundTransitions = new BoolOption("groundTransitions", Config.GROUND_TRANSITIONS, false, withOwnShaders);
    private final BoolOption fasterWorld = new BoolOption("fasterWorld", Config.FASTER_WORLD, false, () -> ModCompat.worldMod() == null ? null
            : Lock.off(Component.translatable("tessera.configuration.locked.worldMod", ModCompat.worldMod())));

    private final BoolOption entityMipmaps = new BoolOption("entityMipmaps", Config.ENTITY_MIPMAPS, false, withOwnShaders);
    private final BoolOption mipStreaming = new BoolOption("mipStreaming", Config.MIP_STREAMING, false,
            () -> withOwnShaders.get() != null ? withOwnShaders.get() : whileCompressing.get() != null ? whileCompressing.get()
                    : everythingOnGpu.value && everythingOnGpu.locked() == null ? Lock.off(note("notOnGpu")) : null);
    private final IntOption streamingPool = new IntOption("streamingPoolMb", Config.STREAMING_POOL_MB, List.of(8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096),
            () -> mipStreaming.locked() != null ? mipStreaming.locked() : !mipStreaming.value ? Lock.off(note("needsStreaming")) : null,
            value -> Component.literal("MB"));

    private final BoolOption releaseImages = new BoolOption("releaseSpriteImages", Config.RELEASE_SPRITE_IMAGES, false, null);
    private final BoolOption releaseMipmaps = new BoolOption("releaseSpriteMipmaps", Config.RELEASE_SPRITE_MIPMAPS, false,
            () -> releaseImages.value ? Lock.on(note("includedInImages")) : null);
    private final BoolOption trimAtlases = new BoolOption("trimAtlases", Config.TRIM_ATLASES, false, null);
    private final BoolOption vramBudgetAuto = new BoolOption("vramBudgetAuto", Config.VRAM_BUDGET_AUTO, false, inThisVersion);
    private final IntOption vramBudget = new IntOption("vramBudgetTargetMb", Config.VRAM_BUDGET_TARGET_MB, 64, 16384, 64, null,
            value -> Component.literal("MB"));
    private final TextOption cacheDirectory = new TextOption("cacheDirectory", Config.CACHE_DIRECTORY);
    private final BoolOption extendedDebug = new BoolOption("showExtendedDebugBreakdown", Config.SHOW_EXTENDED_DEBUG_BREAKDOWN, false, null);

    private final List<Section> sections = List.of(
            new Section("compression", List.of(compression, quality, highQualityOpaque, arrangeAtlases, looseTextures, compressGui)),
            new Section("animations", List.of(compressAnimated, animationsInShader, animationMemory, animationsInVram, smoothAnimations)),
            new Section("quality", List.of(mipmapFilter, mipmapSharpness, mipmapCoverage, evenSizes, entityMipmaps)),
            new Section("filtering", List.of(textureFiltering, anisotropy, mipmapBias, textureView)),
            new Section("surfaces", List.of(surfaceRelief, reliefOutlines, variedTextures, groundTransitions)),
            new Section("memory", List.of(maxResolution, mipStreaming, streamingPool, releaseMipmaps, releaseImages, trimAtlases)),
            new Section("gpu", List.of(fasterWorld, everythingOnGpu, gpuCompression, asyncUpload, vramBudgetAuto, vramBudget, fitToBudget)),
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
        super(Component.translatable("tessera.configuration.title"));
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
            addRenderableWidget(Button.builder(Component.translatable("tessera.configuration.problems", failed).withStyle(ChatFormatting.RED),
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
            Component label = broken ? Component.empty().append(text(section.key)).withStyle(ChatFormatting.RED)
                    : section.options.stream().anyMatch(Option::changed)
                    ? Component.empty().append(text(section.key)).append(" *").withStyle(ChatFormatting.YELLOW) : text(section.key);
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
                ? Component.translatable("tessera.configuration.saved", String.format("%.1f", now), String.format("%.1f", before),
                        Math.round(100 - now * 100 / before)).withStyle(ChatFormatting.GREEN)
                : text("savedNothing").copy().withStyle(ChatFormatting.GRAY);
    }

    /** What closing this screen will do. */
    private Component consequence() {
        List<Option<?>> changed = options().stream().<Option<?>>map(option -> option).filter(Option::changed).toList();
        if (changed.stream().anyMatch(option -> option.restarts)) {
            return text("needsRestart").copy().withStyle(ChatFormatting.GOLD);
        }
        return changed.stream().anyMatch(option -> option != extendedDebug && option != fasterWorld)
                ? text("reloads").copy().withStyle(ChatFormatting.YELLOW) : Component.empty();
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

    /** Where the cache is and what F3 shows are nobody's preset, and what another mod or this version has locked stays as it is. */
    private boolean inPresets(Option<?> option) {
        return option != cacheDirectory && option != extendedDebug && option != textureView && option != vramBudget && option != vramBudgetAuto
                && !option.broken() && (animationMod == null || !sections.get(1).options.contains(option));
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
            /*Tessera.applySettingsChange(before, Config.ReloadSensitiveSnapshot.capture());*/
        }
        leave();
    }

    private void leave() {
        TesseraCompat.setScreen(this.parent);
    }

    /** One section, or after the last the problems, the credits and a notice, without going through its button (self-test screenshots). */
    public Screen sectionScreen(int index) {
        AboutScreen about = new AboutScreen(this);
        return index < sections.size() ? new SectionScreen(sections.get(index)) : index == sections.size() ? new ProblemsScreen(this)
                : index == sections.size() + 1 ? about : new NoticeScreen(about, "Tessera", Notices.license(), Links.file("LICENSE"), Notices.OWN_NAMES);
    }

    private static Component text(String key) {
        return Component.translatable("tessera.configuration." + key);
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
            Component shared = section.options.stream().map(Option::reason).filter(java.util.Objects::nonNull).findFirst().orElse(null);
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
                Component locked = option.reason();
                AbstractWidget control = option.control(this.font, x, y, controlWidth, this::rebuildWidgets, this::refresh);
                Component shown = control.getMessage(); // grey once it is not active
                control.active = locked == null;
                if (option.broken()) {
                    control.setMessage(Component.empty().append(shown).withStyle(ChatFormatting.RED));
                }
                // Why, and on which versions it works, is all there is to say about one that cannot be had; with more, a small window cuts it off.
                control.setTooltip(Tooltip.create(locked == null ? option.tooltip() : option.broken() ? locked
                        : Component.empty().append(Component.empty().append(locked).withStyle(ChatFormatting.GOLD)).append("\n\n").append(option.tooltip())));
                addRenderableWidget(control);
                icon("↶", "undo", x + controlWidth + 2, y, () -> option.locked() == null && option.changed(), option::undo);
                icon("↺", "reset", x + controlWidth + 24, y, () -> option.locked() == null && !option.isDefault(), option::reset);
                y += ROW;
            }
            int half = (WIDTH - 10) / 2;
            if (section.options.contains(cacheDirectory)) {
                addRenderableWidget(Button.builder(text("openCache"), button -> AtlasCompressionDriver.cache().openFolder())
                        .bounds(x, y, half, 20)
                        .tooltip(Tooltip.create(text("openCache.tooltip")))
                        .build());
                addRenderableWidget(Button.builder(Component.translatable("tessera.configuration.clearCache",
                                String.format("%.1f", AtlasCompressionDriver.cache().sizeBytes() / 1048576.0)),
                                button -> { AtlasCompressionDriver.cache().prune(0); rebuildWidgets(); })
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

        /** A value changed that locks nothing: only which buttons have something to do. */
        private void refresh() {
            refreshers.forEach(Runnable::run);
        }

        private void icon(String symbol, String key, int x, int y, java.util.function.BooleanSupplier active, Runnable action) {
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

    // ---- one option ----

    /** Why an option cannot be changed as things are, and what it counts as meanwhile, whatever it says. */
    private record Lock(Component reason, boolean on, Kind kind) {

        enum Kind {
            AS_THINGS_ARE, VERSION, FAILED
        }

        static Lock on(Component reason) {
            return new Lock(reason, true, Kind.AS_THINGS_ARE);
        }

        static Lock off(Component reason) {
            return new Lock(reason, false, Kind.AS_THINGS_ARE);
        }

        /** Null where the feature works; elsewhere, on which versions it does. */
        static Lock version(GameVersions.Feature feature) {
            return feature.worksHere() ? null : new Lock(Component.empty()
                    .append(line("incompatible", GameVersions.running(), ChatFormatting.RED)).append("\n")
                    .append(line("compatible", feature.worksOn(), ChatFormatting.GREEN)).append("\n")
                    .append(line("excluded", feature.doesNotWorkOn(), ChatFormatting.RED)), false, Kind.VERSION);
        }

        static Lock failed(Health.Failure failure) {
            return new Lock(Component.empty()
                    .append(Component.translatable("tessera.configuration.failed", ProblemsScreen.module(failure)).withStyle(ChatFormatting.RED)).append("\n")
                    .append(ProblemsScreen.why(failure).copy().withStyle(ChatFormatting.GRAY)).append("\n")
                    .append(text("failed.fix").copy().withStyle(ChatFormatting.GOLD)), false, Kind.FAILED);
        }

        private static Component line(String key, String versions, ChatFormatting colour) {
            return Component.translatable("tessera.configuration.version." + key, versions).withStyle(colour);
        }
    }

    /** The edited value of a setting: what is shown, what it was when the screen opened, and why it is locked, if it is. */
    private abstract static class Option<T> {

        final String key;
        final Setting<T> setting;
        final T original;
        private final Supplier<Lock> lock;
        boolean restarts;
        T value;

        Option(String key, Setting<T> setting, Supplier<Lock> lock) {
            this.key = key;
            this.setting = setting;
            this.lock = lock;
            this.original = Config.stored(setting);
            this.value = original;
        }

        /**
         * @param rebuild after a change that may lock or unlock others
         * @param refresh after any other change
         */
        abstract AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh);

        /** Null when it can be changed. */
        Lock locked() {
            Lock own = lock == null ? null : lock.get();
            if (own != null && own.kind() == Lock.Kind.VERSION) {
                return own;
            }
            Health.Failure failure = Health.failure(setting);
            return failure != null ? Lock.failed(failure) : own;
        }

        Component reason() {
            Lock locked = locked();
            return locked == null ? null : locked.reason();
        }

        /** Whether it cannot be had, in this version of Minecraft or because it failed. */
        boolean broken() {
            Lock locked = locked();
            return locked != null && locked.kind() != Lock.Kind.AS_THINGS_ARE;
        }

        boolean changed() {
            return !value.equals(original);
        }

        boolean isDefault() {
            return value.equals(setting.getDefault());
        }

        void undo() {
            value = original;
        }

        void reset() {
            value = setting.getDefault();
        }

        @SuppressWarnings("unchecked")
        void take(Object preset) {
            value = (T) preset;
        }

        /** Without saving; whether there was anything to change. */
        boolean commit() {
            if (value.equals(setting.get())) {
                return false;
            }
            setting.set(value);
            return true;
        }

        Component label() {
            return changed() && !broken() ? Component.empty().append(text(key)).withStyle(ChatFormatting.YELLOW) : text(key);
        }

        Component tooltip() {
            return text(key + ".tooltip");
        }
    }

    private static final class BoolOption extends Option<Boolean> {

        /** The setting says what is off; the screen, what is on. */
        private final boolean inverted;

        BoolOption(String key, Setting<Boolean> setting, boolean inverted, Supplier<Lock> lock) {
            super(key, setting, lock);
            this.inverted = inverted;
        }

        BoolOption restarts() {
            restarts = true;
            return this;
        }

        @Override
        Component label() {
            return inverted ? Component.empty().append(text(key + ".on")).withStyle(changed() ? ChatFormatting.YELLOW : ChatFormatting.WHITE) : super.label();
        }

        @Override
        Component tooltip() {
            return inverted ? text(key + ".on.tooltip") : super.tooltip();
        }

        @Override
        AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh) {
            Lock locked = locked();
            return CycleButton.onOffBuilder(locked == null ? value != inverted : locked.on()).create(x, y, width, 20, label(), (button, on) -> {
                value = on != inverted;
                rebuild.run();
            });
        }
    }

    /** A button that goes through an enum's constants. */
    private static final class EnumOption<E extends Enum<E>> extends Option<E> {

        EnumOption(String key, Setting<E> setting, Supplier<Lock> lock) {
            super(key, setting, lock);
        }

        private static String name(Enum<?> constant) {
            return constant.name().toLowerCase(java.util.Locale.ROOT);
        }

        @Override
        Component tooltip() {
            return Component.empty().append(text(key + "." + name(value) + ".tooltip")).append("\n\n").append(super.tooltip());
        }

        @Override
        AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh) {
            E shown = locked() == null ? value : setting.getDefault();
            return Button.builder(Component.translatable("options.generic_value", label(), text(key + "." + name(shown))), button -> {
                        E[] all = value.getDeclaringClass().getEnumConstants();
                        value = all[(value.ordinal() + 1) % all.length];
                        rebuild.run();
                    })
                    .bounds(x, y, width, 20)
                    .build();
        }
    }

    /** A slider over a list of values, labelled "name: value", with a word after the value where it helps. */
    private static final class IntOption extends Option<Integer> {

        private final List<Integer> values;
        private final java.util.function.Function<Integer, Component> after;

        IntOption(String key, Setting<Integer> setting, int min, int max, int step, Supplier<Lock> lock,
                  java.util.function.Function<Integer, Component> after) {
            this(key, setting, java.util.stream.IntStream.rangeClosed(0, (max - min) / step).mapToObj(i -> min + i * step).toList(), lock, after);
        }

        IntOption(String key, Setting<Integer> setting, List<Integer> values, Supplier<Lock> lock,
                  java.util.function.Function<Integer, Component> after) {
            super(key, setting, lock);
            this.values = values;
            this.after = after;
        }

        /** Where on the slider the value is; one between two of them, which only the file can set, at the lower one. */
        private int index() {
            int index = 0;
            while (index + 1 < values.size() && values.get(index + 1) <= value) {
                index++;
            }
            return index;
        }

        @Override
        AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh) {
            return new AbstractSliderButton(x, y, width, 20, Component.empty(), (double) index() / (values.size() - 1)) {
                {
                    updateMessage();
                }

                @Override
                protected void updateMessage() {
                    Component word = after.apply(IntOption.this.value);
                    Component shown = Component.literal(Integer.toString(IntOption.this.value));
                    setMessage(Component.translatable("options.generic_value", label(),
                            word == null ? shown : Component.empty().append(shown).append(" ").append(word)));
                }

                @Override
                protected void applyValue() {
                    IntOption.this.value = values.get((int) Math.round(this.value * (values.size() - 1)));
                    refresh.run();
                }
            };
        }
    }

    private static final class TextOption extends Option<String> {

        TextOption(String key, Setting<String> setting) {
            super(key, setting, null);
        }

        @Override
        AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh) {
            EditBox box = new EditBox(font, x, y, width, 20, text(key));
            box.setMaxLength(128);
            box.setValue(value);
            // An empty name would put the cache in the game directory itself.
            box.setResponder(v -> {
                value = v.isBlank() ? setting.getDefault() : v.trim();
                refresh.run();
            });
            return box;
        }
    }
}
