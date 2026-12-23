package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.AtlasShaders;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Map;
*///?}

/**
 * What {@link ShaderSourceMixin} does, from 26.3 on: there the game compiles its shaders to SPIR-V, and turns them into text
 * again for OpenGL, under names of its own. Here it has the text of both shaders of a program and is about to compile them.
 */
@Pseudo
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlPipelineRecompiler")
public abstract class PipelineShadersMixin {

    //? >=26.1 {
    /*// Its presence tells that this was applied.
    @Unique
    private static final boolean tessera$REWRITES = true;

    @ModifyVariable(method = "compileProgram", at = @At("HEAD"), argsOnly = true)
    private Map<Object, String> tessera$rewrite(Map<Object, String> sources) {
        return AtlasShaders.rewriteProgram(sources);
    }
    *///?}
}
