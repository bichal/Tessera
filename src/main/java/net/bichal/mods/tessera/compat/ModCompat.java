package net.bichal.mods.tessera.compat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Detection of other mods that touch the same textures as Tessera.
 *
 * <p>Kerria replaces how animation frames reach the atlas (GPU-side copies of
 * cached frames, persistently mapped upload buffers). Both assume the atlas is
 * plain RGBA8. Tessera splits atlases in two and only compresses the static
 * ones (no animated sprite), so every atlas Kerria writes frames into stays
 * exactly as vanilla uploaded it, with or without Kerria.
 */
public final class ModCompat {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ModCompat");

    /** Mod ids Kerria is published under (Modrinth slug {@code kerria-opt}, CurseForge slug {@code kerria}). */
    private static final String[] KERRIA_IDS = {"kerria", "kerria_opt", "kerriaopt"};

    private static volatile Boolean kerria;

    private ModCompat() {
    }

    /** Whether Kerria is installed. Decided once; the mod list does not change while the game runs. */
    public static boolean isKerriaLoaded() {
        Boolean known = kerria;
        if (known == null) {
            boolean found = false;
            for (String id : KERRIA_IDS) {
                if (isLoaded(id)) {
                    found = true;
                    break;
                }
            }
            if (found) {
                LOGGER.info("Kerria detected: atlases with animated textures stay uncompressed (RGBA8888).");
            }
            kerria = known = found;
        }
        return known;
    }

    /** Name of the installed mod that draws the animations of the atlases itself, or null. */
    public static String animationMod() {
        if (!isKerriaLoaded()) {
            return null;
        }
        for (String id : KERRIA_IDS) {
            if (isLoaded(id)) {
                return nameOf(id);
            }
        }
        return "Kerria";
    }

    /** Name of the installed mod that draws the world itself, or null. */
    public static String worldMod() {
        for (String id : new String[]{"sodium", "embeddium", "rubidium", "iris", "oculus", "nvidium", "vulkanmod", "optifine"}) {
            if (isLoaded(id)) {
                return nameOf(id);
            }
        }
        return TesseraCompat.hasClass("net.optifine.Config") || TesseraCompat.hasClass("optifine.OptiFineTransformationService") ? "OptiFine" : null;
    }

    /** What an installed mod calls itself in the mod list, or its id. */
    private static String nameOf(String modId) {
        try {
            //? if fabric {
            /*return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(modId).orElseThrow().getMetadata().getName();
            *///?} else {
            return net.neoforged.fml.ModList.get().getModContainerById(modId).orElseThrow().getModInfo().getDisplayName();
            //?}
        } catch (RuntimeException | LinkageError e) {
            return modId;
        }
    }

    /** Whether a mod with this id is installed on the running loader. */
    public static boolean isLoaded(String modId) {
        try {
            //? if fabric {
            /*return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded(modId);
            *///?} else {
            // Not FMLLoader.getCurrentOrNull(), which NeoForge 21.8 and older do not have.
            var list = net.neoforged.fml.loading.LoadingModList.get();
            return list != null && list.getModFileById(modId) != null;
            //?}
        } catch (Throwable t) {
            LOGGER.debug("Could not look up mod '{}'", modId, t);
            return false;
        }
    }

    /** The game's version, or an empty one if the loader does not say. Works while the hooks into the game are chosen, before the mods are there. */
    static String gameVersion() {
        try {
            //? if fabric {
            /*return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().getMetadata()
                    .getVersion().getFriendlyString();
            *///?} else {
            return net.neoforged.fml.loading.LoadingModList.get().getModFileById("minecraft").getMods().get(0).getVersion().toString();
            //?}
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("The game's version is not known: what only fits some versions is left out", e);
            return "";
        }
    }
}
