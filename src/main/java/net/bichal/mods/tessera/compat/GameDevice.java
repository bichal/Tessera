package net.bichal.mods.tessera.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * What the game draws with, from 1.21.5 on: behind the device it hands out there is one of OpenGL or of Vulkan. Through
 * reflection, as neither is meant to be seen from outside, and their packages have changed.
 */
final class GameDevice {

    private GameDevice() {
    }

    /**
     * The device of that class, or null when the game uses another.
     *
     * @throws ReflectiveOperationException while the game has none
     */
    static Object behind(String simpleName) throws ReflectiveOperationException {
        Object device = com.mojang.blaze3d.systems.RenderSystem.class.getMethod("getDevice").invoke(null);
        for (Class<?> type = device.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!field.getType().isPrimitive() && !Modifier.isStatic(field.getModifiers()) && field.trySetAccessible()) {
                    Object value = field.get(device);
                    if (value != null && value.getClass().getSimpleName().equals(simpleName)) {
                        return value;
                    }
                }
            }
        }
        return null;
    }
}
