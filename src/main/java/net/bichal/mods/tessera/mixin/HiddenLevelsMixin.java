package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 {
/*import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}

/**
 * {@code mipStreaming}: the first mip levels of a streamed atlas are not in its texture. From 1.21.6 on the game sets the
 * first level again every time it binds a view of it, from here. Empty before.
 */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.textures.GpuTextureView", "com.mojang.renderpearl.backend.common.BaseGpuTextureView"}) // the latter from 26.3 on
public abstract class HiddenLevelsMixin {

    //? >=1.21.10 {
    /*// Its presence tells that this was applied.
    @Unique
    private static final boolean tessera$HIDES = true;

    @Inject(method = "baseMipLevel", at = @At("RETURN"), cancellable = true)
    private void tessera$first(CallbackInfoReturnable<Integer> cir) {
        int hidden = AtlasStreaming.active() ? AtlasStreaming.hiddenLevels(TesseraCompat.textureOf(this)) : 0;
        if (hidden > cir.getReturnValueI()) {
            cir.setReturnValue(hidden);
        }
    }

    @Inject(method = "mipLevels", at = @At("RETURN"), cancellable = true)
    private void tessera$count(CallbackInfoReturnable<Integer> cir) {
        int hidden = AtlasStreaming.active() ? AtlasStreaming.hiddenLevels(TesseraCompat.textureOf(this)) : 0;
        if (hidden > 0 && cir.getReturnValueI() > hidden) {
            cir.setReturnValue(cir.getReturnValueI() - hidden);
        }
    }
    *///?}
}
