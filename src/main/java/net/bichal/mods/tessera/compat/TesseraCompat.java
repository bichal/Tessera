package net.bichal.mods.tessera.compat;

import net.bichal.mods.tessera.Tessera;

import java.util.concurrent.Executor;

//? >=1.21.11 {
/*import net.minecraft.util.Util;
*///?} else {
import net.minecraft.Util;
import net.minecraft.resources.ResourceLocation;
//?}

/**
 * The differences between the versions Tessera is built for that are not about textures: those are in {@link GlTextures} and
 * {@link GameSprites}. Stonecutter comments pick the branch per version; reflection, what differs between those one build runs on.
 */
public final class TesseraCompat {

    private TesseraCompat() {
    }

    /** {@code tessera:<path>} (ResourceLocation up to 1.21.10, Identifier from 1.21.11). */
    //? >=1.21.11 {
    /*public static net.minecraft.resources.Identifier id(String path) {
        return id(net.bichal.mods.tessera.Tessera.MOD_ID, path);
    }

    public static net.minecraft.resources.Identifier id(String namespace, String path) {
        return net.minecraft.resources.Identifier.fromNamespaceAndPath(namespace, path);
    }
    *///?} else {
    public static ResourceLocation id(String path) {
        return id(Tessera.MOD_ID, path);
    }

    public static ResourceLocation id(String namespace, String path) {
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }
    //?}

    //? <1.21 {
    /*public static Executor backgroundExecutor() {
        return Util.backgroundExecutor();
    }
    *///?} else {
    private static volatile Executor background;

    /**
     * {@code Util.backgroundExecutor()}: an ExecutorService up to 1.21.1, a
     * TracingExecutor from 1.21.2 (the 1.21.1 build also runs there), so it is
     * looked up by name (method_18349 on Fabric); both are Executors.
     */
    public static Executor backgroundExecutor() {
        Executor executor = background;
        if (executor == null) {
            ReflectiveOperationException failure = null;
            for (String name : new String[]{"backgroundExecutor", "method_18349"}) {
                try {
                    executor = (Executor) Util.class.getMethod(name).invoke(null);
                    break;
                } catch (ReflectiveOperationException e) {
                    failure = e;
                }
            }
            if (executor == null) {
                throw new IllegalStateException("Tessera: no Util.backgroundExecutor()", failure);
            }
            background = executor;
        }
        return executor;
    }
    //?}
}
