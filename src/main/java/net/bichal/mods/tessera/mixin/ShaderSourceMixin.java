package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compress.AtlasShaders;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

/**
 * {@code animationsInShader} and {@code textureFiltering}: every shader the game compiles passes through here as text. Where this does not
 * apply (from 26.3 on it is {@link PipelineShadersMixin} that does), no shader is rewritten and the settings stay off.
 * The game's own names, on Fabric too: these classes are not obfuscated.
 */
@Pseudo
//? >=1.21.10 {
/*@Mixin(targets = "com.mojang.blaze3d.opengl.GlStateManager")
*///?} else
@Mixin(targets = "com.mojang.blaze3d.platform.GlStateManager")
public abstract class ShaderSourceMixin {

    //? <1.21.10 {
    /** Up to 1.21.1. */
    @ModifyVariable(method = "glShaderSource(ILjava/util/List;)V", at = @At("HEAD"),
            argsOnly = true, require = 0, remap = false)
    private static List<String> tessera$rewriteParts(List<String> source) {
        String whole = String.join("", source);
        String rewritten = AtlasShaders.rewrite(whole);
        return rewritten.equals(whole) ? source : List.of(rewritten);
    }
    //?}

    //? >=1.21 {
    @ModifyVariable(method = "glShaderSource(ILjava/lang/String;)V", at = @At("HEAD"),
            argsOnly = true, require = 0, remap = false)
    private static String tessera$rewrite(String source) {
        return AtlasShaders.rewrite(source);
    }
    //?}
}
