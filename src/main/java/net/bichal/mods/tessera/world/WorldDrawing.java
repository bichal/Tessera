package net.bichal.mods.tessera.world;

import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import org.joml.Matrix4f;

/**
 * {@code fasterWorld}: draws the same sections of the world with less work of the processor, which is what limits the frame
 * rate wherever the GPU is not. Nothing here changes what is drawn. A mod that draws the world itself, as Sodium does, leaves
 * nothing of it to do.
 */
public final class WorldDrawing {

    /** Whether it is in use in what is being drawn now: a field, as it is read for every section. */
    private static boolean on;
    private static Boolean available;
    /** Whether the parts that also work with a mod that draws the world are in use: read once per tick. Any thread. */
    public static volatile boolean fast;

    /** Without perspective, as some mods draw it, one does not look from the camera, and cannot say from there what faces it. */
    static boolean flat;

    private WorldDrawing() {
    }

    /** What the world is about to be drawn with. */
    public static void projection(Matrix4f projection) {
        flat = projection.m33() != 0;
    }

    public static void refresh() {
        fast = Config.get(Config.FASTER_WORLD) && !Health.failed(Module.WORLD);
    }

    /** The game is about to draw sections, or to list those it will draw. Render thread. */
    public static void begin() {
        RepeatedBinds.end(); // should an error have left it in the middle
        on = wanted();
    }

    public static boolean on() {
        return on;
    }

    /** What the setting says, for what is made once. */
    public static boolean wanted() {
        if (available == null) {
            available = ModCompat.worldMod() == null;
        }
        return available && Config.get(Config.FASTER_WORLD) && !Health.failed(Module.WORLD);
    }
}
