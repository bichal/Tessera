package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.Setting;
import net.bichal.mods.tessera.health.Health;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/** The edited value of a setting: what is shown, what it was when the screen opened, and why it is locked, if it is. */
abstract class Option<T> {

    final String key;
    final Setting<T> setting;
    final T original;
    private final Supplier<Lock> lock;
    boolean restarts;
    T value;

    /**
     * @param key  what its texts are under in the language files
     * @param lock says why it cannot be changed as things are, or null; null for one that always can
     */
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
        return locked != null && (locked.kind() == Lock.Kind.VERSION || locked.kind() == Lock.Kind.FAILED);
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

    /** Sets, without saving, what was changed here; the rest stays as the file has it, even if it was edited meanwhile. */
    boolean commit() {
        if (changed()) {
            setting.set(value);
        }
        return changed();
    }

    Component label() {
        return changed() && !broken() ? text(key).withStyle(ChatFormatting.YELLOW) : text(key);
    }

    Component tooltip() {
        return text(key + ".tooltip");
    }

    static final class Bool extends Option<Boolean> {

        /** The setting says what is off; the screen, what is on. */
        private final boolean inverted;

        Bool(Setting<Boolean> setting, Supplier<Lock> lock) {
            this(setting.name(), setting, false, lock);
        }

        private Bool(String key, Setting<Boolean> setting, boolean inverted, Supplier<Lock> lock) {
            super(key, setting, lock);
            this.inverted = inverted;
        }

        static Bool inverted(String key, Setting<Boolean> setting) {
            return new Bool(key, setting, true, null);
        }

        /** Whether it is on and nothing stops it. */
        boolean isOn() {
            return value && locked() == null;
        }

        Bool restarts() {
            restarts = true;
            return this;
        }

        @Override
        Component label() {
            return inverted ? text(key + ".on").withStyle(changed() ? ChatFormatting.YELLOW : ChatFormatting.WHITE) : super.label();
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
    static final class Choice<E extends Enum<E>> extends Option<E> {

        Choice(Setting<E> setting, Supplier<Lock> lock) {
            super(setting.name(), setting, lock);
        }

        private static String name(Enum<?> constant) {
            return constant.name().toLowerCase(Locale.ROOT);
        }

        @Override
        Component tooltip() {
            return text(key + "." + name(value) + ".tooltip").append("\n\n").append(super.tooltip());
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
    static final class Number extends Option<Integer> {

        private final List<Integer> values;
        private final Function<Integer, Component> after;

        Number(Setting<Integer> setting, int min, int max, int step, Supplier<Lock> lock, Function<Integer, Component> after) {
            this(setting, IntStream.rangeClosed(0, (max - min) / step).mapToObj(i -> min + i * step).toList(), lock, after);
        }

        /** @param after the word for a value, or null for none */
        Number(Setting<Integer> setting, List<Integer> values, Supplier<Lock> lock, Function<Integer, Component> after) {
            super(setting.name(), setting, lock);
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
                    Component word = after.apply(Number.this.value);
                    Component shown = Component.literal(Integer.toString(Number.this.value));
                    setMessage(Component.translatable("options.generic_value", label(),
                            word == null ? shown : Component.empty().append(shown).append(" ").append(word)));
                }

                @Override
                protected void applyValue() {
                    Number.this.value = values.get((int) Math.round(this.value * (values.size() - 1)));
                    refresh.run();
                }
            };
        }
    }

    static final class Text extends Option<String> {

        Text(Setting<String> setting) {
            super(setting.name(), setting, null);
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
