package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.frame.FrameSpeed;
import net.bichal.mods.tessera.world.ClientTicks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class FrameStartMixin {

    //? <1.21.11 {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void tessera$frame(CallbackInfo ci) {
        ClientTicks.frame++;
        //? <1.21.10
        FrameSpeed.begin();
    }
    //?}
}
