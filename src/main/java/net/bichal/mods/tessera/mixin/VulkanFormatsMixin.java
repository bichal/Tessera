package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.VulkanTextures;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}

/**
 * Has the game's Vulkan code make images of a compressed format, which it has no name for, and lets those it only draws
 * with be read back. Empty before 26.1.
 */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.vulkan.VulkanConst", "com.mojang.renderpearl.backend.vulkan.VulkanConst"}) // the latter from 26.3 on
public abstract class VulkanFormatsMixin {

    //? >=26.1 {
    /*/^* Its presence tells that this was applied. ^/
    @Unique
    private static final boolean tessera$READABLE = true;

    @Inject(method = {"textureUsageToVk(ILcom/mojang/blaze3d/GpuFormat;)I", "textureUsageToVk(ILcom/mojang/renderpearl/api/GpuFormat;)I"},
            at = @At("RETURN"), cancellable = true, require = 0)
    private static void tessera$readable(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(VulkanTextures.readable(cir.getReturnValue()));
    }

    @Inject(method = {"toVk(Lcom/mojang/blaze3d/GpuFormat;)I", "toVk(Lcom/mojang/renderpearl/api/GpuFormat;)I"}, at = @At("HEAD"),
            cancellable = true, require = 0)
    private static void tessera$format(CallbackInfoReturnable<Integer> cir) {
        if (VulkanTextures.format() != 0) {
            cir.setReturnValue(VulkanTextures.format());
        }
    }
    *///?}
}
