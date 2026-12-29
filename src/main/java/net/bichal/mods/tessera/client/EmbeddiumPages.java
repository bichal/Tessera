//? if neoforge && =1.21.1 {
package net.bichal.mods.tessera.client;

import com.google.common.collect.ImmutableList;
import net.bichal.mods.tessera.Tessera;
import net.minecraft.network.chat.Component;
import org.embeddedt.embeddium.api.OptionGUIConstructionEvent;
import org.embeddedt.embeddium.api.options.OptionIdentifier;
import org.embeddedt.embeddium.api.options.control.Control;
import org.embeddedt.embeddium.api.options.control.CyclingControl;
import org.embeddedt.embeddium.api.options.control.SliderControl;
import org.embeddedt.embeddium.api.options.control.TickBoxControl;
import org.embeddedt.embeddium.api.options.structure.OptionFlag;
import org.embeddedt.embeddium.api.options.structure.OptionGroup;
import org.embeddedt.embeddium.api.options.structure.OptionImpact;
import org.embeddedt.embeddium.api.options.structure.OptionPage;
import org.embeddedt.embeddium.api.options.structure.OptionStorage;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.List;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/**
 * Tessera's settings within Embeddium 1.0 on NeoForge 1.21.1 – 1.21.4: one page per section plus "Presets and More",
 * grouped under Tessera in Embeddium's sidebar via {@link OptionGUIConstructionEvent}. Only loaded when Embeddium 1.0
 * is present.
 */
public final class EmbeddiumPages {

    private EmbeddiumPages() {
    }

    public static void register() {
        try {
            OptionGUIConstructionEvent.BUS.addListener(EmbeddiumPages::onConstruct);
        } catch (LinkageError | RuntimeException e) {
            LoggerFactory.getLogger("Tessera").warn("This version of Embeddium cannot show Tessera's settings", e);
        }
    }

    private static void onConstruct(OptionGUIConstructionEvent event) {
        try {
            Options options = new Options();
            Storage storage = new Storage();
            for (Options.Section section : options.sections) {
                ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
                for (Options.Group group : section.groups()) {
                    OptionGroup.Builder built = group(group.key());
                    group.options().forEach(option -> built.add(new Row<>(OptionRow.of(option, options), storage)));
                    groups.add(built.build());
                }
                event.addPage(page(section.key(), text(section.key()), groups.build()));
            }
            event.addPage(page("own_screen", text("ownScreen"),
                    ImmutableList.of(group("own_screen").add(new Row<>(OptionRow.ownScreen(options), storage)).build())));
        } catch (LinkageError | RuntimeException e) {
            LoggerFactory.getLogger("Tessera").warn("This version of Embeddium cannot show Tessera's settings", e);
        }
    }

    /** It takes none without a name, and no two things of the same: some settings are called as their section is. */
    private static OptionGroup.Builder group(String key) {
        return OptionGroup.createBuilder().setId(OptionIdentifier.create(Tessera.MOD_ID, "group_" + key));
    }

    private static OptionPage page(String key, Component name, ImmutableList<OptionGroup> groups) {
        return new OptionPage(OptionIdentifier.create(Tessera.MOD_ID, "page_" + key), name, groups);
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

    /** An {@link OptionRow} as Embeddium asks for it. */
    private static final class Row<T> implements org.embeddedt.embeddium.api.options.structure.Option<T> {
        private final OptionRow<T> row;
        private final Storage storage;
        private final OptionIdentifier<T> id;
        private final Control<T> control;

        Row(OptionRow<T> row, Storage storage) {
            this.row = row;
            this.storage = storage;
            this.id = OptionIdentifier.create(Tessera.MOD_ID, row.id, row.type);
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
        public OptionIdentifier<T> getId() {
            return id;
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
}
//?}
