package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.bichal.mods.tessera.world.SectionLayers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.joml.Matrix4f;
//?} else {
/*import net.bichal.mods.tessera.world.SectionContent;
import net.bichal.mods.tessera.world.SectionMeshes;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}

/**
 * {@code fasterWorld}: how the game lists and draws the sections in view. After the mods that replace these methods whole, and
 * without requiring anything of what they leave.
 */
@Mixin(value = LevelRenderer.class, priority = 1500)
public abstract class LevelRendererMixin {

    //? <1.21.10 {
    /** The sections in view were found, and those that changed were uploaded. */
    @Inject(method = "compileSections", at = @At("RETURN"), require = 0)
    private void tessera$changed(CallbackInfo ci) {
        SectionLayers.changed();
    }

    @Inject(method = "renderSectionLayer", at = @At("HEAD"), require = 0)
    private void tessera$begin(RenderType type, double x, double y, double z, Matrix4f frustum, Matrix4f projection, CallbackInfo ci) {
        SectionLayers.begin(type);
    }

    @WrapOperation(method = "renderSectionLayer", require = 0, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;listIterator(I)Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private ObjectListIterator<RenderSection> tessera$drawn(ObjectArrayList<RenderSection> visible, int from,
                                                            Operation<ObjectListIterator<RenderSection>> original) {
        ObjectArrayList<RenderSection> drawn = SectionLayers.drawn(visible);
        return original.call(drawn, from == 0 ? 0 : drawn.size()); // from the last one back, for what is seen through
    }

    @WrapOperation(method = "renderSectionLayer", require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;bind()V"))
    private void tessera$bind(VertexBuffer buffer, Operation<Void> original) {
        if (!SectionLayers.bind(buffer)) {
            original.call(buffer);
        }
    }

    @Inject(method = "renderSectionLayer", require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;unbind()V"))
    private void tessera$end(CallbackInfo ci) {
        SectionLayers.end();
    }
    //?} else {
    /*@Inject(method = {"prepareChunkRenders", "extractSectionDrawGroups"}, at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfoReturnable<?> cir) {
        WorldDrawing.begin();
    }

    @WrapOperation(method = {"prepareChunkRenders", "extractSectionDrawGroups"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;getSectionMesh()Lnet/minecraft/client/renderer/chunk/SectionMesh;"))
    private SectionMesh tessera$mesh(RenderSection section, Operation<SectionMesh> original) {
        return WorldDrawing.on() && ((SectionContent) section).tessera$empty() ? SectionMeshes.none() : original.call(section);
    }
    *///?}

    //? >=26.1 {
    /*/^* The game looks every layer of every section up in two maps before it sees that most have nothing in it. ^/
    @WrapOperation(method = {"prepareChunkRenders", "extractSectionDrawGroups"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;getRenderSectionSlice(Lnet/minecraft/client/renderer/chunk/SectionMesh;Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSectionBufferSlice;"))
    private net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSectionBufferSlice tessera$slice(
            net.minecraft.client.renderer.chunk.SectionRenderDispatcher dispatcher, SectionMesh mesh,
            net.minecraft.client.renderer.chunk.ChunkSectionLayer layer,
            Operation<net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSectionBufferSlice> original) {
        return WorldDrawing.on() && mesh.getSectionDraw(layer) == null ? null : original.call(dispatcher, mesh, layer);
    }
    *///?}
}
