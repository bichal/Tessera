package net.bichal.mods.tessera.mixin;

import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import net.bichal.mods.tessera.mesh.FastTintCache;
import net.bichal.mods.tessera.mesh.MeshBuilding;
import net.minecraft.client.color.block.BlockTintCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code fasterWorld}: routes {@link ClientLevel#getBlockTint} through {@link FastTintCache}, caching the
 * three built-in resolver entries to avoid scanning {@code tintCaches} per block.
 */
@Mixin(ClientLevel.class)
public abstract class BiomeTintLevelMixin {

    @Shadow
    @Final
    private Object2ObjectArrayMap<ColorResolver, BlockTintCache> tintCaches;

    @Unique
    private BlockTintCache tessera$grassCache;

    @Unique
    private BlockTintCache tessera$foliageCache;

    @Unique
    private BlockTintCache tessera$waterCache;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void tessera$initTintCaches(CallbackInfo ci) {
        this.tessera$grassCache = this.tintCaches.get(BiomeColors.GRASS_COLOR_RESOLVER);
        this.tessera$foliageCache = this.tintCaches.get(BiomeColors.FOLIAGE_COLOR_RESOLVER);
        this.tessera$waterCache = this.tintCaches.get(BiomeColors.WATER_COLOR_RESOLVER);
        MeshBuilding.refresh();
    }

    @Inject(method = "clearTintCaches", at = @At("HEAD"), require = 0)
    private void tessera$refreshOnClear(CallbackInfo ci) {
        MeshBuilding.refresh();
    }

    @Inject(method = "getBlockTint", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$fastBlockTint(BlockPos pos, ColorResolver resolver, CallbackInfoReturnable<Integer> cir) {
        if (!MeshBuilding.active()) {
            return;
        }
        BlockTintCache cache;
        if (resolver == BiomeColors.GRASS_COLOR_RESOLVER) {
            cache = this.tessera$grassCache;
        } else if (resolver == BiomeColors.FOLIAGE_COLOR_RESOLVER) {
            cache = this.tessera$foliageCache;
        } else if (resolver == BiomeColors.WATER_COLOR_RESOLVER) {
            cache = this.tessera$waterCache;
        } else {
            // Other resolvers can have a source of their own, or ask for another tint recursively.
            return;
        }
        if (cache instanceof FastTintCache fast) {
            cir.setReturnValue(fast.tessera$getColor(pos, (ClientLevel) (Object) this, resolver));
        }
    }
}
