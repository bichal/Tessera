package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.bichal.mods.tessera.world.RegionSection;
import net.bichal.mods.tessera.world.RegionUpload;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Surrogate;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CompletableFuture;
//?}
//? >=1.20.2 && <1.21.10 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
//?}
//? <1.20.2 {
/*import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.injection.Redirect;
*///?}
//? >=1.21 && <1.21.10
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
//? <1.21
/*import com.mojang.blaze3d.vertex.BufferBuilder;*/

/** {@code fasterWorld}: the task that sorts translucent quads again knows which regional build it belongs to. */
//? >=1.20.2 && <1.21.10
@Mixin(targets = "net.minecraft.client.renderer.chunk.SectionRenderDispatcher$RenderSection$ResortTransparencyTask", priority = 1500)
//? <1.20.2
/*@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$ResortTransparencyTask", priority = 1500)*/
//? >=1.21.10
/*@Mixin(net.minecraft.client.renderer.LevelRenderer.class)*/
public abstract class SectionResortMixin {

    //? <1.21.10 {
    @Unique
    private RegionUpload.Resort tessera$resort;

    // Capture the actual section and mesh. From 1.21.2 resortTransparency returns void and the task drops the distance.
    //? >=1.20.2 {
    @Inject(method = "<init>*", at = @At("RETURN"), require = 0)
    private void tessera$init(SectionRenderDispatcher.RenderSection section, double distance,
                              SectionRenderDispatcher.CompiledSection mesh, CallbackInfo ci) {
        tessera$resort = RegionUpload.resort((RegionSection) section, mesh);
    }

    @Surrogate
    private void tessera$init(SectionRenderDispatcher.RenderSection section,
                              SectionRenderDispatcher.CompiledSection mesh, CallbackInfo ci) {
        tessera$resort = RegionUpload.resort((RegionSection) section, mesh);
    }
    //?} else {
    /*// Forge's shorter constructor delegates to this one. Fabric has just the shorter one.
    @Inject(method = "<init>*", at = @At("RETURN"), require = 0)
    private void tessera$init(ChunkRenderDispatcher.RenderChunk section, net.minecraft.world.level.ChunkPos pos,
                              double distance, ChunkRenderDispatcher.CompiledChunk mesh, CallbackInfo ci) {
        tessera$resort = RegionUpload.resort((RegionSection) section, mesh);
    }

    @Surrogate
    private void tessera$init(ChunkRenderDispatcher.RenderChunk section, double distance,
                              ChunkRenderDispatcher.CompiledChunk mesh, CallbackInfo ci) {
        if (tessera$resort == null) {
            tessera$resort = RegionUpload.resort((RegionSection) section, mesh);
        }
    }
    *///?}

    @Inject(method = "cancel", at = @At("HEAD"), require = 0)
    private void tessera$cancel(CallbackInfo ci) {
        if (tessera$resort != null) {
            tessera$resort.cancel();
        }
    }

    //? >=1.21 {
    @WrapOperation(method = "doTask", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;uploadSectionIndexBuffer(Lcom/mojang/blaze3d/vertex/ByteBufferBuilder$Result;Lcom/mojang/blaze3d/vertex/VertexBuffer;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$submit(SectionRenderDispatcher dispatcher, ByteBufferBuilder.Result indices, VertexBuffer buffer,
                                                   Operation<CompletableFuture<Void>> original) {
        if (tessera$resort == null) {
            return original.call(dispatcher, indices, buffer);
        }
        return tessera$resort.submit(() -> original.call(dispatcher, indices, buffer));
    }
    //?} elif >=1.20.2 {
    /*@WrapOperation(method = "doTask", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;uploadSectionLayer(Lcom/mojang/blaze3d/vertex/BufferBuilder$RenderedBuffer;Lcom/mojang/blaze3d/vertex/VertexBuffer;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$submit(SectionRenderDispatcher dispatcher, BufferBuilder.RenderedBuffer mesh, VertexBuffer buffer,
                                                   Operation<CompletableFuture<Void>> original) {
        if (tessera$resort == null) {
            return original.call(dispatcher, mesh, buffer);
        }
        return tessera$resort.submit(() -> original.call(dispatcher, mesh, buffer));
    }
    *///?} else {
    /*@Redirect(method = "doTask", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher;uploadChunkLayer(Lcom/mojang/blaze3d/vertex/BufferBuilder$RenderedBuffer;Lcom/mojang/blaze3d/vertex/VertexBuffer;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$submit(ChunkRenderDispatcher dispatcher, BufferBuilder.RenderedBuffer mesh, VertexBuffer buffer) {
        if (tessera$resort == null) {
            return dispatcher.uploadChunkLayer(mesh, buffer);
        }
        return tessera$resort.submit(() -> dispatcher.uploadChunkLayer(mesh, buffer));
    }
    *///?}
    //?}
}
