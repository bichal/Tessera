package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.client.TesseraConfigScreen;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/**
 * {@code -Dtessera.selftest.screen=true}: opens the settings screen and each of those behind it, leaving a file in the
 * game directory when each one can be photographed, then picks a preset, closes it and checks that it is in the file.
 */
final class ScreenRun implements TesseraSelfTest.Run {

    static final boolean WANTED = Boolean.getBoolean("tessera.selftest.screen");

    /** Ticks: until the title screen, for each screen, and until it has been drawn. */
    private static final int START = 400, EACH = 120, DRAWN = 60;
    //? if fabric {
    /*private static final String FILE = "tessera.properties";
    *///?} else
    private static final String FILE = "tessera-client.toml";

    private TesseraConfigScreen settings;
    private List<Screen> screens;
    private static String rows;

    @Override
    public void tick(Minecraft mc, int tick) throws IOException {
        if (tick < START) {
            return;
        }
        int shown = (tick - START) / EACH, since = (tick - START) % EACH;
        if (settings == null) {
            settings = new TesseraConfigScreen(null);
            TesseraCompat.setScreen(settings);
            screens = new java.util.ArrayList<>(settings.screens());
            Screen sodium = sodiumScreen();
            if (sodium != null) {
                screens.add(sodium);
            }
        } else if (shown > screens.size()) {
            if (since == 0) {
                AtlasChains.cache().openFolder();
                settings.usePreset("quality");
                settings.onClose(); // writes the settings
            } else if (since == DRAWN) {
                check(mc);
            }
        } else if (since == 0) {
            TesseraCompat.setScreen(screens.get(shown - 1));
        } else if (since == DRAWN) {
            Files.writeString(mc.gameDirectory.toPath().resolve("tessera-screen-" + shown), "open");
        }
    }

    private void check(Minecraft mc) throws IOException {
        boolean set = Config.get(Config.COMPRESSION_QUALITY) == 8 && Config.get(Config.HIGH_QUALITY_OPAQUE);
        String file = Files.readString(Path.of(mc.gameDirectory.getPath(), "config", FILE));
        boolean written = has(file, Config.COMPRESSION_QUALITY.name(), "8") && has(file, Config.HIGH_QUALITY_OPAQUE.name(), "true");
        TesseraSelfTest.finish(mc, " (settings screen)", set && written, List.of(
                screens.size() + 1 + " screens opened" + (rows == null ? "" : "; " + rows),
                "a preset was " + (set ? "" : "NOT ") + "set, and is " + (written ? "" : "NOT ") + "in " + FILE));
    }

    /**
     * Uses Tessera's rows in the settings of Sodium up to 0.7 or of Embeddium as a player does: gives each another value and takes it back,
     * then applies and saves one.
     *
     * @return what came of it
     */
    private static String useRows(List<?> pages) throws ReflectiveOperationException {
        int used = 0, all = 0;
        Object quality = null;
        for (Object page : pages) {
            for (Object row : (List<?>) ask(page, "getOptions")) {
                if (!row.getClass().getName().startsWith("net.bichal.")) {
                    continue;
                }
                all++;
                if (ask(row, "getControl") == null || ((Component) ask(row, "getName")).getString().isEmpty()
                        || ((Component) ask(row, "getTooltip")).getString().isEmpty()) {
                    throw new IllegalStateException("a row without a name, a tooltip or a control");
                }
                Object value = ask(row, "getValue"), other = value instanceof Boolean on ? (Object) !on : value instanceof Integer index ? (index == 0 ? 1 : 0)
                        : value.getClass().isEnum() ? next((Enum<?>) value) : value;
                if (other == value || !(boolean) ask(row, "isAvailable")) {
                    continue; // a button, or locked
                }
                ask(row, "setValue", other);
                boolean set = other.equals(ask(row, "getValue")) && (boolean) ask(row, "hasChanged");
                ask(row, "reset");
                if (!set || !value.equals(ask(row, "getValue")) || (boolean) ask(row, "hasChanged")) {
                    throw new IllegalStateException(((Component) ask(row, "getName")).getString() + " does not take another value, or not the old one again");
                }
                used++;
                quality = quality == null && value.equals(Config.get(Config.COMPRESSION_QUALITY)) ? row : quality;
            }
        }
        if (quality == null) {
            throw new IllegalStateException("no row for the quality among " + all);
        }
        ask(quality, "setValue", 3);
        ask(quality, "applyChanges");
        ask(ask(quality, "getStorage"), "save");
        if (Config.stored(Config.COMPRESSION_QUALITY) != 3 || (boolean) ask(quality, "hasChanged")) {
            throw new IllegalStateException("the quality was not applied");
        }
        return all + " rows in another mod's settings: " + used + " changed and taken back, 1 applied";
    }

    private static Object next(Enum<?> value) {
        Object[] all = value.getDeclaringClass().getEnumConstants();
        return all[(value.ordinal() + 1) % all.length];
    }

    /** Calls a public method of what is of a class that is not. */
    private static Object ask(Object of, String method, Object... values) throws ReflectiveOperationException {
        for (var found : of.getClass().getMethods()) {
            if (found.getName().equals(method) && found.getParameterCount() == values.length && !found.isBridge() | values.length == 0) {
                found.setAccessible(true);
                return found.invoke(of, values);
            }
        }
        throw new NoSuchMethodException(of.getClass() + "." + method);
    }

    private static boolean has(String file, String setting, String value) {
        return Pattern.compile("^\\s*(\\w+\\.)?" + setting + "\\s*=\\s*" + value + "\\s*$", Pattern.MULTILINE).matcher(file).find();
    }

    /** Sodium or Embeddium's video settings screen when installed (selecting Tessera's page on 0.5 – 0.7), or null. */
    private static Screen sodiumScreen() {
        for (String name : new String[]{
                "net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen",
                "org.embeddedt.embeddium.impl.gui.EmbeddiumVideoOptionsScreen",
                "net.caffeinemc.mods.sodium.client.gui.SodiumOptionsGUI",
                "me.jellysquid.mods.sodium.client.gui.SodiumOptionsGUI"}) {
            try {
                Class<?> type = Class.forName(name);
                Screen screen;
                if (name.contains("Embeddium")) {
                    screen = (Screen) type.getConstructor(Screen.class, List.class).newInstance(null, type.getMethod("makePages").invoke(null));
                } else {
                    try {
                        screen = (Screen) type.getMethod("createScreen", Screen.class).invoke(null, new Object[]{null});
                    } catch (NoSuchMethodException e) {
                        screen = (Screen) type.getConstructor(Screen.class).newInstance(new Object[]{null});
                    }
                }
                if (!name.endsWith(".VideoSettingsScreen")) {
                    var pagesField = type.getDeclaredField("pages");
                    pagesField.setAccessible(true);
                    List<?> pages = (List<?>) pagesField.get(screen);
                    rows = useRows(pages);
                    if (pages.size() <= 4) {
                        throw new IllegalStateException("Tessera page was not added to " + name);
                    }
                    if (name.contains("Embeddium")) {
                        return screen; // it lists all pages beside the one that is shown
                    }
                    var currentField = type.getDeclaredField("currentPage");
                    currentField.setAccessible(true);
                    currentField.set(screen, pages.get(pages.size() - 1));
                }
                return screen;
            } catch (ClassNotFoundException ignored) {
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot open " + name, e);
            }
        }
        return null;
    }
}
