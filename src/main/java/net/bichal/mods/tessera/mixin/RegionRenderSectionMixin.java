package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import net.bichal.mods.tessera.world.RegionSection;
import net.bichal.mods.tessera.world.SectionRegions;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? <26.1 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.MeshData;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
//?} else {
/^import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.nio.ByteBuffer;^/
//?}
*///?}
//? =1.21.11
/*import net.minecraft.util.Util;*/

/** {@code fasterWorld}: regional upload and section metadata hooks on 1.21.6–26.1. Loaded only via {@code OptionalMixins}. */
//? >=1.21.10 && <26.4 {
/*@Mixin(SectionRenderDispatcher.RenderSection.class)
*///?} else {
@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.chunk.SectionRenderDispatcher$RenderSection")
//?}
public abstract class RegionRenderSectionMixin /*? if >=1.21.10 && <26.4 {*/ /*implements RegionSection *//*?}*/ {

    //? >=1.21.10 && <26.4 {
    /*@Shadow
    @Final
    public int index;

    @Shadow
    volatile long sectionNode;

    @Shadow
    @Final
    BlockPos.MutableBlockPos renderOrigin;

    //? >=1.21.11 {
    /^@Shadow
    private long uploadedTime;

    @Shadow
    private long fadeDuration;^/
    //?}

    @Override
    public int tessera$index() {
        return index;
    }

    @Override
    public BlockPos tessera$origin() {
        return renderOrigin;
    }

    @Override
    public long tessera$node() {
        return sectionNode;
    }

    //? >=1.21.11 {
    /^@Override
    public long tessera$uploadedTime() {
        return uploadedTime;
    }

    @Override
    public long tessera$fadeDuration() {
        return fadeDuration;
    }^/
    //?}

    //? =1.21.11 {
    /^@Override
    public void tessera$markUploaded() {
        if (this.uploadedTime == 0L) {
            this.uploadedTime = Util.getMillis();
        }
    }^/
    //?}

    @Inject(method = "reset", at = @At("HEAD"), require = 0)
    private void tessera$resetRegion(CallbackInfo ci) {
        SectionRegions.reset(this);
    }

    //? <26.1 {
    @WrapOperation(method = "upload", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$upload(Runnable task, Executor executor, Operation<CompletableFuture<Void>> original,
                                                   @Local(argsOnly = true) Map<ChunkSectionLayer, MeshData> renderedLayers,
                                                   @Local(argsOnly = true) CompiledSectionMesh mesh) {
        return original.call(SectionRegions.prepareUpload(task, (SectionRenderDispatcher.RenderSection) (Object) this, renderedLayers, mesh), executor);
    }
    //?} else {
    /^@Shadow
    private void checkSectionMesh(CompiledSectionMesh compiledSectionMesh) {
    }

    @Shadow
    private boolean addSectionBuffersToUberBuffer(ChunkSectionLayer layer, CompiledSectionMesh key,
                                                  ByteBuffer vertexBuffer, ByteBuffer indexBuffer) {
        return false;
    }

    @Shadow
    private void releaseSectionMesh(net.minecraft.client.renderer.chunk.SectionMesh mesh) {
        throw new AssertionError();
    }

    @Override
    public void tessera$discard(CompiledSectionMesh mesh) {
        releaseSectionMesh(mesh);
    }

    @Override
    public void tessera$checkSectionMesh(CompiledSectionMesh mesh) {
        this.checkSectionMesh(mesh);
    }

    @Override
    public boolean tessera$uploadVanilla(ChunkSectionLayer layer, CompiledSectionMesh mesh,
                                         ByteBuffer vertexBuffer, ByteBuffer indexBuffer) {
        return this.addSectionBuffersToUberBuffer(layer, mesh, vertexBuffer, indexBuffer);
    }

    @Inject(method = "addSectionBuffersToUberBuffer", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$stageUber(ChunkSectionLayer layer, CompiledSectionMesh key,
                                   ByteBuffer vertexBuffer, ByteBuffer indexBuffer, CallbackInfoReturnable<Boolean> cir) {
        if (SectionRegions.stageUpload((SectionRenderDispatcher.RenderSection) (Object) this, layer, key, vertexBuffer, indexBuffer)) {
            cir.setReturnValue(true);
        }
    }^/
    //?}
    *///?}
}
