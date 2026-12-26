//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.EntityBatches;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//? >=1.21
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
//? <1.21
/*import com.mojang.blaze3d.vertex.BufferBuilder;*/
//? >=1.21
import java.util.SequencedMap;
//? <1.21
/*import java.util.Map;*/

/** {@code fasterEntities}: the types of the entities go to {@link EntityBatches}, and any end of the game's batches ends those. */
@Mixin(MultiBufferSource.BufferSource.class)
public abstract class EntityBatchesMixin {

    @Shadow
    @Final
    protected /*? if >=1.21 {*/ SequencedMap<RenderType, ByteBufferBuilder> /*?} else {*/ /*Map<RenderType, BufferBuilder> *//*?}*/ fixedBuffers;

    @Inject(method = "getBuffer", at = @At("HEAD"), cancellable = true)
    private void tessera$batch(RenderType type, CallbackInfoReturnable<VertexConsumer> cir) {
        VertexConsumer batch = EntityBatches.buffer((MultiBufferSource.BufferSource) (Object) this, type, fixedBuffers);
        if (batch != null) {
            cir.setReturnValue(batch);
        }
    }

    @Inject(method = {"endLastBatch", "endBatch()V", "endBatch(Lnet/minecraft/client/renderer/RenderType;)V"}, at = @At("HEAD"))
    private void tessera$draw(CallbackInfo ci) {
        EntityBatches.draw((MultiBufferSource.BufferSource) (Object) this);
    }
}
//?}
