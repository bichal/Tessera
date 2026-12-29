package net.bichal.mods.tessera.compat;

import net.bichal.mods.celeris.platform.Mods;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.Optional;

/** The mods that draw the world with shaders of their own: whether Tessera reaches them, and whether a shader pack is on. */
public final class ShaderMods {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ShaderMods");

    /** The name of the mod whose shaders draw the blocks out of reach, or an empty one. */
    private static volatile String unreachable;

    private static Method loadedPack, packQuery;
    private static Object packApi;
    private static boolean packApiKnown;

    private ShaderMods() {
    }

    /**
     * Whether the shaders that draw the blocks pass through Tessera's rewriting: the game's do, and Sodium's, which
     * compiled them itself until Minecraft 26.2, where it leaves that to the game. Any thread.
     */
    public static boolean gameShadersDrawTheBlocks() {
        return blockShaderMod() == null;
    }

    /** Name of the installed mod that draws the blocks with shaders Tessera does not reach, or null. Any thread. */
    public static String blockShaderMod() {
        String known = unreachable;
        if (known == null) {
            String other = Mods.isLoaded("nvidium") ? "nvidium" : sodiumIsHooked() ? null : Mods.isLoaded("embeddium") ? "embeddium"
                    : Mods.isLoaded("rubidium") ? "rubidium" : Mods.isLoaded("sodium") ? "sodium" : null;
            if (other != null) {
                LOGGER.info("Shader animations and texture filtering stay off: {} draws the blocks with shaders Tessera does not reach.", other);
            }
            unreachable = known = other == null ? "" : Mods.nameOf(other);
        }
        return known.isEmpty() ? null : known;
    }

    private static boolean sodiumIsHooked() {
        //? <1.21 {
        /*String shaders = "me.jellysquid.mods.sodium.client.gl.shader.";
        *///?} else
        String shaders = "net.caffeinemc.mods.sodium.client.gl.shader.";
        return rewrites(shaders) || rewrites("org.embeddedt.embeddium.impl.gl.shader.") // Embeddium from Minecraft 1.21 on
                || !Mods.hasClass(shaders + "GlShader")
                    && Mods.hasClass("net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer");
    }

    private static boolean rewrites(String shaders) {
        try {
            Class.forName(shaders + "ShaderWorkarounds", false, ShaderMods.class.getClassLoader()).getDeclaredField("tessera$REWRITES");
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }

    /**
     * Whether a shader pack is in use: Iris (Oculus has the same classes). Its API only answers in a world, so the pack it has loaded, which it does
     * before the first atlas is laid out, comes first: else the game would load its resources twice. Any thread.
     */
    public static synchronized boolean packInUse() {
        if (!packApiKnown) {
            packApiKnown = true;
            try {
                loadedPack = Class.forName("net.irisshaders.iris.Iris").getMethod("getCurrentPack");
            } catch (ReflectiveOperationException | LinkageError e) {
                try {
                    Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                    packApi = api.getMethod("getInstance").invoke(null);
                    packQuery = api.getMethod("isShaderPackInUse");
                } catch (ReflectiveOperationException | LinkageError none) {
                    return false; // not installed
                }
            }
        }
        try {
            return loadedPack != null ? ((Optional<?>) loadedPack.invoke(null)).isPresent()
                    : packQuery != null && (boolean) packQuery.invoke(packApi);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }
}
