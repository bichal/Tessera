//? =1.21.11 || >=26.4 {
/*package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.ParticleCompiler;
//? >=26.4 {
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
//?} else
/^import net.minecraft.client.renderer.state.QuadParticleRenderState;^/
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.function.Function;

@Mixin(QuadParticleRenderState.class)
public abstract class QuadParticleStateMixin {

    @Unique private Object tessera$layer;
    @Unique private Object tessera$storage;

    // Runs of identical layers are common. The map still chooses the storage for the first particle of each run.
    @WrapOperation(method = "add", at = @At(value = "INVOKE",
            target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"))
    private Object tessera$storage(Map<?, ?> map, Object layer, Function<?, ?> create, Operation<Object> original) {
        if (!EntityDrawing.fast) {
            return original.call(map, layer, create);
        }
        if (layer == tessera$layer && tessera$storage != null) {
            return tessera$storage;
        }
        Object storage = original.call(map, layer, create);
        tessera$layer = layer;
        return tessera$storage = storage;
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private void tessera$clear(CallbackInfo ci) {
        tessera$layer = tessera$storage = null;
    }

    @Inject(method = "renderRotatedQuad", at = @At("HEAD"), cancellable = true)
    private void tessera$quad(VertexConsumer consumer, float x, float y, float z, float rx, float ry, float rz, float rw,
                              float size, float u0, float u1, float v0, float v1, int color, int light, CallbackInfo ci) {
        if (EntityDrawing.fast) {
            DirectVertexWriter out = DirectVertexWriter.particle(consumer);
            if (out != null) {
                ParticleCompiler.write(out, x, y, z, rx, ry, rz, rw, size, u0, u1, v0, v1, color, light);
                ci.cancel();
            }
        }
    }
}
*///?}
