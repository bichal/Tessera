package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compress.AtlasShaders;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** {@code animationsInShader} and {@code textureFiltering}: the same as {@link ShaderSourceMixin} for Sodium and Embeddium, which compile their own shaders. */
@Pseudo
//? <1.21 {
/*@Mixin(targets = "me.jellysquid.mods.sodium.client.gl.shader.ShaderWorkarounds", remap = false) // Embeddium's too
*///?} else {
@Mixin(targets = {
        //? if =1.21.1 {
        "net.irisshaders.iris.gl.shader.ShaderWorkarounds",
        "dev.engine_room.flywheel.backend.gl.GlCompat",
        //?}
        "net.caffeinemc.mods.sodium.client.gl.shader.ShaderWorkarounds",
        "org.embeddedt.embeddium.impl.gl.shader.ShaderWorkarounds"}, remap = false)
//?}
public abstract class SodiumShaderSourceMixin {

    /** Its presence tells {@link ShaderMods} that this was applied. */
    @Unique
    private static final boolean tessera$REWRITES = true;

    @ModifyVariable(method = "safeShaderSource", at = @At("HEAD"), argsOnly = true, require = 0)
    private static CharSequence tessera$rewrite(CharSequence source) {
        return AtlasShaders.rewrite(source.toString());
    }
}
