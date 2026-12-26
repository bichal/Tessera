//? if <=1.21.10 {
package net.bichal.mods.tessera.client;

import com.google.common.collect.ImmutableList;
//? if <1.21 {
/*import me.jellysquid.mods.sodium.client.gui.options.OptionFlag;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpact;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.Control;
import me.jellysquid.mods.sodium.client.gui.options.control.CyclingControl;
import me.jellysquid.mods.sodium.client.gui.options.control.SliderControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
*///?} else {
import net.caffeinemc.mods.sodium.client.gui.options.OptionFlag;
import net.caffeinemc.mods.sodium.client.gui.options.OptionGroup;
import net.caffeinemc.mods.sodium.client.gui.options.OptionImpact;
import net.caffeinemc.mods.sodium.client.gui.options.OptionPage;
import net.caffeinemc.mods.sodium.client.gui.options.control.Control;
import net.caffeinemc.mods.sodium.client.gui.options.control.CyclingControl;
import net.caffeinemc.mods.sodium.client.gui.options.control.SliderControl;
import net.caffeinemc.mods.sodium.client.gui.options.control.TickBoxControl;
import net.caffeinemc.mods.sodium.client.gui.options.storage.OptionStorage;
//?}
import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/**
 * Tessera's settings within Sodium 0.5 – 0.7 and Embeddium 0.3, which predate Sodium 0.8's config API:
 *
 * <ul>
 *   <li>Under Embeddium 0.3 (scrollable left sidebar grouped by mod id): one page per section plus "Presets and More",
 *       grouped under Tessera just like {@link SodiumPages}.</li>
 *   <li>Under Reese's Sodium Options (scrollable page and search, flat tab bar): one "Tessera" tab with all groups.</li>
 *   <li>Under vanilla Sodium 0.5 – 0.7 (single-row tab bar, non-scrolling page): one "Tessera" tab with a section
 *       selector at the top so every section fits on screen while Apply and Undo cover all sections together.</li>
 * </ul>
 */
public final class LegacySodiumPages {

    private static final Component OPEN_LABEL = text("open");

    private LegacySodiumPages() {
    }

    public static void addPages(Screen screen, List<OptionPage> pages, Runnable rebuild) {
        try {
            Options options = new Options();
            Storage storage = new Storage();
            if (TesseraCompat.hasClass("org.embeddedt.embeddium.gui.EmbeddiumVideoOptionsScreen")) {
                addEmbeddiumPages(pages, options, storage);
            } else if (TesseraCompat.hasClass("me.flashyreese.mods.reeses_sodium_options.client.gui.SodiumVideoOptionsScreen")) {
                addScrollablePage(pages, options, storage);
            } else {
                addSectionedPage(screen, pages, options, storage, rebuild);
            }
        } catch (LinkageError | RuntimeException e) {
            LoggerFactory.getLogger("Tessera").warn("This version of Sodium cannot show Tessera's settings", e);
        }
    }

    private static void addEmbeddiumPages(List<OptionPage> pages, Options options, Storage storage) {
        for (Options.Section section : options.sections) {
            ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
            for (Options.Group group : section.groups()) {
                groups.add(buildGroup(group, options, storage));
            }
            pages.add(embeddiumPage(section.key(), text(section.key()), groups.build()));
        }
        OptionGroup more = OptionGroup.createBuilder()
                .add(openOwnScreenOption(text("ownScreen"), text("ownScreen.tooltip"), options, storage))
                .build();
        pages.add(embeddiumPage("own_screen", text("ownScreen"), ImmutableList.of(more)));
    }

    private static void addScrollablePage(List<OptionPage> pages, Options options, Storage storage) {
        ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
        groups.add(OptionGroup.createBuilder()
                .add(openOwnScreenOption(text("ownScreen"), text("ownScreen.tooltip"), options, storage))
                .build());
        for (Options.Section section : options.sections) {
            for (Options.Group group : section.groups()) {
                groups.add(buildGroup(group, options, storage));
            }
        }
        pages.add(new OptionPage(Component.literal("Tessera"), groups.build()));
    }

