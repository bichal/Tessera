package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import com.mojang.blaze3d.opengl.GlBuffer;
import org.spongepowered.asm.mixin.gen.Accessor;
*///?}

/** {@code fasterWorld}: reads the OpenGL buffer handle of a {@code GlBuffer} without widening access. */
//? >=1.21.10 && <26.4 {
/*@Mixin(GlBuffer.class)
*///?} else {
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.opengl.GlBuffer")
//?}
public interface GlBufferAccessor {

    //? >=1.21.10 && <26.4 {
    /*@Accessor("handle")
    int tessera$handle();
    *///?}
}
