package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.bichal.mods.tessera.world.LayerMesh;
import net.bichal.mods.tessera.world.RegionUpload;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
//?}
//? >=1.20.2 && <1.21.10 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?}
//? <1.20.2
/*import org.spongepowered.asm.mixin.injection.Redirect;*/
//? >=1.21 && <1.21.10 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
//?}
//? <1.21
/*import com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer;*/

/** {@code fasterWorld}: what a worker made of a section goes to its region, in the place the game gave it among the uploads. */
//? >=1.20.2 && <1.21.10
@Mixin(value = net.minecraft.client.renderer.chunk.SectionRenderDispatcher.class, priority = 1500)
//? <1.20.2
/*@Mixin(value = net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.class, priority = 1500)*/
//? >=1.21.10
/*@Mixin(net.minecraft.client.renderer.LevelRenderer.class)*/
public abstract class SectionUploadMixin {

    //? >=1.20.2 && <1.21.10 {
    @WrapOperation(method = "uploadSectionLayer", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$upload(Runnable upload, Executor queue, Operation<CompletableFuture<Void>> original,
                                                   /*? if >=1.21 {*/ MeshData /*?} else {*/ /*RenderedBuffer *//*?}*/ mesh, VertexBuffer buffer) {
        return original.call(RegionUpload.prepare(upload, new LayerMesh(mesh), buffer), queue);
    }
    //?}
    //? >=1.21 && <1.21.10 {
    @WrapOperation(method = "uploadSectionIndexBuffer", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$uploadIndices(Runnable upload, Executor queue, Operation<CompletableFuture<Void>> original,
                                                          ByteBufferBuilder.Result indices, VertexBuffer buffer) {
        return original.call(RegionUpload.prepareIndices(upload, indices, buffer), queue);
    }
    //?}
    //? <1.20.2 {
    /*@Redirect(method = "uploadChunkLayer", require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$upload(Runnable upload, Executor queue, RenderedBuffer mesh, VertexBuffer buffer) {
        return CompletableFuture.runAsync(RegionUpload.prepare(upload, new LayerMesh(mesh), buffer), queue);
    }
    *///?}
}
