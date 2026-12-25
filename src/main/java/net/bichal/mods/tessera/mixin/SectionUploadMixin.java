package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? >=1.21 && <1.21.10 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.bichal.mods.tessera.world.RegionUpload;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
//?}

//? >=1.21 && <1.21.10 {
@Mixin(value = SectionRenderDispatcher.class, priority = 1500)
//?} else
/*@Mixin(net.minecraft.client.renderer.LevelRenderer.class)*/
public abstract class SectionUploadMixin {

    //? >=1.21 && <1.21.10 {
    @WrapOperation(method = "uploadSectionLayer", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> tessera$upload(Runnable upload, Executor queue, Operation<CompletableFuture<Void>> original,
                                                    MeshData mesh, VertexBuffer buffer) {
        return original.call(RegionUpload.prepare(upload, mesh, buffer), queue);
    }
    //?}
}
