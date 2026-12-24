//? if fabric {
/*package net.bichal.mods.tessera.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.bichal.mods.tessera.requiredmods.RequiredMods;
import net.bichal.mods.tessera.requiredmods.RequiredModsScreen;

/^*
 * Mod Menu entrypoint (fabric.mod.json "modmenu"): the Config button next to Tessera in Mod
 * Menu's list. Without Celeris it opens the window that offers to download it.
 * Mod Menu is optional; without it this class is never loaded.
 ^/
public final class TesseraModMenu implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return RequiredMods.missing() ? RequiredModsScreen::new : TesseraConfigScreen::new;
    }
}
*///?}
