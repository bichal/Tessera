//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexBuffer;
import net.bichal.mods.tessera.entity.EntityBatches;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code fasterEntities}: finds the renderers of entities that draw without the game's buffers ({@link EntityBatches#drawnAtOnce}). */
@Mixin(VertexBuffer.class)
public abstract class DrawnAtOnceMixin {

    @Inject(method = "draw", at = @At("HEAD"))
    private void tessera$drawn(CallbackInfo ci) {
        EntityBatches.drawnAtOnce();
    }
}
//?}
