package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import org.spongepowered.asm.mixin.Mixin;

//? <1.21.11 {
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//?}

//? >=1.21.10 && <1.21.11 {
/*import com.mojang.blaze3d.textures.GpuTexture;
*///?}

/**
 * Up to 1.21.10 the game blends interpolated sprites on the CPU, every pixel of every mip level each tick,
 * and uploads the result. On a compressed atlas that blend is encoded already and found by its frames and
 * progress, so the pixels are not needed: Tessera writes its blocks instead, and the game's work is skipped.
 *
 * <p>From 1.21.11 the GPU blends them (see {@code TextureAtlasUploadMixin}); this mixin has nothing to do.
 */
//? <1.21.11 {
@Mixin(targets = "net.minecraft.client.renderer.texture.SpriteContents$InterpolationData")
//?} else
/*@Mixin(net.minecraft.client.renderer.texture.SpriteContents.class)*/
public abstract class SpriteBlendMixin {

    //? <1.21.11 {
    /** The sprite this belongs to: the enclosing instance, whose field has no name to shadow. */
    @Unique
    private SpriteContents tessera$sprite;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessera$keepSprite(SpriteContents sprite, CallbackInfo ci) {
        tessera$sprite = sprite;
    }

    @Unique
    private void tessera$blend(int x, int y, Object ticker, CallbackInfo ci) {
        SpriteTickerAccessor position = (SpriteTickerAccessor) ticker;
        if (Health.guard(Module.ANIMATIONS, () -> CompressedAnimationUploader.uploadBlend(tessera$sprite, position.tessera$frame(),
                position.tessera$subFrame(), x, y), CompressedAnimationUploader.cycling())) {
            ci.cancel();
        }
    }
    //?}

    //? <1.21.10 {
    @Inject(method = "uploadInterpolatedFrame", at = @At("HEAD"), cancellable = true)
    private void tessera$uploadBlend(int x, int y, @Coerce Object ticker, CallbackInfo ci) {
        tessera$blend(x, y, ticker, ci);
    }
    //?} else if <1.21.11 {
    /*@Inject(method = "uploadInterpolatedFrame", at = @At("HEAD"), cancellable = true)
    private void tessera$uploadBlend(int x, int y, @Coerce Object ticker, GpuTexture texture, CallbackInfo ci) {
        tessera$blend(x, y, ticker, ci);
    }
    *///?}
}
