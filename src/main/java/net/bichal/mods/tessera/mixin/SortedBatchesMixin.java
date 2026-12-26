//? >=1.21 && <26.4 {
package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.bichal.mods.tessera.entity.QuadIndices;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Here nobody keeps the points a batch was sorted by, so they need not be made. */
@Mixin(MultiBufferSource.BufferSource.class)
public abstract class SortedBatchesMixin {

    //? <1.21.11 {
    @WrapOperation(method = "endBatch(Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/BufferBuilder;)V", at = @At(value = "INVOKE",
    //?} else
    /*@WrapOperation(method = "endBatch(Lnet/minecraft/client/renderer/rendertype/RenderType;Lcom/mojang/blaze3d/vertex/BufferBuilder;)V", at = @At(value = "INVOKE",*/
            target = "Lcom/mojang/blaze3d/vertex/MeshData;sortQuads(Lcom/mojang/blaze3d/vertex/ByteBufferBuilder;Lcom/mojang/blaze3d/vertex/VertexSorting;)Lcom/mojang/blaze3d/vertex/MeshData$SortState;"))
    private MeshData.SortState tessera$sortAtOnce(MeshData mesh, ByteBufferBuilder target, VertexSorting sorting, Operation<MeshData.SortState> original) {
        return ((QuadIndices.Batch) mesh).tessera$sortAtOnce(target, sorting) ? null : original.call(mesh, target, sorting);
    }
}
//?}
