//? >=1.21 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
//? >=26.1
/*import com.mojang.blaze3d.vertex.QuadInstance;*/
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.bichal.mods.tessera.entity.QuadCompiler;
//? if >=26.1 {
/*import net.minecraft.client.resources.model.geometry.BakedQuad;
*///?} else {
import net.minecraft.client.renderer.block.model.BakedQuad;
//?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VertexConsumer.class)
public interface VertexConsumerBulkMixin {

    //? if >=26.1 {
    /*@Inject(method = "putBakedQuad", at = @At("HEAD"), cancellable = true)
    private void tessera$quad(PoseStack.Pose pose, BakedQuad quad, QuadInstance instance, CallbackInfo ci) {
        if (EntityDrawing.fast && QuadCompiler.write(DirectVertexWriter.model((VertexConsumer) this), pose, quad, instance)) {
            ci.cancel();
        }
    }
    *///?} else {
    @Inject(method = "putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;FFFFII)V",
            at = @At("HEAD"), cancellable = true)
    private void tessera$uniform(PoseStack.Pose pose, BakedQuad quad, float r, float g, float b, float a,
                                 int light, int overlay, CallbackInfo ci) {
        if (EntityDrawing.fast && QuadCompiler.write(DirectVertexWriter.model((VertexConsumer) this), pose, quad,
                null, r, g, b, a, null, light, overlay/*? if <1.21.11 {*/, false/*?}*/)) {
            ci.cancel();
        }
    }

    @Inject(method = "putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFFF[II"
            + /*? if >=1.21.11 {*//*")V"*//*?} else {*/ "Z)V" /*?}*/, at = @At("HEAD"), cancellable = true)
    private void tessera$bulk(PoseStack.Pose pose, BakedQuad quad, float[] brightness, float r, float g, float b, float a,
                              int[] lights, int overlay/*? if <1.21.11 {*/, boolean tinted/*?}*/, CallbackInfo ci) {
        if (EntityDrawing.fast && brightness != null && lights != null
                && QuadCompiler.write(DirectVertexWriter.model((VertexConsumer) this), pose, quad,
                brightness, r, g, b, a, lights, 0, overlay/*? if <1.21.11 {*/, tinted/*?}*/)) {
            ci.cancel();
        }
    }
    //?}
}
//?}
