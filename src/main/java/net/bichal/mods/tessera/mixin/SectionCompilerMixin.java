//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexSorting;
import net.bichal.mods.tessera.mesh.MeshBuilding;
import net.bichal.mods.tessera.mesh.SectionMesher;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.SectionPos;
//? if neoforge
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

//? if neoforge
import java.util.List;

/** {@code fasterWorld}: routes section mesh compilation through {@link SectionMesher}. */
@Mixin(SectionCompiler.class)
public abstract class SectionCompilerMixin {

    @Shadow
    @Final
    private BlockRenderDispatcher blockRenderer;

    @Shadow
    @Final
    private BlockEntityRenderDispatcher blockEntityRenderer;

    //? if neoforge {
    @Inject(method = "compile(Lnet/minecraft/core/SectionPos;Lnet/minecraft/client/renderer/chunk/RenderChunkRegion;Lcom/mojang/blaze3d/vertex/VertexSorting;Lnet/minecraft/client/renderer/SectionBufferBuilderPack;Ljava/util/List;)Lnet/minecraft/client/renderer/chunk/SectionCompiler$Results;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$compile(SectionPos sectionPos, RenderChunkRegion region, VertexSorting vertexSorting,
                                 SectionBufferBuilderPack pack,
                                 List<AddSectionGeometryEvent.AdditionalSectionRenderer> additionalRenderers,
                                 CallbackInfoReturnable<SectionCompiler.Results> cir) {
        if (!MeshBuilding.canCompile() || !additionalRenderers.isEmpty()
                || blockRenderer.getClass() != BlockRenderDispatcher.class || region.getClass() != RenderChunkRegion.class) {
            return;
        }
        SectionCompiler.Results fast = SectionMesher.compile(
                this.blockRenderer, this.blockEntityRenderer, sectionPos, region, vertexSorting, pack);
        cir.setReturnValue(fast);
    }
    //?} else {
    /*@Inject(method = "compile", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$compile(SectionPos sectionPos, RenderChunkRegion region, VertexSorting vertexSorting,
                                 SectionBufferBuilderPack pack,
                                 CallbackInfoReturnable<SectionCompiler.Results> cir) {
        if (!MeshBuilding.canCompile() || blockRenderer.getClass() != BlockRenderDispatcher.class
                || region.getClass() != RenderChunkRegion.class) {
            return;
        }
        SectionCompiler.Results fast = SectionMesher.compile(
                this.blockRenderer, this.blockEntityRenderer, sectionPos, region, vertexSorting, pack);
        cir.setReturnValue(fast);
    }*/
    //?}
}
//?}
