//? if neoforge && =1.21.1 {
package net.bichal.mods.tessera.client;

import com.google.common.collect.ImmutableList;
import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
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
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/**
 * Tessera's settings within Embeddium 1.0 on NeoForge 1.21.1 – 1.21.4: one page per section plus "Presets and More",
 * grouped under Tessera in Embeddium's sidebar via {@link OptionGUIConstructionEvent}. Only loaded when Embeddium 1.0
 * is present.
 */
public final class EmbeddiumPages {

    private static final Component OPEN_LABEL = text("open");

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
                    OptionGroup.Builder built = OptionGroup.createBuilder();
                    for (Option<?> option : group.options()) {
                        built.add(adapt(option, options, storage));
                    }
                    groups.add(built.build());
                }
                event.addPage(new OptionPage(OptionIdentifier.create(Tessera.MOD_ID, section.key()),
                        text(section.key()), groups.build()));
            }
            OptionGroup more = OptionGroup.createBuilder()
                    .add(openOwnScreenOption("own_screen", text("ownScreen"), text("ownScreen.tooltip"), options, storage))
                    .build();
            event.addPage(new OptionPage(OptionIdentifier.create(Tessera.MOD_ID, "own_screen"),
                    text("ownScreen"), ImmutableList.of(more)));
        } catch (LinkageError | RuntimeException e) {
            LoggerFactory.getLogger("Tessera").warn("This version of Embeddium cannot show Tessera's settings", e);
        }
    }

    private static EmbeddiumOption<?> adapt(Option<?> option, Options options, Storage storage) {
        if (option instanceof Option.Bool bool) {
            return new ValueOption<>(bool, Boolean.class, storage,
                    () -> bool.value != bool.inverted,
                    on -> bool.value = on != bool.inverted,
                    TickBoxControl::new);
        }
        if (option instanceof Option.Number number) {
            return new ValueOption<>(number, Integer.class, storage,
                    () -> number.index(number.value),
                    index -> number.value = number.values.get(index),
                    self -> new SliderControl(self, 0, number.values.size() - 1, 1,
                            index -> number.shown(number.values.get(index))));
        }
        if (option instanceof Option.Choice<?> choice) {
            return adaptChoice(choice, storage);
        }
        return openOwnScreenOption(path(option.key), option.name(), option.tooltip(), options, storage);
    }

    private static <E extends Enum<E>> EmbeddiumOption<E> adaptChoice(Option.Choice<E> choice, Storage storage) {
        Class<E> type = choice.setting.getDefault().getDeclaringClass();
        E[] constants = type.getEnumConstants();
        Component[] names = new Component[constants.length];
        for (int i = 0; i < constants.length; i++) {
            names[i] = choice.nameOf(constants[i]);
        }
        return new ValueOption<>(choice, type, storage,
                () -> choice.value,
                chosen -> choice.value = chosen,
                self -> new CyclingControl<>(self, type, names));
    }

    private static EmbeddiumOption<Action> openOwnScreenOption(String key, Component name, Component tooltip,
                                                               Options options, Storage storage) {
        return new ActionOption(key, name, tooltip, storage, () -> {
            Screen current = Minecraft.getInstance().screen;
            TesseraCompat.setScreen(new TesseraConfigScreen(current, () -> {
                if (options.all().stream().noneMatch(Option::changed)) {
                    options.all().forEach(Option::reload);
                }
            }));
        });
    }

    private static String path(String key) {
        return key.replaceAll("([A-Z]+)", "_$1").toLowerCase(Locale.ROOT);
    }

    private enum Action {
        OPEN
    }

    private static final class Storage implements OptionStorage<Void> {
        @Override
        public Void getData() {
            return null;
        }

        @Override
        public void save() {
            Config.save();
        }
    }

    private interface EmbeddiumOption<T> extends org.embeddedt.embeddium.api.options.structure.Option<T> {
    }

    private static final class ValueOption<T> implements EmbeddiumOption<T> {
        private final OptionIdentifier<T> id;
        private final Option<?> option;
        private final Storage storage;
        private final Supplier<T> getter;
        private final Consumer<T> setter;
        private final Control<T> control;
        private final Collection<OptionFlag> flags;

        ValueOption(Option<?> option, Class<T> type, Storage storage, Supplier<T> getter, Consumer<T> setter,
                    Function<EmbeddiumOption<T>, Control<T>> controlFactory) {
            this.id = OptionIdentifier.create(Tessera.MOD_ID, path(option.key), type);
            this.option = option;
            this.storage = storage;
            this.getter = getter;
            this.setter = setter;
            this.control = controlFactory.apply(this);
            this.flags = option.restarts ? List.of(OptionFlag.REQUIRES_GAME_RESTART) : List.of();
        }

        @Override
        public OptionIdentifier<T> getId() {
            return id;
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
            option.commit();
            option.markApplied();
        }

        @Override
        public Collection<OptionFlag> getFlags() {
            return flags;
        }
    }

    private static final class ActionOption implements EmbeddiumOption<Action> {
        private final OptionIdentifier<Action> id;
        private final Component name;
        private final Component tooltip;
        private final Storage storage;
        private final Runnable onClick;
        private final Control<Action> control;

        ActionOption(String key, Component name, Component tooltip, Storage storage, Runnable onClick) {
            this.id = OptionIdentifier.create(Tessera.MOD_ID, key, Action.class);
            this.name = name;
            this.tooltip = tooltip;
            this.storage = storage;
            this.onClick = onClick;
            this.control = new CyclingControl<>(this, Action.class, new Component[]{OPEN_LABEL});
        }

        @Override
        public OptionIdentifier<Action> getId() {
            return id;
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
}
//?}
