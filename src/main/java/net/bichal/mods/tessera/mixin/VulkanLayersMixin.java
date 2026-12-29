package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.VulkanTextures;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
*///?}

/** Lets Tessera read back any side of a cube map: the game's Vulkan code only copies the first layer of an image. Empty before 26.1. */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.vulkan.VulkanCommandEncoder", "com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder"}) // the latter from 26.3 on
public abstract class VulkanLayersMixin {

    //? >=26.1 {
    /*/^* Its presence tells that this was applied. ^/
    @Unique
    private static final boolean tessera$LAYERS = true;

    @ModifyArg(method = "copyTextureToBuffer*", at = @At(value = "INVOKE", remap = false,
            target = "Lorg/lwjgl/vulkan/VkImageSubresourceLayers;baseArrayLayer(I)Lorg/lwjgl/vulkan/VkImageSubresourceLayers;"), require = 0)
    private int tessera$layer(int layer) {
        return VulkanTextures.layer(layer);
    }
    *///?}
}
