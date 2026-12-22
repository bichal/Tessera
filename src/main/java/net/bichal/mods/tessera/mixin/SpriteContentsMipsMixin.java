package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code mipmapFilter}: a sprite's mip levels from {@link SpriteMips} instead of the game's generator, and
 * {@code maxTextureResolution}: a sprite larger than that is made smaller before anything has seen it.
 */
@Mixin(SpriteContents.class)
public abstract class SpriteContentsMipsMixin {

    @Shadow
    NativeImage[] byMipLevel;
    @Shadow
    @Final
    @Mutable
    private NativeImage originalImage;
    @Shadow
    @Final
    @Mutable
    int width;
    @Shadow
    @Final
    @Mutable
    int height;
    @Shadow
    @Final
    //? >=1.21.11 {
    /*private net.minecraft.resources.Identifier name;
    *///?} else
    private net.minecraft.resources.ResourceLocation name;

    //? >=1.21.11 {
    /*@Shadow
    @Final
    private net.minecraft.client.renderer.texture.MipmapStrategy mipmapStrategy;
    @Shadow
    @Final
    private float alphaCutoffBias;
    *///?}

    /** An animation's frames are numbered, not measured: they are the same ones in the smaller image. */
    @Inject(method = "<init>*", at = @At("RETURN"))
    private void tessera$limitSize(CallbackInfo ci) {
        int times = byMipLevel == null || byMipLevel.length != 1 ? 0 : SpriteMips.halvings(name.getPath(), width, height);
        NativeImage small = times == 0 ? null : SpriteMips.shrink(originalImage, width, height, times);
        if (small != null) {
            originalImage.close();
            originalImage = small;
            byMipLevel = new NativeImage[]{small};
            width >>= times;
            height >>= times;
        }
    }

    @Inject(method = "increaseMipLevel", at = @At("HEAD"), cancellable = true)
    private void tessera$filterMips(int mipLevel, CallbackInfo ci) {
        //? >=1.21.11 {
        /*// A resource pack that names a cutout strategy for a texture gets the one it asked for.
        if (alphaCutoffBias != 0.0F || mipmapStrategy == net.minecraft.client.renderer.texture.MipmapStrategy.STRICT_CUTOUT
                || mipmapStrategy == net.minecraft.client.renderer.texture.MipmapStrategy.DARK_CUTOUT) {
            return;
        }
        *///?}
        NativeImage[] levels = SpriteMips.generate((SpriteContents) (Object) this, mipLevel);
        if (levels != null) {
            byMipLevel = levels;
            ci.cancel();
        }
    }
}
