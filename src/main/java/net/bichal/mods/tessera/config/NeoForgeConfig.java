//? if neoforge {
package net.bichal.mods.tessera.config;

import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** {@link Config}'s settings in NeoForge's own config file, {@code config/tessera-client.toml}. */
final class NeoForgeConfig {

    private final ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
    private final List<Setting<?>> settings = new ArrayList<>();
    private ModConfigSpec spec;

    Setting<Integer> integer(String key, int def, int min, int max, String comment) {
        return setting(key, describe(key, comment).defineInRange(key, def, min, max)).within(min, max);
    }

    Setting<Boolean> bool(String key, boolean def, String comment) {
        return setting(key, describe(key, comment).define(key, def));
    }

    Setting<String> string(String key, String def, String comment) {
        return setting(key, describe(key, comment).define(key, def));
    }

    <E extends Enum<E>> Setting<E> choice(String key, E def, String comment) {
        return setting(key, describe(key, comment).defineEnum(key, def));
    }

    private ModConfigSpec.Builder describe(String key, String comment) {
        return builder.comment(comment.lines().toArray(String[]::new))
                .translation("tessera.configuration." + key.substring(key.indexOf('.') + 1));
    }

    private <T> Setting<T> setting(String key, ModConfigSpec.ConfigValue<T> value) {
        Setting<T> setting = new Setting<>(key, value.getDefault(), value::get, value::set);
        settings.add(setting);
        return setting;
    }

    List<Setting<?>> settings() {
        return List.copyOf(settings);
    }

    ModConfigSpec build() {
        spec = builder.build();
        return spec;
    }

    void save() {
        spec.save();
    }

    /** What the file says before NeoForge reads it. */
    static boolean inFile(Setting<Boolean> setting) {
        Pattern entry = Pattern.compile("\\s*" + setting.name() + "\\s*=\\s*(true|false)\\s*(#.*)?");
        try (Stream<String> lines = Files.lines(FMLPaths.CONFIGDIR.get().resolve("tessera-client.toml"))) {
            return lines.map(entry::matcher).filter(Matcher::matches).findFirst()
                    .map(found -> Boolean.valueOf(found.group(1))).orElse(setting.getDefault()); // of a version that had no such setting
        } catch (IOException | UncheckedIOException e) {
            return setting.getDefault(); // no file yet
        }
    }
}
//?}
