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

    /** The largest side of a texture; what every device has if the game does not tell. Only with Vulkan. */
    public static int maxTextureSize() {
        try {
            Object info = call(backend(), "getDeviceInfo");
            return (int) call(call(info, "limits"), "maxTextureSize");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 4096;
        }
    }

    private static Object call(Object on, String method) throws ReflectiveOperationException {
        return on.getClass().getMethod(method).invoke(on);
    }

    /** The game's Vulkan device, or null. */
    public static Object backend() {
        return active() ? backend : null;
    }
}
