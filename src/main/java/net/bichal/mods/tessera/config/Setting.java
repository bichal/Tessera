package net.bichal.mods.tessera.config;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** One value of the settings file, whichever loader keeps it ({@link Config}). */
public final class Setting<T> {

    private final String key;
    private final T defaultValue;
    private final Supplier<T> getter;
    private final Consumer<T> setter;
    private boolean reloads = true;
    private int min, max;

    /** @param key its section and its name, with a dot between them */
    Setting(String key, T defaultValue, Supplier<T> getter, Consumer<T> setter) {
        this.key = key;
        this.defaultValue = defaultValue;
        this.getter = getter;
        this.setter = setter;
    }

    /** Marks one that needs no reload of the textures: it applies at once, or when the game starts. */
    Setting<T> withoutReload() {
        reloads = false;
        return this;
    }

    /** For a number: what the file may have. */
    Setting<T> within(int min, int max) {
        this.min = min;
        this.max = max;
        return this;
    }

    /** The least a number can be. */
    public int min() {
        return min;
    }

    public int max() {
        return max;
    }

    /** Whether the textures have to be loaded again for a change to take effect. */
    public boolean reloads() {
        return reloads;
    }

    /** Its name, without its section. */
    public String name() {
        return key.substring(key.indexOf('.') + 1);
    }

    public T get() {
        return getter.get();
    }

    public T getDefault() {
        return defaultValue;
    }

    /** Until {@link Config#save()}, only in memory. */
    public void set(T value) {
        setter.accept(value);
    }

    @Override
    public String toString() {
        return key;
    }
}