    private static void addSectionedPage(Screen screen, List<OptionPage> pages, Options options, Storage storage, Runnable rebuild) {
        List<ImmutableList<OptionGroup>> bySection = new ArrayList<>(options.sections.size());
        ImmutableList.Builder<SodiumOption<?>> allOptions = ImmutableList.builder();
        for (Options.Section section : options.sections) {
            ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
            for (Options.Group group : section.groups()) {
                OptionGroup.Builder built = OptionGroup.createBuilder();
                for (Option<?> option : group.options()) {
                    SodiumOption<?> adapted = adapt(option, options, storage);
                    built.add(adapted);
                    allOptions.add(adapted);
                }
                groups.add(built.build());
            }
            bySection.add(groups.build());
        }
        pages.add(new SectionedPage(screen, options, storage, bySection, allOptions.build(), rebuild));
    }

    private static OptionGroup buildGroup(Options.Group group, Options options, Storage storage) {
        OptionGroup.Builder built = OptionGroup.createBuilder();
        for (Option<?> option : group.options()) {
            built.add(adapt(option, options, storage));
        }
        return built.build();
    }

    private static SodiumOption<?> adapt(Option<?> option, Options options, Storage storage) {
        if (option instanceof Option.Bool bool) {
            return new ValueOption<>(bool, storage,
                    () -> bool.value != bool.inverted,
                    on -> bool.value = on != bool.inverted,
                    TickBoxControl::new);
        }
        if (option instanceof Option.Number number) {
            return new ValueOption<>(number, storage,
                    () -> number.index(number.value),
                    index -> number.value = number.values.get(index),
                    self -> new SliderControl(self, 0, number.values.size() - 1, 1,
                            index -> number.shown(number.values.get(index))));
        }
        if (option instanceof Option.Choice<?> choice) {
            return adaptChoice(choice, storage);
        }
        return openOwnScreenOption(option.name(), option.tooltip(), options, storage);
    }

    private static <E extends Enum<E>> SodiumOption<E> adaptChoice(Option.Choice<E> choice, Storage storage) {
        Class<E> type = choice.setting.getDefault().getDeclaringClass();
        E[] constants = type.getEnumConstants();
        Component[] names = new Component[constants.length];
        for (int i = 0; i < constants.length; i++) {
            names[i] = choice.nameOf(constants[i]);
        }
        return new ValueOption<>(choice, storage,
                () -> choice.value,
                chosen -> choice.value = chosen,
                self -> new CyclingControl<>(self, type, names));
    }

    private static SodiumOption<Action> openOwnScreenOption(Component name, Component tooltip, Options options, Storage storage) {
        return new ActionOption(name, tooltip, storage, () -> openOwnScreen(options));
    }

    private static void openOwnScreen(Options options) {
        Screen current = Minecraft.getInstance().screen;
        TesseraCompat.setScreen(new TesseraConfigScreen(current, () -> {
            if (options.all().stream().noneMatch(Option::changed)) {
                options.all().forEach(Option::reload);
            }
        }));
    }

    /** Uses Embeddium 0.3's 3-arg constructor with mod id {@code "tessera"} so pages group under Tessera in its sidebar. */
    private static OptionPage embeddiumPage(String key, Component name, ImmutableList<OptionGroup> groups) {
        try {
            Class<?> idClass = Class.forName("org.embeddedt.embeddium.client.gui.options.OptionIdentifier");
            Object id = idClass.getMethod("create", String.class, String.class).invoke(null, Tessera.MOD_ID, key);
            return OptionPage.class.getConstructor(idClass, Component.class, ImmutableList.class)
                    .newInstance(id, name, groups);
        } catch (ReflectiveOperationException e) {
            return new OptionPage(name, groups);
        }
    }

