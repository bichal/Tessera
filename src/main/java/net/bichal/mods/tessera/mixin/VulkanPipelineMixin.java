package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.bichal.mods.tessera.compress.VulkanShaders;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
*///?}

/** Vulkan, from 26.3 on: the shaders of a pipeline may read Tessera's textures. Empty before 26.1. */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.pipeline.PipelineBuilder", "com.mojang.renderpearl.frontend.shaders.PipelineBuilder"})
public abstract class VulkanPipelineMixin {

    //? >=26.1 {
    /*/^* Its presence tells that this was applied. ^/
    @Unique
    private static final boolean tessera$LISTS = true;

    @ModifyExpressionValue(method = "generateBackendCreateInfo*", at = @At(value = "INVOKE", remap = false,
            target = "Lcom/mojang/renderpearl/api/pipeline/BindGroupLayout;flattenUniforms(Ljava/util/List;)Ljava/util/List;"), require = 0)
    private List<Object> tessera$list(List<Object> described) {
        return VulkanShaders.withOurs(described);
    }
    *///?}
}
