package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import net.bichal.mods.tessera.frame.DebugCaches;
import net.bichal.mods.tessera.frame.FrameSpeed;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
//?}

/** {@code fasterFrames}: reuse the Biome builder F3 line while the camera stays in the same 4x4x4 quart. */
//? <1.21.10 {
@Mixin(MultiNoiseBiomeSource.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.MultiNoiseBiomeSource")
*///?}
public abstract class DebugBiomeCacheMixin {

    //? <1.21.10 {
    @Unique private DebugCaches.BiomeLine tessera$biomeLine;
    @Unique private int tessera$biomeStart;

    @Inject(method = "addDebugInfo", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$cachedBiome(List<String> info, BlockPos pos, Climate.Sampler sampler, CallbackInfo ci) {
        if (!FrameSpeed.debug || getClass() != (Class<?>) MultiNoiseBiomeSource.class) {
            return;
        }
        DebugCaches.BiomeLine cached = tessera$biomeLine;
        int qx = QuartPos.fromBlock(pos.getX());
        int qy = QuartPos.fromBlock(pos.getY());
        int qz = QuartPos.fromBlock(pos.getZ());
        if (cached != null && cached.matches(sampler, qx, qy, qz)) {
            info.add(cached.line());
            ci.cancel();
            return;
        }
        tessera$biomeStart = info.size();
    }

    @Inject(method = "addDebugInfo", at = @At("RETURN"), require = 0)
    private void tessera$rememberBiome(List<String> info, BlockPos pos, Climate.Sampler sampler, CallbackInfo ci) {
        if (FrameSpeed.debug && getClass() == (Class<?>) MultiNoiseBiomeSource.class
                && info.size() == tessera$biomeStart + 1) {
            tessera$biomeLine = new DebugCaches.BiomeLine(
                    sampler, QuartPos.fromBlock(pos.getX()), QuartPos.fromBlock(pos.getY()), QuartPos.fromBlock(pos.getZ()),
                    info.get(tessera$biomeStart));
        }
    }
    //?}
}
