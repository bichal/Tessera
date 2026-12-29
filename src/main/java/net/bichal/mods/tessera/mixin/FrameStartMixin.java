package net.bichal.mods.tessera.mixin;

//? <1.21.10 {
import net.bichal.mods.tessera.entity.EntityBatches;
//?}
import net.bichal.mods.tessera.frame.FrameSpeed;
import net.bichal.mods.tessera.world.ClientTicks;
//? <1.21.11 {
import net.bichal.mods.tessera.world.NearbyBiomes;
//?}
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
        // What an error, which another mod kept from ending the game, may have left in the middle.
        NearbyBiomes.frame();
        //? <1.21.10 {
        EntityBatches.end();
        FrameSpeed.begin();
        //?}
    }
    //?}
}