    /** Single-element enum for button-like options using Sodium's native {@link CyclingControl}. */
    private enum Action {
        OPEN
    }

    /** Matches {@link Options#sections} in order; kept in sync by {@code OptionTextsTest}. */
    enum SectionChoice {
        COMPRESSION, ANIMATIONS, QUALITY, FILTERING, SURFACES, MEMORY, GPU, CACHE_AND_DEBUG
    }

    /** Shared storage: Sodium calls {@link #save()} once per Apply, however many options changed. */
    private static final class Storage implements OptionStorage<Void> {
        //? if fabric
        /*private Config.Loaded before;*/

        void beforeCommit() {
            //? if fabric
            /*if (before == null) before = Config.Loaded.capture();*/
        }

        @Override
        public Void getData() {
            return null;
        }

        @Override
        public void save() {
            Config.save();
            //? if fabric {
            /*if (before != null) {
                Tessera.applySettingsChange(before, Config.Loaded.capture());
                before = null;
            }
            *///?}
        }
    }

    /** Base type implementing Sodium's {@code Option<T>} without colliding with Tessera's {@link Option}. */
    private interface SodiumOption<T> extends
            //? if <1.21 {
            /*me.jellysquid.mods.sodium.client.gui.options.Option<T>
            *///?} else {
            net.caffeinemc.mods.sodium.client.gui.options.Option<T>
            //?}
    {
    }

    /** Live adapter around a Tessera {@link Option}: availability and tooltip update as dependent options change. */
    private static final class ValueOption<T> implements SodiumOption<T> {
        private final Option<?> option;
        private final Storage storage;
        private final Supplier<T> getter;
        private final Consumer<T> setter;
        private final Control<T> control;
        private final Collection<OptionFlag> flags;

        ValueOption(Option<?> option, Storage storage, Supplier<T> getter, Consumer<T> setter,
                    Function<SodiumOption<T>, Control<T>> controlFactory) {
            this.option = option;
            this.storage = storage;
            this.getter = getter;
            this.setter = setter;
            this.control = controlFactory.apply(this);
            this.flags = option.restarts ? List.of(OptionFlag.REQUIRES_GAME_RESTART) : List.of();
        }

        @Override
        public Component getName() {
            return option.name();
        }

        @Override
        public Component getTooltip() {
            Component base = option.tooltip();
            Component reason = option.reason();
            return reason == null ? base : Component.empty()
                    .append(Component.empty().append(reason).withStyle(ChatFormatting.GOLD))
                    .append("\n\n").append(base);
        }

        @Override
        public OptionImpact getImpact() {
            return null;
        }

        @Override
        public Control<T> getControl() {
            return control;
        }

        @Override
        public T getValue() {
            return getter.get();
        }

        @Override
        public void setValue(T value) {
            setter.accept(value);
        }

        @Override
        public void reset() {
            option.undo();
        }

        @Override
        public OptionStorage<?> getStorage() {
            return storage;
        }

        @Override
        public boolean isAvailable() {
            return option.reason() == null;
        }

        @Override
        public boolean hasChanged() {
            return option.changed();
        }

        @Override
        public void applyChanges() {
            storage.beforeCommit();
            option.commit();
            option.markApplied();
        }

        @Override
        public Collection<OptionFlag> getFlags() {
            return flags;
        }
    }

    /** Action row (opens Tessera's own screen) built on {@link CyclingControl} so it never overrides versioned input methods. */
    private static final class ActionOption implements SodiumOption<Action> {
        private final Component name;
        private final Component tooltip;
        private final Storage storage;
        private final Runnable onClick;
        private final Control<Action> control;

        ActionOption(Component name, Component tooltip, Storage storage, Runnable onClick) {
            this.name = name;
            this.tooltip = tooltip;
            this.storage = storage;
            this.onClick = onClick;
            this.control = new CyclingControl<>(this, Action.class, new Component[]{OPEN_LABEL});
        }

        @Override
        public Component getName() {
            return name;
        }

