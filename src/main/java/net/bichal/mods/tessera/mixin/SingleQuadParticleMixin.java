//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.ParticleCompiler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code fasterEntities}: a particle written in one step. */
@Mixin(SingleQuadParticle.class)
public abstract class SingleQuadParticleMixin extends Particle {

    protected SingleQuadParticleMixin(ClientLevel level, double x, double y, double z) {
        super(level, x, y, z);
    }

    @Shadow public abstract float getQuadSize(float partialTicks);
    @Shadow protected abstract float getU0();
    @Shadow protected abstract float getU1();
    @Shadow protected abstract float getV0();
    @Shadow protected abstract float getV1();

    @Inject(method = "renderRotatedQuad(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lorg/joml/Quaternionf;FFFF)V", at = @At("HEAD"), cancellable = true)
    private void tessera$write(VertexConsumer buffer, Quaternionf rotation, float x, float y, float z, float partialTicks, CallbackInfo ci) {
        DirectVertexWriter out = EntityDrawing.fast ? DirectVertexWriter.particle(buffer) : null;
        if (out != null && rotation.getClass() == Quaternionf.class) {
            float size = getQuadSize(partialTicks);
            float u0 = getU0(), u1 = getU1(), v0 = getV0(), v1 = getV1();
            int light = getLightColor(partialTicks);
            ParticleCompiler.write(out, rotation, x, y, z, size, u0, u1, v0, v1, rCol, gCol, bCol, alpha, light);
            ci.cancel();
        }
    }
}
//?}
