//? if <=1.21.10 {
package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/**
 * A row of Tessera's in the settings of Sodium up to 0.7 or of Embeddium: what {@link LegacySodiumPages} and {@link EmbeddiumPages}
 * answer when they are asked for it, each in the types of its mod. What is shown follows the {@link Option} as others change.
 *
 * @param <T> what the control works with
 */
class OptionRow<T> {

    /** The only value of a row that is a button. */
    enum Open {
        OPEN
    }

    /** Null for a row without a setting. */
    private final Option<?> option;
    final String id;
    final Class<T> type;
    /** What the values of an enum are called, for a control that goes through them; null for the others. */
    final Component[] names;
    private final Supplier<T> getter;
    private final Consumer<T> setter;

    private OptionRow(Option<?> option, String id, Class<T> type, Component[] names, Supplier<T> getter, Consumer<T> setter) {
        this.option = option;
        this.id = id;
        this.type = type;
        this.names = names;
        this.getter = getter;
        this.setter = setter;
    }

    /** One that a slider chooses by its place in a list. */
    static final class Slider extends OptionRow<Integer> {

        final int last;
        final IntFunction<Component> shown;

        private Slider(Option.Number number) {
            super(number, number.id(), Integer.class, null, () -> number.index(number.value), index -> number.value = number.values.get(index));
            this.last = number.values.size() - 1;
            this.shown = index -> number.shown(number.values.get(index));
        }
    }

    static OptionRow<?> of(Option<?> option, Options options) {
        if (option instanceof Option.Bool bool) {
            return new OptionRow<>(bool, bool.id(), Boolean.class, null, () -> bool.value != bool.inverted, on -> bool.value = on != bool.inverted);
        }
        if (option instanceof Option.Number number) {
            return new Slider(number);
        }
        if (option instanceof Option.Choice<?> choice) {
            return of(choice);
        }
        return ownScreen(option.id(), option.name(), option.tooltip(), options);
    }

    private static <E extends Enum<E>> OptionRow<E> of(Option.Choice<E> choice) {
        Class<E> type = choice.type();
        E[] constants = type.getEnumConstants();
        Component[] names = new Component[constants.length];
        for (int i = 0; i < constants.length; i++) {
            names[i] = choice.nameOf(constants[i]);
        }
        return new OptionRow<>(choice, choice.id(), type, names, () -> choice.value, chosen -> choice.value = chosen);
    }

    /** One that is no setting, but does something. It is always there, and has nothing to save. */
    static <E extends Enum<E>> OptionRow<E> action(String id, Class<E> type, Component[] names, Component name, Supplier<Component> tooltip,
                                                   Supplier<E> getter, Consumer<E> setter) {
        return new OptionRow<>(null, id, type, names, getter, setter) {
            @Override
            Component name() {
                return name;
            }

            @Override
            Component tooltip() {
                return tooltip.get();
            }
        };
    }

    /** "Presets and More". */
    static OptionRow<Open> ownScreen(Options options) {
        return ownScreen("own_screen", text("ownScreen"), text("ownScreen.tooltip"), options);
    }

    private static OptionRow<Open> ownScreen(String id, Component name, Component tooltip, Options options) {
        return action(id, Open.class, new Component[]{text("open")}, name, () -> tooltip, () -> Open.OPEN, pressed -> {
            Screen current = Minecraft.getInstance().screen;
            TesseraCompat.setScreen(new TesseraConfigScreen(current, () -> {
                if (options.all().stream().noneMatch(Option::changed)) { // else they would be lost
                    options.all().forEach(Option::reload);
                }
            }));
        });
    }

    Component name() {
        return option.name();
    }

    Component tooltip() {
        return Option.under(option.reason(), option.tooltip());
    }

    T value() {
        return getter.get();
    }

    void set(T value) {
        setter.accept(value);
    }

    void undo() {
        if (option != null) {
            option.undo();
        }
    }

    boolean available() {
        return option == null || option.reason() == null;
    }

    boolean changed() {
        return option != null && option.changed();
    }

    boolean restarts() {
        return option != null && option.restarts;
    }

    void apply(Saving saving) {
        if (option != null) {
            saving.begin();
            option.commit();
            option.markApplied();
        }
    }
}
//?}
