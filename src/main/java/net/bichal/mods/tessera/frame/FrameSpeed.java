package net.bichal.mods.tessera.frame;

import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;

/** The mod list is fixed. Read the setting once per frame, before any draws. */
public final class FrameSpeed {

    private static final boolean GAME_GUI = !ModCompat.drawsBatches();
    private static final boolean GAME_RENDERER = GAME_GUI && !ModCompat.sodium();

    public static boolean shaders;
    public static boolean gui;
    public static boolean debug;

    private FrameSpeed() {
    }

    public static void begin() {
        boolean on = Config.get(Config.FASTER_FRAMES) && Health.ok(Module.FRAMES);
        shaders = on && GAME_RENDERER;
        gui = on && GAME_GUI;
        debug = on;
    }
}
