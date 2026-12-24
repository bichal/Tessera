package net.bichal.mods.tessera.compat;

import net.minecraft.client.Minecraft;

import java.nio.file.Path;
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
        *///?} else if >=1.20.2 {
        return "NeoForge";
        //?} else
        /*return "Forge";*/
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
