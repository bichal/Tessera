package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.atlas.AtlasFit;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.concurrent.Executor;

/** {@code animationsInShader} and {@code textureFiltering}: tells which atlas the stitcher works on, which it does not know (see {@link StitcherMixin}). */
@Mixin(SpriteLoader.class)
public abstract class SpriteLoaderMixin {

    @Shadow
    @Final
    //? >=1.21.11 {
    /*private net.minecraft.resources.Identifier location;
    *///?} else
    private net.minecraft.resources.ResourceLocation location;

    @Shadow
    @Final
    private int maxSupportedTextureSize;

    @Inject(method = "stitch", at = @At("HEAD"))
    private void tessera$stitching(List<SpriteContents> sprites, int mipLevel, Executor executor,
                                   CallbackInfoReturnable<SpriteLoader.Preparations> cir) {
        Health.guard(Module.SIZES, () -> AtlasFit.beforeStitch(location.toString(), sprites, mipLevel, maxSupportedTextureSize));
        AtlasShaders.stitching(location.toString());
    }

    @Inject(method = "stitch", at = @At("RETURN"))
    private void tessera$stitched(CallbackInfoReturnable<SpriteLoader.Preparations> cir) {
        AtlasShaders.stitching(null);
    }
}
