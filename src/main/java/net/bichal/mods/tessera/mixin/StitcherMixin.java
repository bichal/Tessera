package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.TextureFiltering;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.Stitcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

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
    @Final
    private int maxHeight;

    @Shadow
    public abstract int getWidth();

    @Shadow
    public abstract void gatherSprites(Stitcher.SpriteLoader<T> loader);

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessera$reloadStarted(CallbackInfo ci) {
        Health.always(Module.LOOSE_TEXTURES, LooseTextures::reloadStarted);
    }

    @Inject(method = "getWidth", at = @At("RETURN"), cancellable = true)
    private void tessera$trimWidth(CallbackInfoReturnable<Integer> cir) {
        if (Config.get(Config.TRIM_ATLASES)) {
            cir.setReturnValue(tessera$trimmed(cir.getReturnValueI(), true));
        }
    }

    @Inject(method = "getHeight", at = @At("RETURN"), cancellable = true)
    private void tessera$trimHeight(CallbackInfoReturnable<Integer> cir) {
        int withFrames = Health.guard(Module.SHADERS, this::tessera$heightWithFrames, 0);
        int height = withFrames > 0 ? withFrames
                : Config.get(Config.TRIM_ATLASES) ? tessera$trimmed(cir.getReturnValueI(), false) : cir.getReturnValueI();
        int plain = height, width = getWidth();
        height = Health.guard(Module.SHADERS, () -> TextureFiltering.height(width, plain, mipLevel, maxHeight), plain);
        if (height != cir.getReturnValueI()) {
            cir.setReturnValue(height);
        }
    }

    /** {@code animationsInShader}: the atlas with room below its sprites for the frames of its animations, or 0. */
    @Unique
    private int tessera$heightWithFrames() {
        if (!ShaderAnimations.enabled()) {
            return 0;
        }
        List<ShaderAnimations.Placed> sprites = new ArrayList<>();
        //? >=1.21.11 {
        /*gatherSprites((sprite, x, y, padding) -> tessera$place(sprites, sprite, x, y, padding));
        *///?} else
        gatherSprites((sprite, x, y) -> tessera$place(sprites, sprite, x, y, 0));
        return sprites.isEmpty() ? 0 : ShaderAnimations.extendedHeight(sprites, getWidth(), mipLevel, maxHeight);
    }

    @Unique
    private static void tessera$place(List<ShaderAnimations.Placed> sprites, Object sprite, int x, int y, int padding) {
        if (sprite instanceof SpriteContents contents) {
            sprites.add(new ShaderAnimations.Placed(contents, x, y, padding));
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
