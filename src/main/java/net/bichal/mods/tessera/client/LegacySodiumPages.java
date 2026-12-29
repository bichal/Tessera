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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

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
        pages.add(embeddiumPage("own_screen", text("ownScreen"), ImmutableList.of(ownScreen(options, storage))));
    }

    private static void addScrollablePage(List<OptionPage> pages, Options options, Storage storage) {
        ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
        groups.add(ownScreen(options, storage));
        for (Options.Section section : options.sections) {
            for (Options.Group group : section.groups()) {
                groups.add(buildGroup(group, options, storage));
            }
        }
        pages.add(new OptionPage(Component.literal("Tessera"), groups.build()));
    }

    private static void addSectionedPage(Screen screen, List<OptionPage> pages, Options options, Storage storage, Runnable rebuild) {
        List<ImmutableList<OptionGroup>> bySection = new ArrayList<>(options.sections.size());
        for (Options.Section section : options.sections) {
            bySection.add(section.groups().stream().map(group -> buildGroup(group, options, storage)).collect(ImmutableList.toImmutableList()));
        }
        pages.add(new SectionedPage(screen, options, storage, bySection, rebuild));
    }

    private static OptionGroup buildGroup(Options.Group group, Options options, Storage storage) {
        OptionGroup.Builder built = OptionGroup.createBuilder();
        group.options().forEach(option -> built.add(new Row<>(OptionRow.of(option, options), storage)));
        return built.build();
    }

    private static OptionGroup ownScreen(Options options, Storage storage) {
        return OptionGroup.createBuilder().add(new Row<>(OptionRow.ownScreen(options), storage)).build();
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

    /** Matches {@link Options#sections} in order; kept in sync by {@code OptionTextsTest}. */
    enum SectionChoice {
        COMPRESSION, ANIMATIONS, QUALITY, FILTERING, SURFACES, MEMORY, GPU, CACHE_AND_DEBUG
    }

    /** Asked to save once, however many options have changed. */
    private static final class Storage implements OptionStorage<Void> {
        private final Saving saving = new Saving();

        @Override
        public Void getData() {
            return null;
        }

        @Override
        public void save() {
            saving.save();
        }
    }

    /** An {@link OptionRow} as Sodium asks for it. */
    private static final class Row<T> implements
            //? if <1.21 {
            /*me.jellysquid.mods.sodium.client.gui.options.Option<T>
            *///?} else {
            net.caffeinemc.mods.sodium.client.gui.options.Option<T>
            //?}
    {
        private final OptionRow<T> row;
        private final Storage storage;
        private final Control<T> control;

        Row(OptionRow<T> row, Storage storage) {
            this.row = row;
            this.storage = storage;
            this.control = control();
        }

        @SuppressWarnings({"unchecked", "rawtypes"}) // the kind of row says what T is
        private Control<T> control() {
            if (row instanceof OptionRow.Slider slider) {
                return (Control<T>) new SliderControl((Row<Integer>) this, 0, slider.last, 1, slider.shown::apply);
            }
            return row.names == null ? (Control<T>) new TickBoxControl((Row<Boolean>) this) : new CyclingControl(this, (Class) row.type, row.names);
        }

        @Override
        public Component getName() {
            return row.name();
        }

        @Override
        public Component getTooltip() {
            return row.tooltip();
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
            return row.value();
        }

        @Override
        public void setValue(T value) {
            row.set(value);
        }

        @Override
        public void reset() {
            row.undo();
        }

        @Override
        public OptionStorage<?> getStorage() {
            return storage;
        }

        @Override
        public boolean isAvailable() {
            return row.available();
        }

        @Override
        public boolean hasChanged() {
            return row.changed();
        }

        @Override
        public void applyChanges() {
            row.apply(storage.saving);
        }

        @Override
        public Collection<OptionFlag> getFlags() {
            return row.restarts() ? List.of(OptionFlag.REQUIRES_GAME_RESTART) : List.of();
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

        SectionedPage(Screen screen, Options options, Storage storage, List<ImmutableList<OptionGroup>> bySection, Runnable rebuild) {
            super(Component.literal("Tessera"), ImmutableList.of());
            this.bySection = bySection;
            this.allOptions = bySection.stream().flatMap(List::stream).flatMap(group -> group.getOptions().stream()).collect(ImmutableList.toImmutableList());
            SectionChoice[] choices = SectionChoice.values();
            Component[] names = new Component[choices.length];
            for (int i = 0; i < choices.length; i++) {
                names[i] = text(options.sections.get(i).key());
            }
            OptionRow<SectionChoice> switcher = OptionRow.action("section", SectionChoice.class, names, text("section"),
                    () -> text(options.sections.get(active.ordinal()).key() + ".tooltip"), () -> active, chosen -> {
                        if (active != chosen) {
                            active = chosen;
                            Minecraft.getInstance().execute(() -> {
                                if (Minecraft.getInstance().screen == screen) {
                                    rebuild.run();
                                }
                            });
                        }
                    });
            this.header = OptionGroup.createBuilder()
                    .add(new Row<>(switcher, storage))
                    .add(new Row<>(OptionRow.ownScreen(options), storage))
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
