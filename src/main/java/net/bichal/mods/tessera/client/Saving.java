package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.config.Config;

/** Saves the settings that a screen has set, and has them applied. */
final class Saving {

    //? if fabric
    /*private Config.Loaded before;*/

    /** Before the first of them is set. Safe to call for each. */
    void begin() {
        //? if fabric
        /*before = before == null ? Config.Loaded.capture() : before;*/
    }

    /** After the last. On NeoForge the change of the file is what applies it. */
    void save() {
        Config.save();
        //? if fabric {
        /*if (before != null) {
            Tessera.applySettingsChange(before, Config.Loaded.capture());
            before = null;
        }
        *///?}
    }
}
