package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tickers such as CloudFX write each sprite mip directly, bypassing SpriteContents.upload. */
@Mixin(NativeImage.class)
public abstract class DynamicImageMixin {
    //? <1.21.10 {
    @Inject(method = "upload(IIIIIIIZZ)V", at = @At("HEAD"), cancellable = true)
    private void tessera$dynamic(int level, int x, int y, int skipX, int skipY, int width, int height,
                                 boolean mipmap, boolean close, CallbackInfo callback) {
        if (!close && skipX == 0 && skipY == 0 && CompressedAnimationUploader.interceptDynamic(
                (NativeImage) (Object) this, level, x, y, width, height)) {
            callback.cancel();
        }
    }
    //?}
}
