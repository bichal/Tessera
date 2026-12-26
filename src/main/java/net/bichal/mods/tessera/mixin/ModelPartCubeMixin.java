//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.CubeCompiler;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.Cube.class)
public abstract class ModelPartCubeMixin {

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void tessera$compile(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay, int color, CallbackInfo ci) {
        if (EntityDrawing.fast && CubeCompiler.write(consumer, (ModelPart.Cube) (Object) this,
                pose, light, overlay, color)) {
            ci.cancel();
        }
    }
}
//?}