        @Override
        public Component getTooltip() {
            return tooltip;
        }

        @Override
        public OptionImpact getImpact() {
            return null;
        }

        @Override
        public Control<Action> getControl() {
            return control;
        }

        @Override
        public Action getValue() {
            return Action.OPEN;
        }

        @Override
        public void setValue(Action value) {
            onClick.run();
        }

        @Override
        public void reset() {
        }

        @Override
        public OptionStorage<?> getStorage() {
            return storage;
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public boolean hasChanged() {
            return false;
        }

        @Override
        public void applyChanges() {
        }

        @Override
        public Collection<OptionFlag> getFlags() {
            return List.of();
        }
    }

    /**
     * One tab for vanilla {@code SodiumOptionsGUI}: {@link #getGroups()} returns only the active section so the
     * non-scrolling page never clips, while {@link #getOptions()} returns all sections so Apply and Undo cover all edits.
     */
    private static final class SectionedPage extends OptionPage {
        private final List<ImmutableList<OptionGroup>> bySection;
        private final ImmutableList<
                //? if <1.21 {
                /*me.jellysquid.mods.sodium.client.gui.options.Option<?>
                *///?} else {
                net.caffeinemc.mods.sodium.client.gui.options.Option<?>
                //?}
                > allOptions;
        private final OptionGroup header;
        private SectionChoice active = SectionChoice.COMPRESSION;

        SectionedPage(Screen screen, Options options, Storage storage, List<ImmutableList<OptionGroup>> bySection,
                      ImmutableList<SodiumOption<?>> allOptions, Runnable rebuild) {
            super(Component.literal("Tessera"), ImmutableList.of());
            this.bySection = bySection;
            this.allOptions = ImmutableList.copyOf(allOptions);
            SectionChoice[] choices = SectionChoice.values();
            Component[] names = new Component[choices.length];
            for (int i = 0; i < choices.length; i++) {
                names[i] = text(options.sections.get(i).key());
            }
            SodiumOption<SectionChoice> switcher = new SodiumOption<>() {
                private final Control<SectionChoice> control = new CyclingControl<>(this, SectionChoice.class, names);

                @Override
                public Component getName() {
                    return text("section");
                }

                @Override
                public Component getTooltip() {
                    return text(options.sections.get(active.ordinal()).key() + ".tooltip");
                }

                @Override
                public OptionImpact getImpact() {
                    return null;
                }

                @Override
                public Control<SectionChoice> getControl() {
                    return control;
                }

                @Override
                public SectionChoice getValue() {
                    return active;
                }

                @Override
                public void setValue(SectionChoice value) {
                    if (active != value) {
                        active = value;
                        Minecraft.getInstance().execute(() -> {
                            if (Minecraft.getInstance().screen == screen) {
                                rebuild.run();
                            }
                        });
                    }
                }

                @Override
                public void reset() {
                }

                @Override
                public OptionStorage<?> getStorage() {
                    return storage;
                }

                @Override
                public boolean isAvailable() {
                    return true;
                }

                @Override
                public boolean hasChanged() {
                    return false;
                }

                @Override
                public void applyChanges() {
                }

                @Override
                public Collection<OptionFlag> getFlags() {
                    return List.of();
                }
            };
            this.header = OptionGroup.createBuilder()
                    .add(switcher)
                    .add(openOwnScreenOption(text("ownScreen"), text("ownScreen.tooltip"), options, storage))
                    .build();
        }

        @Override
        public ImmutableList<OptionGroup> getGroups() {
            ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
            groups.add(header);
            groups.addAll(bySection.get(active.ordinal()));
            return groups.build();
        }

        @Override
        public ImmutableList<
                //? if <1.21 {
                /*me.jellysquid.mods.sodium.client.gui.options.Option<?>
                *///?} else {
                net.caffeinemc.mods.sodium.client.gui.options.Option<?>
                //?}
                > getOptions() {
            return allOptions;
        }
    }
}
//?}
