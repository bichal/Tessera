package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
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
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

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

    private final Screen parent;
    private final Runnable afterSaving;
    private final Options options = new Options();
    /** On disk, or -1 to look: the page is built again with every change. */
    private long cacheBytes = -1;
    //? if fabric
    /*private final Config.Loaded before = Config.Loaded.capture();*/

    public TesseraConfigScreen(Screen parent) {
        this(parent, () -> { });
    }

    /** @param afterSaving runs when changes have been saved, before {@code parent} is shown again */
    TesseraConfigScreen(Screen parent, Runnable afterSaving) {
        super(text("title"));
        this.parent = parent;
        this.afterSaving = afterSaving;
    }

    private long cacheBytes() {
        return cacheBytes >= 0 ? cacheBytes : (cacheBytes = AtlasChains.cache().sizeBytes());
    }

    public void usePreset(String name) {
        options.usePreset(name);
    }

    // ---- the first screen ----

    @Override
    protected void init() {
        int x = this.width / 2 - WIDTH / 2, half = (WIDTH - 10) / 2;
        int rows = options.sections.size() / 2 + 1; // the links and credits come after them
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
        String preset = options.preset();
        addRenderableWidget(Button.builder(Component.translatable("options.generic_value", text("preset"), text("preset." + preset)),
                        button -> { options.nextPreset(preset); rebuildWidgets(); })
                .bounds(x, y, WIDTH, 20)
                .tooltip(Tooltip.create(text("preset." + preset + ".tooltip")))
                .build());
        y += ROW + 6;
        for (int i = 0; i < options.sections.size(); i++) {
            Options.Section section = options.sections.get(i);
            boolean broken = section.options().stream().allMatch(Option::broken); // nothing in it could be changed
            Component label = broken ? text(section.key()).withStyle(ChatFormatting.RED)
                    : section.options().stream().anyMatch(Option::changed)
                    ? text(section.key()).append(" *").withStyle(ChatFormatting.YELLOW) : text(section.key());
            Button open = Button.builder(label, button -> TesseraCompat.setScreen(new SectionScreen(section)))
                    .bounds(x + i % 2 * (half + 10), y + i / 2 * ROW, half, 20)
                    .tooltip(Tooltip.create(broken ? section.options().get(0).reason() : text(section.key() + ".tooltip")))
                    .build();
            open.active = !broken;
            addRenderableWidget(open);
        }
        addRenderableWidget(Button.builder(text("about"), button -> TesseraCompat.setScreen(new AboutScreen(this)))
                .bounds(x + options.sections.size() % 2 * (half + 10), y + options.sections.size() / 2 * ROW, half, 20)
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
        List<Option<?>> changed = options.all().stream().<Option<?>>map(option -> option).filter(Option::changed).toList();
        if (changed.stream().anyMatch(option -> option.restarts)) {
            return text("needsRestart").withStyle(ChatFormatting.GOLD);
        }
        return changed.stream().anyMatch(option -> option.setting.reloads())
                ? text("reloads").withStyle(ChatFormatting.YELLOW) : Component.empty();
    }

    @Override
    public void onClose() {
        boolean changed = false;
        for (Option<?> option : options.all()) {
            changed |= option.commit();
        }
        if (changed) {
            Config.save();
            //? if fabric
            /*Tessera.applySettingsChange(before, Config.Loaded.capture());*/
            afterSaving.run();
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
        options.sections.forEach(section -> screens.add(new SectionScreen(section)));
        screens.addAll(List.of(new ProblemsScreen(this), about,
                new NoticeScreen(about, "Tessera", Notices.license(), Links.file("LICENSE"), Notices.OWN_NAMES)));
        return screens;
    }

    static MutableComponent text(String key, Object... values) {
        return Component.translatable("tessera.configuration." + key, values);
    }

    // ---- the screen of one section ----

    private final class SectionScreen extends Screen {

        private final Options.Section section;
        private final List<Runnable> refreshers = new ArrayList<>();

        SectionScreen(Options.Section section) {
            super(text(section.key()));
            this.section = section;
        }

        @Override
        protected void init() {
            int x = this.width / 2 - WIDTH / 2, controlWidth = WIDTH - 2 * 22;
            // The one reason all its locked options share is said once, above them.
            Component shared = section.options().stream().map(Option::reason).filter(Objects::nonNull).findFirst().orElse(null);
            boolean above = shared != null && section.options().stream().allMatch(option -> shared.equals(option.reason()));
            MultiLineTextWidget notice = above ? new MultiLineTextWidget(
                    Component.empty().append(shared).withStyle(ChatFormatting.GOLD), this.font).setMaxWidth(WIDTH).setCentered(true) : null;
            int noticeHeight = notice == null ? 0 : notice.getHeight() + 6;
            int rows = section.options().size() + (section.options().contains(options.cacheDirectory) ? 1 : 0);
            int y = Math.max(8, (this.height - (rows + 2) * ROW - 28 - noticeHeight) / 2);
            addRenderableWidget(new StringWidget(x, y, WIDTH, 9, this.title, this.font));
            y += 16;
            if (notice != null) {
                notice.setPosition(this.width / 2 - notice.getWidth() / 2, y);
                addRenderableWidget(notice);
                y += noticeHeight;
            }
            refreshers.clear();
            for (Option<?> option : section.options()) {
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
            if (section.options().contains(options.cacheDirectory)) {
                addRenderableWidget(Button.builder(text("openCache"), button -> AtlasChains.cache().openFolder())
                        .bounds(x, y, half, 20)
                        .tooltip(Tooltip.create(text("openCache.tooltip")))
                        .build());
                addRenderableWidget(Button.builder(text("clearCache",
                                String.format("%.1f", cacheBytes() / 1048576.0)),
                                button -> { AtlasChains.cache().prune(0); cacheBytes = -1; rebuildWidgets(); })
                        .bounds(x + half + 10, y, half, 20)
                        .tooltip(Tooltip.create(text("clearCache.tooltip")))
                        .build());
                y += ROW;
            }
            y += 6;
            Button resetAll = Button.builder(text("resetAll"), button -> {
                        // In order: compression back on unlocks the rest of its section.
                        section.options().stream().filter(option -> option.locked() == null).forEach(Option::reset);
                        rebuildWidgets();
                    })
                    .bounds(x, y, half, 20)
                    .build();
            refreshers.add(() -> resetAll.active = section.options().stream().anyMatch(option -> option.locked() == null && !option.isDefault()));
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
