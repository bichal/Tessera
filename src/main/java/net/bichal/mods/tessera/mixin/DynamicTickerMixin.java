package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compress.DynamicSprites;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A procedural sprite may have a ticker even when it has just one declared frame. */
@Mixin(TextureAtlasSprite.class)
public abstract class DynamicTickerMixin {
    //? <1.21.10 {
    @Inject(method = "createTicker", at = @At("RETURN"))
    private void tessera$rememberTicker(CallbackInfoReturnable<?> callback) {
        if (callback.getReturnValue() != null) {
            DynamicSprites.observe(((TextureAtlasSprite) (Object) this).contents());
        }
    }
    //?}
}
