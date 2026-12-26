package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.client.TesseraConfigScreen;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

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
                screens.size() + 1 + " screens opened",
                "a preset was " + (set ? "" : "NOT ") + "set, and is " + (written ? "" : "NOT ") + "in " + FILE));
    }

    private static boolean has(String file, String setting, String value) {
        return Pattern.compile("^\\s*(\\w+\\.)?" + setting + "\\s*=\\s*" + value + "\\s*$", Pattern.MULTILINE).matcher(file).find();
    }

    /** Sodium or Embeddium's video settings screen when installed (selecting Tessera's page on 0.5 – 0.7), or null. */
    private static Screen sodiumScreen() {
        for (String name : new String[]{
                "net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen",
                "net.caffeinemc.mods.sodium.client.gui.SodiumOptionsGUI",
                "me.jellysquid.mods.sodium.client.gui.SodiumOptionsGUI"}) {
            try {
                Class<?> type = Class.forName(name);
                Screen screen;
                try {
                    screen = (Screen) type.getMethod("createScreen", Screen.class).invoke(null, new Object[]{null});
                } catch (NoSuchMethodException e) {
                    screen = (Screen) type.getConstructor(Screen.class).newInstance(new Object[]{null});
                }
                if (name.endsWith("SodiumOptionsGUI")) {
                    var pagesField = type.getDeclaredField("pages");
                    pagesField.setAccessible(true);
                    List<?> pages = (List<?>) pagesField.get(screen);
                    if (pages.size() <= 4) {
                        throw new IllegalStateException("Tessera page was not added to " + name);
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
