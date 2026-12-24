package net.bichal.mods.tessera.compat;

import net.bichal.mods.tessera.Tessera;

import java.io.IOException;
import java.nio.file.Path;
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

    /** Shows a screen, or with null what is behind it. */
    public static void setScreen(net.minecraft.client.gui.screens.Screen screen) {
        var game = net.minecraft.client.Minecraft.getInstance();
        //? >=26.4 {
        /*game.gui.setScreen(screen);
        *///?} else {
        try {
            game.setScreen(screen);
        } catch (NoSuchMethodError moved) { // from 26.2 on
            try {
                net.minecraft.client.gui.Gui.class.getMethod("setScreen", net.minecraft.client.gui.screens.Screen.class)
                        .invoke(game.gui, screen);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("this version of Minecraft shows screens in another way", e);
            }
        }
        //?}
    }

    /** Opens a folder in the system's file manager. */
    public static void openFolder(Path folder) throws IOException {
        //? >=26.4 {
        /*com.mojang.blaze3d.Blaze3D.openPath(folder.toAbsolutePath());
        *///?} else {
        try {
            //? >=1.21 {
            Util.getPlatform().openPath(folder.toAbsolutePath());
            //?} else
            /*Util.getPlatform().openFile(folder.toAbsolutePath().toFile());*/
        } catch (NoSuchMethodError moved) { // from 26.3 on
            try {
                Class.forName("com.mojang.blaze3d.Blaze3D").getMethod("openPath", Path.class)
                        .invoke(null, folder.toAbsolutePath());
            } catch (ReflectiveOperationException e) {
                throw new IOException("this version of Minecraft opens folders in another way", e);
            }
        }
        //?}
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

    /** Whether the game is loading its resources, behind its loading screen. Render thread. */
    public static boolean isLoading() {
        var game = net.minecraft.client.Minecraft.getInstance();
        //? >=26.4 {
        /*return game.gui.overlay() != null;
        *///?} else {
        try {
            return game.getOverlay() != null;
        } catch (NoSuchMethodError moved) { // from 26.2 on
            try {
                Object gui = net.minecraft.client.Minecraft.class.getField("gui").get(game);
                return gui.getClass().getMethod("overlay").invoke(gui) != null;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("this version of Minecraft shows its loading screen in another way", e);
            }
        }
        //?}
    }

    /** Whether a class exists in the running game/loader (APIs that come and go between versions). */
    public static boolean hasClass(String name) {
        try {
            Class.forName(name, false, TesseraCompat.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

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
