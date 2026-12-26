//? <1.21.11 {
package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.NearbyBiomes;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The colour of the sky, from {@link NearbyBiomes}. */
@Mixin(ClientLevel.class)
public abstract class SkyColorMixin {

    // method_23777: the same on Fabric 1.21.2 to 1.21.4, where it returns something else than in the build for 1.21.1.
    @Inject(method = {"getSkyColor", "method_23777"}, at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfoReturnable<?> cir) {
        NearbyBiomes.begin();
    }

    @Inject(method = {"getSkyColor", "method_23777"}, at = @At("RETURN"), require = 0)
    private void tessera$end(CallbackInfoReturnable<?> cir) {
        NearbyBiomes.end();
    }
}
//?}
