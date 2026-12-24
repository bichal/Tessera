package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.ResizableSprite;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code mipmapFilter}: a sprite's mip levels from {@link SpriteMips} instead of the game's generator.
 * And another size for its image, when {@link net.bichal.mods.tessera.atlas.AtlasFit} asks before an atlas is laid out.
 */
@Mixin(SpriteContents.class)
public abstract class SpriteContentsMipsMixin implements ResizableSprite {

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

    //? >=1.21.11 {
    /*@Shadow
    @Final
    private net.minecraft.client.renderer.texture.MipmapStrategy mipmapStrategy;
    @Shadow
    @Final
    private float alphaCutoffBias;
    *///?}

    /** An animation's frames are numbered, not measured: they are the same ones in the image of another size. */
    @Override
    public boolean tessera$shrink(int times) {
        return tessera$resizable() && times > 0
                && tessera$replace(SpriteMips.shrink(originalImage, width, height, times), width >> times, height >> times);
    }

    @Override
    public boolean tessera$enlarge(int factor) {
        return tessera$resizable() && tessera$replace(SpriteMips.enlarge(originalImage, factor), width * factor, height * factor);
    }

    @Unique
    private boolean tessera$resizable() {
        return byMipLevel != null && byMipLevel.length == 1 && byMipLevel[0] == originalImage;
    }

    @Unique
    private boolean tessera$replace(NativeImage image, int newWidth, int newHeight) {
        if (image == null) {
            return false;
        }
        originalImage.close();
        originalImage = image;
        byMipLevel = new NativeImage[]{image};
        width = newWidth;
        height = newHeight;
        return true;
    }

    @Inject(method = "increaseMipLevel", at = @At("HEAD"), cancellable = true)
    private void tessera$filterMips(int mipLevel, CallbackInfo ci) {
        //? >=1.21.11 {
        /*// A resource pack that names a strategy for a texture gets the one it asked for.
        if (alphaCutoffBias != 0.0F || mipmapStrategy != net.minecraft.client.renderer.texture.MipmapStrategy.AUTO) {
            return;
        }
        *///?}
        NativeImage[] levels = Health.<NativeImage[]>guard(Module.MIPMAPS, () -> SpriteMips.generate((SpriteContents) (Object) this, mipLevel), null);
        if (levels != null) {
            byMipLevel = levels;
            ci.cancel();
        }
    }
}
