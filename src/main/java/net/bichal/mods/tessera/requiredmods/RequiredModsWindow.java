package net.bichal.mods.tessera.requiredmods;

import net.minecraft.client.gui.screens.Screen;

/** Opens the window that offers to download Celeris, from the settings of another mod: without Celeris, so nothing here may use it. */
public final class RequiredModsWindow {

    private RequiredModsWindow() {
    }

    public static void open(Screen parent) {
        RequiredModsScreen.show(new RequiredModsScreen(parent));
    }
}
