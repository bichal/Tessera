package net.bichal.mods.tessera.world;

/**
 * From 1.21.5: the game binds the same vertex array and the same index buffer again for every section it draws. While it draws
 * many in a row nothing else binds them, so only those that change go to the driver. Render thread.
 */
public final class RepeatedBinds {

    private static boolean drawing;
    private static int array;
    private static int indices;

    private RepeatedBinds() {
    }

    public static void begin() {
        drawing = WorldDrawing.wanted();
        array = -1;
        indices = -1;
    }

    public static void end() {
        drawing = false;
    }

    /** After drawing through another vertex array, the game's own array and index buffer must be bound again. */
    public static void invalidate() {
        array = -1;
        indices = -1;
    }

    /** Whether the vertex array has to be bound. */
    public static boolean array(int id) {
        if (drawing && id == array) {
            return false;
        }
        array = id;
        indices = -1; // each array has its own
        return true;
    }

    /** Whether the index buffer has to be bound. */
    public static boolean indices(int id) {
        if (drawing && id == indices) {
            return false;
        }
        indices = id;
        return true;
    }
}
