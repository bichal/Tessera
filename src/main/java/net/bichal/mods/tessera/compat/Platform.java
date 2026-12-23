package net.bichal.mods.tessera.compat;

import java.nio.file.Path;

/** Loader-specific lookups, in one place. */
public final class Platform {

    private Platform() {
    }

    /** The game directory ({@code .minecraft} or the instance folder). */
    public static Path gameDir() {
        //? if fabric {
        /*return net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
        *///?} else
        return net.neoforged.fml.loading.FMLPaths.GAMEDIR.get();
    }

    /** Tessera's own version. */
    public static String version() {
        //? if fabric {
        /*return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("tessera")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?");
        *///?} else
        return net.neoforged.fml.ModList.get().getModContainerById("tessera").map(mod -> mod.getModInfo().getVersion().toString()).orElse("?");
    }

    public static String loader() {
        //? if fabric {
        /*return "Fabric";
        *///?} else
        return "NeoForge";
    }
}
