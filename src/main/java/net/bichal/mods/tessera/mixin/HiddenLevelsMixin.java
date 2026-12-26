package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 {
/*import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
*///?}

/**
 * {@code mipStreaming}: the first mip levels of a streamed atlas are not in its texture. From 1.21.6 on the game sets the
 * first level again every time it binds a view of it, from here. Uses {@code @ModifyReturnValue} so the hot path when
 * {@code mipStreaming} is off has zero boxing or {@code CallbackInfoReturnable} allocation. Empty before 1.21.10.
 */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.textures.GpuTextureView", "com.mojang.renderpearl.backend.common.BaseGpuTextureView"}) // the latter from 26.3 on
public abstract class HiddenLevelsMixin {

    //? >=1.21.10 {
    /*// Its presence tells that this was applied.
    @Unique
    private static final boolean tessera$HIDES = true;

    @ModifyReturnValue(method = "baseMipLevel", at = @At("RETURN"))
    private int tessera$first(int original) {
        if (!AtlasStreaming.active()) {
            return original;
        }
        int hidden = AtlasStreaming.hiddenLevels(GlTextures.textureOf(this));
        return Math.max(hidden, original);
    }

    @ModifyReturnValue(method = "mipLevels", at = @At("RETURN"))
    private int tessera$count(int original) {
        if (!AtlasStreaming.active()) {
            return original;
        }
        int hidden = AtlasStreaming.hiddenLevels(GlTextures.textureOf(this));
        return hidden > 0 && original > hidden ? original - hidden : original;
    }
    *///?}
}
