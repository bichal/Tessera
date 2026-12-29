package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.VulkanShaders;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
*///?}

/** Vulkan, from 26.3 on: whatever is drawn in a render pass finds Tessera's textures there. Empty before 26.1. */
@Pseudo
@Mixin(targets = "com.mojang.renderpearl.frontend.FrontendRenderPass")
public abstract class VulkanPassMixin {

    //? >=26.1 {
    /*/^* Its presence tells that this was applied. ^/
    @Unique
    private static final boolean tessera$GIVES = true;

    @Inject(method = "<init>*", at = @At("RETURN"), require = 0)
    private void tessera$give(CallbackInfo ci) {
        VulkanShaders.give(this);
    }
    *///?}
}
