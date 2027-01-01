package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tickers such as CloudFX write each sprite mip directly, bypassing SpriteContents.upload. */
@Mixin(NativeImage.class)
public abstract class DynamicImageMixin {
    //? <1.21.10 {
    // One jar spans both signatures. Require one working hook across the pair.
    @Group(name = "tesseraDynamicUpload", min = 1)
    // The overload the shorter ones of 1.20.x and 1.21.1 end in, so that calls of any of them pass here.
    @Inject(method = "upload(IIIIIIIZZZZ)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$dynamic(int level, int x, int y, int skipX, int skipY, int width, int height,
                                 boolean blur, boolean clamp, boolean mipmap, boolean close, CallbackInfo callback) {
        tessera$capture(level, x, y, skipX, skipY, width, height, close, callback);
    }

    //? if >=1.21 {
    // 1.20.x has no short overload, and Forge's Mixin would bind this to upload(IIIZ)V by its name.
    // The short overload is absent from the compile-time mappings. Include Fabric intermediary explicitly.
    @Group(name = "tesseraDynamicUpload", min = 1)
    @Inject(method = {"upload(IIIIIIIZ)V", "method_22619(IIIIIIIZ)V"}, remap = false,
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$shortUpload(int level, int x, int y, int skipX, int skipY, int width, int height,
                                     boolean close, CallbackInfo callback) {
        tessera$capture(level, x, y, skipX, skipY, width, height, close, callback);
    }
    //?}

    @org.spongepowered.asm.mixin.Unique
    private void tessera$capture(int level, int x, int y, int skipX, int skipY, int width, int height,
                                 boolean close, CallbackInfo callback) {
        if (!close && skipX == 0 && skipY == 0 && CompressedAnimationUploader.interceptDynamic(
                (NativeImage) (Object) this, level, x, y, width, height)) {
            callback.cancel();
        }
    }
    //?}
}
