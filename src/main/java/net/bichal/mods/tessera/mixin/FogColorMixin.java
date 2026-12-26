//? <1.21.11 {
package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.NearbyBiomes;
//? <1.21.10 {
import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//?}
import org.spongepowered.asm.mixin.Mixin;
//? >=1.21.10
/*import org.spongepowered.asm.mixin.Pseudo;*/
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The colour of the fog, from {@link NearbyBiomes}. */
//? <1.21.10
@Mixin(FogRenderer.class)
//? >=1.21.10 {
/*@Pseudo // not in 1.21.5
@Mixin(targets = "net.minecraft.client.renderer.fog.environment.AirBasedFogEnvironment")
*///?}
public abstract class FogColorMixin {

    //? <1.21.10 {
    @Inject(method = "setupColor", at = @At("HEAD"), require = 0)
    private static void tessera$begin(CallbackInfo ci) {
        NearbyBiomes.begin();
    }

    @Inject(method = "setupColor", at = @At("RETURN"), require = 0)
    private static void tessera$end(CallbackInfo ci) {
        NearbyBiomes.end();
    }

    // The same from 1.21.2 to 1.21.4, on Fabric method_62185. The build for 1.21.1 has no name for it.
    @Inject(method = {"computeFogColor", "method_62185"}, at = @At("HEAD"), require = 0)
    private static void tessera$begin(CallbackInfoReturnable<?> cir) {
        NearbyBiomes.begin();
    }

    @Inject(method = {"computeFogColor", "method_62185"}, at = @At("RETURN"), require = 0)
    private static void tessera$end(CallbackInfoReturnable<?> cir) {
        NearbyBiomes.end();
    }
    //?} else {
    /*@Inject(method = "getBaseColor", at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfoReturnable<?> cir) {
        NearbyBiomes.begin();
    }

    @Inject(method = "getBaseColor", at = @At("RETURN"), require = 0)
    private void tessera$end(CallbackInfoReturnable<?> cir) {
        NearbyBiomes.end();
    }
    *///?}
}
//?}
