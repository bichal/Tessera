package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import net.bichal.mods.tessera.frame.DebugCaches;
import net.bichal.mods.tessera.frame.FrameSpeed;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
//?}

/** {@code fasterFrames}: reuse the NoiseRouter F3 line while the camera stays in the same block. */
//? <1.21.10 {
@Mixin(NoiseBasedChunkGenerator.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator")
*///?}
public abstract class DebugNoiseCacheMixin {

    //? <1.21.10 {
    @Unique private DebugCaches.NoiseLine tessera$noiseLine;
    @Unique private int tessera$noiseStart;

    @Inject(method = "addDebugScreenInfo", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$cachedNoise(List<String> info, RandomState random, BlockPos pos, CallbackInfo ci) {
        if (!FrameSpeed.debug || getClass() != (Class<?>) NoiseBasedChunkGenerator.class) {
            return;
        }
        DebugCaches.NoiseLine cached = tessera$noiseLine;
        if (cached != null && cached.matches(random, pos.getX(), pos.getY(), pos.getZ())) {
            info.add(cached.line());
            ci.cancel();
            return;
        }
        tessera$noiseStart = info.size();
    }

    @Inject(method = "addDebugScreenInfo", at = @At("RETURN"), require = 0)
    private void tessera$rememberNoise(List<String> info, RandomState random, BlockPos pos, CallbackInfo ci) {
        if (FrameSpeed.debug && getClass() == (Class<?>) NoiseBasedChunkGenerator.class
                && info.size() == tessera$noiseStart + 1) {
            tessera$noiseLine = new DebugCaches.NoiseLine(random, pos.getX(), pos.getY(), pos.getZ(), info.get(tessera$noiseStart));
        }
    }
    //?}
}
