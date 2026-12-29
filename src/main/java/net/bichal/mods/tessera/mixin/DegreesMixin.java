package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.entity.EntityDrawing;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code fasterEntities}: an angle that is between -180 and 180 already, as nearly all are, is what the game would make of it. Every mob
 * asks three times in every frame, and the remainder of a division takes longer than the rest of it.
 */
@Mixin(Mth.class)
public abstract class DegreesMixin {

    @Inject(method = "wrapDegrees(F)F", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tessera$already(float angle, CallbackInfoReturnable<Float> cir) {
        if (angle >= -180.0F && angle < 180.0F && EntityDrawing.fast) {
            cir.setReturnValue(angle);
        }
    }
}
