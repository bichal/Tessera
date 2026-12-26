package net.bichal.mods.tessera.frame;

import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;

/** The mod list is fixed. Read the setting once per frame, before any draws. */
public final class FrameSpeed {

    private static final boolean OPTIFINE = loaded("optifine", "optifabric")
            || TesseraCompat.hasClass("net.optifine.Config");
    private static final boolean GAME_RENDERER = !OPTIFINE && !loaded("sodium", "embeddium", "rubidium", "nvidium",
            "iris", "oculus", "vulkanmod", "immediatelyfast");
    private static final boolean GAME_GUI = !OPTIFINE && !loaded("iris", "oculus", "vulkanmod", "immediatelyfast");

    public static boolean shaders;
    public static boolean gui;
    public static boolean debug;

    private FrameSpeed() {
    }

    private static boolean loaded(String... mods) {
        for (String mod : mods) {
            if (ModCompat.isLoaded(mod)) {
                return true;
            }
        }
        return false;
    }

    public static void begin() {
        boolean on = Config.get(Config.FASTER_FRAMES) && Health.ok(Module.FRAMES);
        shaders = on && GAME_RENDERER;
        gui = on && GAME_GUI;
        debug = on;
    }
}
