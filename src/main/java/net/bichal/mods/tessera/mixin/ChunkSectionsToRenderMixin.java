package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderPass;
//? >=1.21.11
/^import com.mojang.blaze3d.textures.GpuSampler;^/
import com.mojang.blaze3d.vertex.VertexFormat;
import net.bichal.mods.tessera.world.RegionalPass;
import net.bichal.mods.tessera.world.SectionRegions;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.List;
*///?}

/** {@code fasterWorld}: routes regional terrain layers through the game's {@code RenderPass} and handles same-frame fallbacks. */
//? >=1.21.10 && <26.4 {
/*@Mixin(value = ChunkSectionsToRender.class, priority = 1500)
*///?} else {
@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkSectionsToRender")
//?}
public abstract class ChunkSectionsToRenderMixin /*? if >=1.21.10 && <26.4 {*/ /*implements RegionalPass *//*?}*/ {

    //? >=1.21.10 && <26.4 {
    /*@Unique
    private SectionRegions.Plan tessera$plan;

    @Override
    public SectionRegions.Plan tessera$plan() {
        return tessera$plan;
    }

    @Override
    public void tessera$setPlan(SectionRegions.Plan plan) {
        tessera$plan = plan;
    }

    // renderGroup uses the fields directly. External consumers of the record need a self-contained draw list.
    //? >=26.1 {
    /^@Inject(method = "drawGroupsPerLayer", at = @At("HEAD"), cancellable = true)
    private void tessera$groups(CallbackInfoReturnable<java.util.EnumMap<?, ?>> cir) {
        if (tessera$plan != null && !tessera$plan.expired()) cir.setReturnValue(tessera$plan.vanilla().drawGroupsPerLayer());
    }^/
    //?} else {
    @Inject(method = "drawsPerLayer", at = @At("HEAD"), cancellable = true)
    private void tessera$draws(CallbackInfoReturnable<java.util.EnumMap<?, ?>> cir) {
        if (tessera$plan != null && !tessera$plan.expired()) cir.setReturnValue(tessera$plan.vanilla().drawsPerLayer());
    }
    //?}

    @Inject(method = "maxIndicesRequired", at = @At("HEAD"), cancellable = true)
    private void tessera$indices(CallbackInfoReturnable<Integer> cir) {
        if (tessera$plan != null && !tessera$plan.expired()) cir.setReturnValue(tessera$plan.vanilla().maxIndicesRequired());
    }

    //? >=1.21.11 {
    /^@Inject(method = "chunkSectionInfos", at = @At("HEAD"), cancellable = true)
    private void tessera$infos(CallbackInfoReturnable<com.mojang.blaze3d.buffers.GpuBufferSlice[]> cir) {
        if (tessera$plan != null && !tessera$plan.expired()) cir.setReturnValue(tessera$plan.vanilla().chunkSectionInfos());
    }^/
    //?} else {
    @Inject(method = "dynamicTransforms", at = @At("HEAD"), cancellable = true)
    private void tessera$transforms(CallbackInfoReturnable<com.mojang.blaze3d.buffers.GpuBufferSlice[]> cir) {
        if (tessera$plan != null && !tessera$plan.expired()) cir.setReturnValue(tessera$plan.vanilla().dynamicTransforms());
    }
    //?}

    //? >=1.21.11 {
    /^@Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$fallbackBeforePass(ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo ci) {
        if (tessera$plan == null) return;
        if (tessera$plan.expired()) {
            ci.cancel();
        } else if (tessera$plan.needsFullFallback()) {
            tessera$plan.vanilla().renderGroup(group, sampler);
            ci.cancel();
        } else {
            tessera$plan.beginGroup(group);
        }
    }^/
    //?} else {
    @Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$fallbackBeforePass(ChunkSectionLayerGroup group, CallbackInfo ci) {
        if (tessera$plan == null) return;
        if (tessera$plan.expired()) {
            ci.cancel();
        } else if (tessera$plan.needsFullFallback()) {
            tessera$plan.vanilla().renderGroup(group);
            ci.cancel();
        } else {
            tessera$plan.beginGroup(group);
        }
    }
    //?}

    @WrapOperation(method = "renderGroup", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/List;isEmpty()Z"))
    private boolean tessera$hasDraws(List<?> list, Operation<Boolean> original, @Local ChunkSectionLayer layer) {
        if (tessera$plan != null && tessera$plan.hasRegional(layer)) {
            if (tessera$plan.needsFullFallback()) {
                tessera$plan.addPendingFallback(layer);
                return true;
            }
            return false;
        }
        return original.call(list);
    }

    @WrapOperation(method = "renderGroup", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderPass;drawMultipleIndexed(Ljava/util/Collection;Lcom/mojang/blaze3d/buffers/GpuBuffer;Lcom/mojang/blaze3d/vertex/VertexFormat$IndexType;Ljava/util/Collection;Ljava/lang/Object;)V"))
    private <T> void tessera$draw(RenderPass pass, Collection<RenderPass.Draw<T>> draws, GpuBuffer indices,
                                  VertexFormat.IndexType indexType, Collection<String> uniforms, T data,
                                  Operation<Void> original, @Local ChunkSectionLayer layer) {
        if (tessera$plan == null) {
            original.call(pass, draws, indices, indexType, uniforms, data);
            return;
        }
        if (tessera$plan.needsFullFallback()) {
            tessera$plan.addPendingFallback(layer);
            return;
        }
        if (!tessera$plan.hasRegional(layer)) {
            original.call(pass, draws, indices, indexType, uniforms, data);
            return;
        }
        SectionRegions.beginDraw(tessera$plan, layer);
        try {
            original.call(pass, draws, indices, indexType, uniforms, data);
        } finally {
            SectionRegions.endDraw();
        }
    }

    //? >=1.21.11 {
    /^@Inject(method = "renderGroup", at = @At("RETURN"), require = 0)
    private void tessera$fallbackAfterPass(ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo ci) {
        if (tessera$plan != null && tessera$plan.hasPendingFallback()) {
            int pending = tessera$plan.consumePendingFallback();
            SectionRegions.buildVanilla(tessera$plan, pending).renderGroup(group, sampler);
        }
    }^/
    //?} else {
    @Inject(method = "renderGroup", at = @At("RETURN"), require = 0)
    private void tessera$fallbackAfterPass(ChunkSectionLayerGroup group, CallbackInfo ci) {
        if (tessera$plan != null && tessera$plan.hasPendingFallback()) {
            int pending = tessera$plan.consumePendingFallback();
            SectionRegions.buildVanilla(tessera$plan, pending).renderGroup(group);
        }
    }
    //?}
    *///?}
}
