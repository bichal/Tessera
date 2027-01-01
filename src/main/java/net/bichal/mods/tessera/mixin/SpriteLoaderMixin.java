package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.atlas.AtlasFit;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
//? if =1.21.1
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

//? if =1.21.1 {
import com.llamalad7.mixinextras.sugar.Local;
import net.bichal.mods.tessera.atlas.CompactStitcher;
import net.bichal.mods.tessera.atlas.SpriteDeduplication;
import net.minecraft.client.renderer.texture.Stitcher;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
//?}

import java.util.List;
import java.util.concurrent.Executor;

/** {@code animationsInShader} and {@code textureFiltering}: tells which atlas the stitcher works on, which it does not know (see {@link StitcherMixin}). */
@Mixin(SpriteLoader.class)
public abstract class SpriteLoaderMixin {

    @Shadow
    @Final
    //? >=1.21.11 {
    /*private net.minecraft.resources.Identifier location;
    *///?} else
    private net.minecraft.resources.ResourceLocation location;

    @Shadow
    @Final
    private int maxSupportedTextureSize;

    //? if =1.21.1 {
    @Shadow
    @Final
    @Mutable
    private int minWidth;
    @Shadow
    @Final
    @Mutable
    private int minHeight;

    // The original stitcher has all its positions, but no UVs have been assigned yet.
    @ModifyVariable(method = "stitch", ordinal = 0, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/texture/Stitcher;stitch()V"))
    private Stitcher<SpriteContents> tessera$compact(Stitcher<SpriteContents> original,
            List<SpriteContents> sprites, int mipLevel, Executor executor) {
        return Health.guard(Module.LAYOUT, () -> CompactStitcher.choose(location.toString(), original,
                sprites, mipLevel, maxSupportedTextureSize, minWidth, minHeight), original);
    }

    @Inject(method = "stitch", at = @At("RETURN"))
    private void tessera$recordLayout(CallbackInfoReturnable<SpriteLoader.Preparations> callback,
            @Local(ordinal = 0) Stitcher<SpriteContents> stitcher) {
        if (stitcher instanceof CompactStitcher compact) {
            ((SpriteDeduplication.Carrier) (Object) callback.getReturnValue()).tessera$setLayout(compact.layout());
        }
    }
    //?}

    @Inject(method = "stitch", at = @At("HEAD"), cancellable = true)
    private void tessera$stitching(List<SpriteContents> sprites, int mipLevel, Executor executor,
                                   CallbackInfoReturnable<SpriteLoader.Preparations> cir) {
        //? if =1.21.1 {
        if (AtlasShaders.isBlocks(location.toString())) {
            var pages = net.bichal.mods.tessera.atlas.PagedBlocks.stitch(location, sprites, mipLevel,
                    maxSupportedTextureSize, minWidth > maxSupportedTextureSize || minHeight > maxSupportedTextureSize,
                    executor);
            if (pages != null) {
                cir.setReturnValue(pages);
                return;
            }
            // The size a paged atlas had before is not one the game can allocate.
            if (minWidth > maxSupportedTextureSize || minHeight > maxSupportedTextureSize) {
                minWidth = 0;
                minHeight = 0;
            }
        }
        //?}
        Health.guard(Module.SIZES, () -> AtlasFit.beforeStitch(location.toString(), sprites, mipLevel, maxSupportedTextureSize));
        AtlasShaders.stitching(location.toString());
    }

    @Inject(method = "stitch", at = @At("RETURN"))
    private void tessera$stitched(CallbackInfoReturnable<SpriteLoader.Preparations> cir) {
        AtlasShaders.stitching(null);
    }
}
