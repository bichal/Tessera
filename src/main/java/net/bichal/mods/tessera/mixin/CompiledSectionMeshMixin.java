package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import net.bichal.mods.tessera.world.RegionalMesh;
import net.bichal.mods.tessera.world.SectionRegions;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Map;
//? <26.1 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?} else {
/^import net.minecraft.client.renderer.chunk.SectionMesh;^/
//?}
*///?}

/** {@code fasterWorld}: stores regional slices on {@code CompiledSectionMesh} and materializes vanilla buffers on demand. */
//? >=1.21.10 && <26.4 {
/*@Mixin(CompiledSectionMesh.class)
*///?} else {
@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.chunk.CompiledSectionMesh")
//?}
public abstract class CompiledSectionMeshMixin /*? if >=1.21.10 && <26.4 {*/ /*implements RegionalMesh *//*?}*/ {

    //? >=1.21.10 && <26.4 {
    /*//? <26.1 {
    @Shadow
    @Final
    private Map<ChunkSectionLayer, SectionBuffers> buffers;
    //?} else {
    /^@Shadow
    @Final
    private Map<ChunkSectionLayer, SectionMesh.SectionDraw> draws;

    @Unique
    private volatile boolean tessera$closed;^/
    //?}

    @Unique
    private SectionRegions.Slice[] tessera$slices;

    @Unique
    private volatile int tessera$mask;

    @Override
    public SectionRegions.Slice tessera$slice(int layer) {
        return tessera$slices == null ? null : tessera$slices[layer];
    }

    @Override
    public int tessera$sliceMask() {
        return tessera$mask;
    }

    @Override
    public SectionRegions.Slice[] tessera$slices() {
        return tessera$slices;
    }

    @Override
    public boolean tessera$hasRawBuffers() {
        //? <26.1 {
        return !this.buffers.isEmpty();
        //?} else {
        /^return this.draws.size() != Integer.bitCount(tessera$mask);^/
        //?}
    }

    @Override
    public void tessera$setSlice(int layer, SectionRegions.Slice slice) {
        if (tessera$slices == null) {
            tessera$slices = new SectionRegions.Slice[SectionRegions.LAYER_COUNT];
        }
        tessera$slices[layer] = slice;
        tessera$mask |= (1 << layer);
    }

    @Override
    public void tessera$clearSlice(int layer) {
        if (tessera$slices != null) {
            tessera$slices[layer] = null;
        }
        tessera$mask &= ~(1 << layer);
    }

    //? <26.1 {
    @Override
    public SectionBuffers tessera$rawBuffers(ChunkSectionLayer layer) {
        return this.buffers.get(layer);
    }

    @Override
    public void tessera$putBuffers(ChunkSectionLayer layer, SectionBuffers sectionBuffers) {
        this.buffers.put(layer, sectionBuffers);
    }

    @Inject(method = "hasRenderableLayers", at = @At("HEAD"), cancellable = true)
    private void tessera$hasRenderable(CallbackInfoReturnable<Boolean> cir) {
        if (tessera$mask != 0) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "isEmpty", at = @At("HEAD"), cancellable = true)
    private void tessera$isEmpty(ChunkSectionLayer layer, CallbackInfoReturnable<Boolean> cir) {
        if ((tessera$mask & (1 << layer.ordinal())) != 0) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "hasTranslucentGeometry", at = @At("HEAD"), cancellable = true)
    private void tessera$hasTranslucent(CallbackInfoReturnable<Boolean> cir) {
        if ((tessera$mask & (1 << ChunkSectionLayer.TRANSLUCENT.ordinal())) != 0) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "getBuffers", at = @At("RETURN"), cancellable = true)
    private void tessera$getBuffers(ChunkSectionLayer layer, CallbackInfoReturnable<SectionBuffers> cir) {
        if (cir.getReturnValue() == null) {
            SectionRegions.Slice slice = tessera$slice(layer.ordinal());
            if (slice != null) {
                cir.setReturnValue(SectionRegions.materialize(this, layer, slice));
            }
        }
    }

    @Inject(method = "uploadMeshLayer", at = @At("HEAD"))
    private void tessera$replaceLayer(ChunkSectionLayer layer, MeshData meshData, long sectionNode, CallbackInfo ci) {
        int ordinal = layer.ordinal();
        SectionRegions.Slice slice = tessera$slice(ordinal);
        if (slice != null) {
            tessera$clearSlice(ordinal);
            SectionRegions.releaseSlice(slice);
        }
    }

    @Inject(method = "uploadLayerIndexBuffer", at = @At("HEAD"), cancellable = true)
    private void tessera$resortIndices(ChunkSectionLayer layer, ByteBufferBuilder.Result result, long sectionNode, CallbackInfo ci) {
        SectionRegions.Slice slice = tessera$slice(layer.ordinal());
        if (slice != null && SectionRegions.updateIndices(slice, result.byteBuffer())) {
            ci.cancel();
        }
    }
    //?} else {
    /^@Override
    public boolean tessera$closed() {
        return tessera$closed;
    }^/
    //?}

    @Inject(method = "close", at = @At("HEAD"))
    private void tessera$close(CallbackInfo ci) {
        //? >=26.1
        /^tessera$closed = true;^/
        if (tessera$slices != null) {
            tessera$mask = 0;
            for (int i = 0; i < tessera$slices.length; i++) {
                SectionRegions.Slice slice = tessera$slices[i];
                if (slice != null) {
                    tessera$slices[i] = null;
                    SectionRegions.releaseSlice(slice);
                }
            }
        }
    }
    *///?}
}
