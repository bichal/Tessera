package net.bichal.mods.tessera.client;

import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.celeris.settings.Setting;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/** The edited value of a setting: what is shown, what it was when the screen opened, and why it is locked, if it is. */
abstract class Option<T> {

    private static int created;

    /** Its place among all, as they are declared. */
    final int order = created++;
    final String key;
    final Setting<T> setting;
    T original;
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
        Failsafe.Failure<Module> failure = Health.failure(setting);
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

    /** Marks the current value as saved (for screens that stay open after Apply). */
    void markApplied() {
        original = value;
    }

    /** Reads the saved value again (after another screen saved changes). */
    void reload() {
        original = Config.stored(setting);
        value = original;
    }

    /** Its key as other mods want names: small letters, and words apart. */
    String id() {
        return key.replaceAll("([A-Z]+)", "_$1").toLowerCase(Locale.ROOT);
    }

    /** What to say about something, below why it cannot be changed if there is a reason. */
    static Component under(Component reason, Component tooltip) {
        return reason == null ? tooltip : Component.empty()
                .append(Component.empty().append(reason).withStyle(ChatFormatting.GOLD)).append("\n\n").append(tooltip);
    }

    MutableComponent name() {
        return text(key);
    }

    Component label() {
        return changed() && !broken() ? name().withStyle(ChatFormatting.YELLOW) : name();
    }

    Component tooltip() {
        return text(key + ".tooltip");
    }

    static final class Bool extends Option<Boolean> {

        /** The setting says what is off; the screen, what is on. */
        final boolean inverted;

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
        MutableComponent name() {
            return inverted ? text(key + ".on") : super.name();
        }

        @Override
        Component label() {
            return inverted ? name().withStyle(changed() ? ChatFormatting.YELLOW : ChatFormatting.WHITE) : super.label();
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

        Class<E> type() {
            return setting.getDefault().getDeclaringClass();
        }

        private String keyOf(E constant) {
            return key + "." + constant.name().toLowerCase(Locale.ROOT);
        }

        Component nameOf(E constant) {
            return text(keyOf(constant));
        }

        @Override
        Component tooltip() {
            return tooltip(value);
        }

        Component tooltip(E chosen) {
            return text(keyOf(chosen) + ".tooltip").append("\n\n").append(super.tooltip());
        }

        @Override
        AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh) {
            E shown = locked() == null ? value : setting.getDefault();
            return Button.builder(Component.translatable("options.generic_value", label(), nameOf(shown)), button -> {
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

        final List<Integer> values;
        private final Function<Integer, Component> after;

        /** From the least that the setting takes to the most. */
        Number(Setting<Integer> setting, int step, Supplier<Lock> lock, Function<Integer, Component> after) {
            this(setting, IntStream.rangeClosed(0, (setting.max() - setting.min()) / step).mapToObj(i -> setting.min() + i * step).toList(), lock, after);
        }

        /**
         * @param values those to choose from, of which the setting has to take each
         * @param after  the word for a value, or null for none
         */
        Number(Setting<Integer> setting, List<Integer> values, Supplier<Lock> lock, Function<Integer, Component> after) {
            super(setting.name(), setting, lock);
            this.values = values.stream().filter(value -> value >= setting.min() && value <= setting.max()).toList();
            this.after = after;
        }

        /** Where on the slider the value is; one between two of them, which only the file can set, at the lower one. */
        int index(int value) {
            int index = 0;
            while (index + 1 < values.size() && values.get(index + 1) <= value) {
                index++;
            }
            return index;
        }

        /** The number, and the word after it. */
        Component shown(int value) {
            Component word = after.apply(value), number = Component.literal(Integer.toString(value));
            return word == null ? number : Component.empty().append(number).append(" ").append(word);
        }

        @Override
        AbstractWidget control(Font font, int x, int y, int width, Runnable rebuild, Runnable refresh) {
            return new AbstractSliderButton(x, y, width, 20, Component.empty(), (double) index(value) / (values.size() - 1)) {
                {
                    updateMessage();
                }

                @Override
                protected void updateMessage() {
                    setMessage(Component.translatable("options.generic_value", label(), shown(Number.this.value)));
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
