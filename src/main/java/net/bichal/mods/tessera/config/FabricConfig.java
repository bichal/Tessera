//? if fabric {
/*package net.bichal.mods.tessera.config;

import net.bichal.mods.celeris.util.AtomicFiles;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/^*
 * {@link Config}'s settings in {@code config/tessera.properties}: written with the defaults on
 * first start and read on each start (restart after editing it).
 ^/
final class FabricConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Config");
    private static final String FILE_NAME = "tessera.properties";

    /^* A setting's place in the file: what it is, and its value now. ^/
    private static final class Entry<T> {
        final Setting<T> setting;
        final String comment;
        volatile T value;

        Entry(String key, String comment, T def, T value) {
            this.setting = new Setting<>(key, def, () -> this.value, v -> this.value = v);
            this.comment = comment;
            this.value = value;
        }
    }

    private final Map<String, String> stored = read();
    private final List<Entry<?>> entries = new ArrayList<>();

    Setting<Integer> integer(String key, int def, int min, int max, String comment) {
        return setting(key, comment, def, "a number from " + min + " to " + max, text -> {
            try {
                int parsed = Integer.parseInt(text);
                return parsed < min || parsed > max ? null : parsed;
            } catch (NumberFormatException e) {
                return null;
            }
        }).within(min, max);
    }

    Setting<Boolean> bool(String key, boolean def, String comment) {
        return setting(key, comment, def, "true or false",
                text -> text.equalsIgnoreCase("true") ? Boolean.TRUE : text.equalsIgnoreCase("false") ? Boolean.FALSE : null);
    }

    Setting<String> string(String key, String def, String comment) {
        return setting(key, comment, def, "a text", text -> text);
    }

    /^* One of an enum's constants, in lower case in the file. ^/
    <E extends Enum<E>> Setting<E> choice(String key, E def, String comment) {
        List<E> all = Arrays.asList(def.getDeclaringClass().getEnumConstants());
        return setting(key, comment, def, all.stream().map(FabricConfig::text).collect(Collectors.joining(", ")),
                text -> all.stream().filter(constant -> constant.name().equalsIgnoreCase(text)).findFirst().orElse(null));
    }

    /^* @param parse null for a text that is no value of this setting ^/
    private <T> Setting<T> setting(String key, String comment, T def, String allowed, Function<String, T> parse) {
        String text = stored.get(key);
        T value = text == null ? def : parse.apply(text);
        if (value == null) {
            LOGGER.warn("{}: {}={} is not {}; using {}", FILE_NAME, key, text, allowed, text(def));
            value = def;
        }
        Entry<T> entry = new Entry<>(key, comment, def, value);
        entries.add(entry);
        return entry.setting;
    }

    /^* A value as the file has it. ^/
    private static String text(Object value) {
        return value instanceof Enum<?> constant ? constant.name().toLowerCase(Locale.ROOT) : String.valueOf(value);
    }

    List<Setting<?>> settings() {
        return entries.stream().<Setting<?>>map(entry -> entry.setting).toList();
    }

    /^*
     * Once every setting has been declared: writes the file if it lacks any, as after an update. Not before,
     * as the file is written whole and would lose the settings still to be declared.
     ^/
    void complete() {
        if (entries.stream().anyMatch(entry -> !stored.containsKey(entry.setting.toString()))) {
            save();
        }
    }

    /^* The settings file, or null outside a running Fabric game (unit tests): defaults only, nothing written. ^/
    private static Path file() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Map<String, String> read() {
        Path file = file();
        if (file == null || !Files.isRegularFile(file)) {
            return Map.of();
        }
        try {
            return PropertiesText.parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            // The defaults are about to be written over it, and it is the player's.
            Path aside = file.resolveSibling(FILE_NAME + ".unreadable");
            LOGGER.warn("Could not read {}; using the defaults, and keeping it as {}", file, aside.getFileName(), e);
            try {
                Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException failure) {
                LOGGER.warn("Could not keep it", failure);
            }
            return Map.of();
        }
    }

    synchronized void save() {
        Path file = file();
        if (file == null) {
            return;
        }
        StringBuilder text = new StringBuilder("# Tessera settings. Read at startup: restart after editing this file.\n");
        for (Entry<?> entry : entries) {
            text.append('\n');
            entry.comment.lines().forEach(line -> text.append("# ").append(line).append('\n'));
            text.append(entry.setting).append('=').append(PropertiesText.escape(text(entry.value))).append('\n');
        }
        try {
            AtomicFiles.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOGGER.warn("Could not write {}", file, e);
        }
    }
}
*///?}
