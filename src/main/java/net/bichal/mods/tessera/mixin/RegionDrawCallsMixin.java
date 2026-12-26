package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.opengl.GlRenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.bichal.mods.tessera.world.RegionalPass;
import net.bichal.mods.tessera.world.SectionRegions;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collection;
//? <26.1 {
import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlRenderPass;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import org.spongepowered.asm.mixin.Shadow;
//?} else {
/^import com.mojang.blaze3d.systems.RenderPassBackend;
import org.spongepowered.asm.mixin.injection.Coerce;
import java.lang.reflect.Method;^/
//?}
*///?}

/** {@code fasterWorld}: intercepts {@code GlCommandEncoder.executeDrawMultiple} for regional terrain multi-draws on 1.21.6–26.1. */
//? >=1.21.10 && <26.1 {
/*@Mixin(com.mojang.blaze3d.opengl.GlCommandEncoder.class)
*///?} else {
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
//?}
public abstract class RegionDrawCallsMixin /*? if >=1.21.10 && <26.4 {*/ /*implements RegionalPass.Encoder *//*?}*/ {

    //? >=1.21.10 && <26.4 {
    /*//? <26.1 {
    @Shadow
    private void drawFromBuffers(GlRenderPass renderPass, int firstIndex, int index, int indexCount,
                                 VertexFormat.IndexType indexType, GlRenderPipeline pipeline, int primCount) {
    }

    @WrapOperation(method = "executeDrawMultiple", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/opengl/GlCommandEncoder;trySetup(Lcom/mojang/blaze3d/opengl/GlRenderPass;Ljava/util/Collection;)Z"))
    private boolean tessera$regional(GlCommandEncoder encoder, GlRenderPass pass, Collection<String> uniforms,
                                     Operation<Boolean> original,
                                     @Local(argsOnly = true) GpuBuffer seqBuffer,
                                     @Local(argsOnly = true) VertexFormat.IndexType seqType) {
        boolean ready = original.call(encoder, pass, uniforms);
        if (SectionRegions.drawing() && ready) {
            return SectionRegions.drawActive(pass, buffers -> tessera$drawFallback(pass, buffers, seqBuffer, seqType));
        }
        return ready;
    }

    @Unique
    private void tessera$drawFallback(GlRenderPass pass, SectionBuffers buffers, GpuBuffer seqBuffer, VertexFormat.IndexType seqType) {
        GpuBuffer ib = buffers.getIndexBuffer();
        VertexFormat.IndexType type = ib == null ? (seqType == null ? VertexFormat.IndexType.SHORT : seqType) : buffers.getIndexType();
        pass.setIndexBuffer(ib == null ? seqBuffer : ib, type);
        pass.setVertexBuffer(0, buffers.getVertexBuffer());
        this.drawFromBuffers(pass, 0, 0, buffers.getIndexCount(), type, ((GlRenderPassAccessor) pass).tessera$pipeline(), 1);
    }
    //?} else {
    /^@Unique
    private static Method tessera$drawMethod;

    @WrapOperation(method = "executeDrawMultiple", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/opengl/GlCommandEncoder;trySetup(Lcom/mojang/blaze3d/opengl/GlRenderPass;Ljava/util/Collection;)Z"))
    private boolean tessera$regional(@Coerce Object encoder, @Coerce Object pass, Collection<String> uniforms,
                                     Operation<Boolean> original,
                                     @Local(argsOnly = true) GpuBuffer seqBuffer,
                                     @Local(argsOnly = true) VertexFormat.IndexType seqType) {
        boolean ready = original.call(encoder, pass, uniforms);
        if (SectionRegions.drawing() && ready) {
            return SectionRegions.drawActive(pass, fb -> tessera$drawFallback(pass, fb, seqBuffer, seqType));
        }
        return ready;
    }

    @Unique
    private void tessera$drawFallback(Object pass, SectionRegions.FallbackDraw fb, GpuBuffer seqBuffer, VertexFormat.IndexType seqType) {
        GpuBuffer ib = fb.indexBuffer();
        VertexFormat.IndexType type = ib == null ? (seqType == null ? VertexFormat.IndexType.SHORT : seqType) : fb.indexType();
        RenderPassBackend backend = (RenderPassBackend) pass;
        backend.setIndexBuffer(ib == null ? seqBuffer : ib, type);
        backend.setVertexBuffer(0, fb.vertexBuffer());
        try {
            Method m = tessera$drawMethod;
            if (m == null) {
                for (Method candidate : this.getClass().getDeclaredMethods()) {
                    if (candidate.getParameterCount() == 7
                            && candidate.getParameterTypes()[4] == VertexFormat.IndexType.class
                            && candidate.getParameterTypes()[5] == GlRenderPipeline.class) {
                        candidate.setAccessible(true);
                        tessera$drawMethod = m = candidate;
                        break;
                    }
                }
            }
            if (m == null) {
                throw new IllegalStateException("No GlCommandEncoder.drawFromBuffers method");
            }
            m.invoke(this, pass, fb.baseVertex(), fb.firstIndex(), fb.indexCount(), type, ((GlRenderPassAccessor) pass).tessera$pipeline(), 1);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to draw fallback section", e);
        }
    }^/
    //?}
    *///?}
}
