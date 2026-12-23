package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.VulkanTextures;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
*///?}

/** 26.3 and later: asks for compressed formats as well when the game makes its Vulkan device. */
@Pseudo
@Mixin(targets = "com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets")
public abstract class VulkanFeaturesMixin {

    //? >=26.1 {
    /*@Inject(method = "optionalFeatureSets", at = @At("RETURN"), cancellable = true, require = 0)
    private static void tessera$compression(CallbackInfoReturnable<Set<?>> cir) {
        cir.setReturnValue(VulkanTextures.withCompression(cir.getReturnValue()));
    }
    *///?}
}
