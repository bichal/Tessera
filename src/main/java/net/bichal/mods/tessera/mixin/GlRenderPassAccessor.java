package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import com.mojang.blaze3d.opengl.GlRenderPipeline;
import org.spongepowered.asm.mixin.gen.Accessor;
*///?}

/** {@code fasterWorld}: reads the active pipeline of a {@code GlRenderPass} after {@code trySetup}. */
//? >=1.21.10 && <26.1 {
/*@Mixin(com.mojang.blaze3d.opengl.GlRenderPass.class)
*///?} else {
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.opengl.GlRenderPass")
//?}
public interface GlRenderPassAccessor {

    //? >=1.21.10 && <26.4 {
    /*@Accessor("pipeline")
    GlRenderPipeline tessera$pipeline();
    *///?}
}
