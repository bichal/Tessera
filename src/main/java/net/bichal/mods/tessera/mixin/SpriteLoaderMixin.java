package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compress.AtlasShaders;
import net.minecraft.client.renderer.texture.SpriteLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@code animationsInShader} and {@code textureFiltering}: tells which atlas the stitcher works on, which it does not know (see {@link StitcherMixin}). */
@Mixin(SpriteLoader.class)
public abstract class SpriteLoaderMixin {

    @Shadow
    @Final
    //? >=1.21.11 {
    /*private net.minecraft.resources.Identifier location;
    *///?} else
    private net.minecraft.resources.ResourceLocation location;

    @Inject(method = "stitch", at = @At("HEAD"))
    private void tessera$stitching(CallbackInfoReturnable<SpriteLoader.Preparations> cir) {
        AtlasShaders.stitching(location.toString());
    }

    @Inject(method = "stitch", at = @At("RETURN"))
    private void tessera$stitched(CallbackInfoReturnable<SpriteLoader.Preparations> cir) {
        AtlasShaders.stitching(null);
    }
}
