package net.bichal.mods.tessera.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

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
    /*// The game's Vulkan device, behind the one it hands out. Its class has another package from 26.3 on.
    private static void find() {
        try {
            Object device = com.mojang.blaze3d.systems.RenderSystem.class.getMethod("getDevice").invoke(null);
            for (Class<?> type = device.getClass(); type != null; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (!field.getType().isPrimitive() && !Modifier.isStatic(field.getModifiers()) && field.trySetAccessible()) {
                        Object value = field.get(device);
                        if (value != null && value.getClass().getSimpleName().equals("VulkanDevice")) {
                            backend = value;
                        }
                    }
                }
            }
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
