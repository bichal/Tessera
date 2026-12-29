package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.VulkanShaders;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}

/** Vulkan, from 26.3 on: Tessera's textures are made before anything is drawn, as they cannot be in the middle of it. Empty before 26.1. */
@Pseudo
@Mixin(targets = "com.mojang.renderpearl.frontend.FrontendCommandEncoder")
public abstract class VulkanEncoderMixin {

    //? >=26.1 {
    /*/^* Its presence tells that this was applied. ^/
    @Unique
    private static final boolean tessera$PREPARES = true;

    @Inject(method = "createRenderPass(Lcom/mojang/renderpearl/api/commands/RenderPassDescriptor;)Lcom/mojang/renderpearl/api/commands/RenderPass;",
            at = @At("HEAD"), require = 0)
    private void tessera$prepare(CallbackInfoReturnable<Object> cir) {
        VulkanShaders.prepare();
    }
    *///?}
}
