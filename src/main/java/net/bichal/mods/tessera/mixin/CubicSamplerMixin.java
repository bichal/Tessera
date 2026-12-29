//? <1.21.11 {
package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.NearbyBiomes;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@code fasterWorld}: the colours of the sky and the fog, mixed by {@link NearbyBiomes#mix} from one colour for each biome. */
@Mixin(CubicSampler.class)
public abstract class CubicSamplerMixin {

    @Inject(method = "gaussianSampleVec3", at = @At("HEAD"), cancellable = true)
    private static void tessera$mix(Vec3 at, CubicSampler.Vec3Fetcher colors, CallbackInfoReturnable<Vec3> cir) {
        Vec3 mixed = NearbyBiomes.mix(at, colors);
        if (mixed != null) {
            cir.setReturnValue(mixed);
        }
    }
}
//?}
