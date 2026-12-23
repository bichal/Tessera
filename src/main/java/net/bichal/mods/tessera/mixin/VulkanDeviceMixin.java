package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.VulkanTextures;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.Set;
*///?}

/** 26.2: asks for compressed formats as well when the game makes its Vulkan device. */
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.vulkan.VulkanBackend")
public abstract class VulkanDeviceMixin {

    //? >=26.1 {
    /*@Inject(method = "createDevice(Ljava/util/Collection;Lcom/mojang/blaze3d/vulkan/VulkanPhysicalDevice;Ljava/util/Set;)Lorg/lwjgl/vulkan/VkDevice;",
            at = @At("HEAD"), require = 0)
    private static void tessera$compression(Collection<String> extensions, @Coerce Object physicalDevice, Set<Object> features, CallbackInfoReturnable<?> cir) {
        VulkanTextures.askForCompression(features, physicalDevice);
    }
    *///?}
}
