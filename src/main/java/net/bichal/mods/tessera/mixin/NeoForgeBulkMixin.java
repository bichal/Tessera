//? if neoforge && >=1.21 && <1.21.11 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.bichal.mods.tessera.entity.QuadCompiler;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.neoforged.neoforge.client.extensions.IVertexConsumerExtension;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** NeoForge items have a third entry point that also supplies the baked colour flag. */
@Mixin(value = IVertexConsumerExtension.class, remap = false)
public interface NeoForgeBulkMixin {

    @Inject(method = "putBulkData", at = @At("HEAD"), cancellable = true)
    private void tessera$item(PoseStack.Pose pose, BakedQuad quad, float r, float g, float b, float a,
                              int light, int overlay, boolean tinted, CallbackInfo ci) {
        if (EntityDrawing.fast && this instanceof VertexConsumer consumer
                && QuadCompiler.write(DirectVertexWriter.model(consumer), pose, quad, null, r, g, b, a, null, light, overlay, tinted)) {
            ci.cancel();
        }
    }
}
//?}
