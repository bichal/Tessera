//? if neoforge && <1.21 {
/*package net.bichal.mods.tessera;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
//? if >=1.20.5 {
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
//?} else
/^import net.neoforged.fml.javafmlmod.FMLJavaModLoadingContext;^/

/^*
 * What NeoForge starts before 1.21. Up to 1.20.5 {@code @Mod} cannot say that a class is for the client alone: a server
 * that has the jar must not load {@link Tessera}, which needs the classes of the client.
 ^/
@Mod(Tessera.MOD_ID)
public final class TesseraEntry {

    //? if >=1.20.5 {
    public TesseraEntry(IEventBus modEventBus, ModContainer modContainer) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            new Tessera(modEventBus, modContainer);
        }
    }
    //?} else {
    /^public TesseraEntry() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            new Tessera(FMLJavaModLoadingContext.get().getModEventBus());
        }
    }
    ^///?}
}
*///?}
