package net.bichal.mods.tessera.compat;

import net.bichal.mods.celeris.platform.Mods;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.Optional;

/** The mods that draw the world with shaders of their own: whether Tessera reaches them, and whether a shader pack is on. */
public final class ShaderMods {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ShaderMods");

    private static volatile Boolean reachable;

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
        Boolean known = reachable;
        if (known == null) {
            String other = Mods.isLoaded("nvidium") ? "nvidium" : sodiumIsHooked() ? null : Mods.isLoaded("embeddium") ? "embeddium"
                    : Mods.isLoaded("rubidium") ? "rubidium" : Mods.isLoaded("sodium") ? "this version of Sodium" : null;
            if (other != null) {
                LOGGER.info("Shader animations and texture filtering stay off: {} draws the blocks with shaders Tessera does not reach.", other);
            }
            reachable = known = other == null;
        }
        return known;
    }

    private static boolean sodiumIsHooked() {
        //? <1.21 {
        /*String shaders = "me.jellysquid.mods.sodium.client.gl.shader.";
        *///?} else
        String shaders = "net.caffeinemc.mods.sodium.client.gl.shader.";
        try {
            Class.forName(shaders + "ShaderWorkarounds", false, ShaderMods.class.getClassLoader()).getDeclaredField("tessera$REWRITES");
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            return !Mods.hasClass(shaders + "GlShader")
                    && Mods.hasClass("net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer");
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
