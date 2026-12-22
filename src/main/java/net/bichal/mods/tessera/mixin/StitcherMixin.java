package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.Stitcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Notices that a reload has begun (see {@link LooseTextures#reloadStarted}), and implements
 * {@code trimAtlases}: the stitcher only ever doubles an atlas, so one whose sprites end just past a power of
 * two is almost half empty (a 128x pack's block atlas: 8192 texels wide for sprites that end at 4496). The
 * size it gives is where they end instead. No sprite moves; their texture coordinates are worked out
 * afterwards, from that size.
 *
 * <p>Not in {@code stitch}, which ModernFix replaces with its own.
 */
@Mixin(Stitcher.class)
public abstract class StitcherMixin<T extends Stitcher.Entry> {

    @Shadow
    @Final
    private int mipLevel;

    @Shadow
    public abstract void gatherSprites(Stitcher.SpriteLoader<T> loader);

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessera$reloadStarted(CallbackInfo ci) {
        LooseTextures.reloadStarted();
    }

    @Inject(method = "getWidth", at = @At("RETURN"), cancellable = true)
    private void tessera$trimWidth(CallbackInfoReturnable<Integer> cir) {
        if (Config.get(Config.TRIM_ATLASES)) {
            cir.setReturnValue(tessera$trimmed(cir.getReturnValueI(), true));
        }
    }

    @Inject(method = "getHeight", at = @At("RETURN"), cancellable = true)
    private void tessera$trimHeight(CallbackInfoReturnable<Integer> cir) {
        if (Config.get(Config.TRIM_ATLASES)) {
            cir.setReturnValue(tessera$trimmed(cir.getReturnValueI(), false));
        }
    }

    @Unique
    private int tessera$trimmed(int size, boolean width) {
        int[] end = new int[1];
        //? >=1.21.11 {
        /*gatherSprites((sprite, x, y, padding) -> end[0] = Math.max(end[0],
                (width ? x + sprite.width() : y + sprite.height()) + 2 * padding));
        *///?} else {
        gatherSprites((sprite, x, y) -> end[0] = Math.max(end[0], width ? x + sprite.width() : y + sprite.height()));
        //?}
        if (end[0] == 0) {
            return size; // nothing placed yet
        }
        // Whole 4x4 blocks at every mip level, so no level ends in a partial one.
        int unit = 4 << mipLevel;
        return Math.min(size, (end[0] + unit - 1) / unit * unit);
    }
}
