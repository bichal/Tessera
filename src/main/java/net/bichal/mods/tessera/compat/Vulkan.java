package net.bichal.mods.tessera.compat;

/** Whether the game draws with Vulkan, which players can choose from 26.2 on: there is no OpenGL to call then. */
public final class Vulkan {

    /** Null until the game has made its device. */
    private static volatile Boolean active;
    private static volatile Object backend;

    private Vulkan() {
    }

    /** Any thread, once the game has a window. */
    public static boolean active() {
        if (active == null) {
            find();
        }
        return Boolean.TRUE.equals(active);
    }

    //? >=26.1 {
    /*private static void find() {
        try {
            backend = GameDevice.behind("VulkanDevice");
            active = backend != null;
        } catch (ReflectiveOperationException e) {
            backend = null; // not yet
        }
    }
    *///?} else {
    private static void find() {
        active = false;
    }
    //?}

    /** The game's Vulkan device, or null. */
    public static Object backend() {
        return active() ? backend : null;
    }
}
