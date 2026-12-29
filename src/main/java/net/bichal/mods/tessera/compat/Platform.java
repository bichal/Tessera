package net.bichal.mods.tessera.compat;

import net.bichal.mods.celeris.platform.Mods;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;
//? if neoforge && >=1.20.2 && <1.20.5 {
/*import net.neoforged.neoforge.event.TickEvent.ClientTickEvent;
import net.neoforged.neoforge.event.TickEvent.Phase;
*///?} else if neoforge && <1.20.2 {
/*import net.minecraftforge.event.TickEvent.ClientTickEvent;
import net.minecraftforge.event.TickEvent.Phase;
*///?}

/** Loader-specific lookups, in one place. */
public final class Platform {

    private Platform() {
    }

    /** Tessera's own version. */
    public static String version() {
        String version = Mods.versionOf("tessera");
        return version.isEmpty() ? "?" : version;
    }

    /** At the end of every client tick, on the render thread. */
    public static void eachTick(Consumer<Minecraft> what) {
        //? if fabric {
        /*net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(what::accept);
        *///?} else if >=1.20.5 {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.neoforge.client.event.ClientTickEvent.Post.class, event -> what.accept(Minecraft.getInstance()));
        //?} else {
        /*net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((ClientTickEvent event) -> {
            if (event.phase == Phase.END) {
                what.accept(Minecraft.getInstance());
            }
        });
        *///?}
    }
}
