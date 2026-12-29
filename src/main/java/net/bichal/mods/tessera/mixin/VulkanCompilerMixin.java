package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.bichal.mods.tessera.compress.VulkanShaders;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.ByteBuffer;
*///?}

/** Vulkan, from 26.3 on: every shader the game compiles passes through here as text. Empty before 26.1. */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.pipeline.GlslCompiler", "com.mojang.renderpearl.frontend.shaders.GlslCompiler"})
public abstract class VulkanCompilerMixin {

    //? >=26.1 {
    /*/^* Its presence tells that this was applied. ^/
    @Unique
    private static final boolean tessera$REWRITES = true;

    @WrapOperation(method = "compileToSpv*", at = @At(value = "INVOKE", remap = false,
            target = "Lorg/lwjgl/util/shaderc/Shaderc;shaderc_compile_into_spv(JLjava/nio/ByteBuffer;ILjava/nio/ByteBuffer;Ljava/nio/ByteBuffer;J)J"), require = 0)
    private long tessera$rewrite(long compiler, ByteBuffer source, int kind, ByteBuffer file, ByteBuffer entry, long options, Operation<Long> compile) {
        return VulkanShaders.compile(source, kind, text -> compile.call(compiler, text, kind, file, entry, options));
    }
    *///?}
}
