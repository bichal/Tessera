package net.bichal.mods.tessera.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
//? <1.21.10
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? >=1.20.2 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?} else
/*import org.spongepowered.asm.mixin.injection.Redirect;*/
//? <1.20.5
/*import com.mojang.blaze3d.vertex.PoseStack;*/
//? <26.4 {
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
//?}
import net.bichal.mods.tessera.world.KnownSections;
//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.bichal.mods.tessera.world.SectionLayers;
import net.bichal.mods.tessera.world.RegionSection;
import net.bichal.mods.tessera.world.TerrainRegions;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ViewArea;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Shadow;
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

    //? <26.4 {
    @Unique
    private static final String COMPILE = /*? if >=1.20.2 {*/"compileSections"/*?} else {*//*"compileChunks"*//*?}*/;
    /** The second is its name from 1.21.2 to 1.21.8. */
    @Unique
    private static final String BLOCK_ENTITIES = /*? if <1.21.10 {*/"renderLevel"/*?} else {*//*"extractVisibleBlockEntities"*//*?}*/, LATER = "renderBlockEntities";

    //? >=1.20.2 {
    @WrapOperation(method = COMPILE, require = 0, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private <S> ObjectListIterator<S> tessera$toBuild(ObjectArrayList<S> visible, Operation<ObjectListIterator<S>> original) {
        return original.call(KnownSections.toBuild(visible));
    }

    @WrapOperation(method = {BLOCK_ENTITIES/*? if =1.21.1 || =1.21.10 {*/, LATER/*?}*/}, require = 0, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private <S> ObjectListIterator<S> tessera$blockEntities(ObjectArrayList<S> visible, Operation<ObjectListIterator<S>> original) {
        return original.call(KnownSections.withBlockEntities(visible));
    }
    //?} else {
    /*@Redirect(method = COMPILE, require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private <S> ObjectListIterator<S> tessera$toBuild(ObjectArrayList<S> visible) {
        return KnownSections.toBuild(visible).iterator();
    }

    @Redirect(method = BLOCK_ENTITIES, require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private <S> ObjectListIterator<S> tessera$blockEntities(ObjectArrayList<S> visible) {
        return KnownSections.withBlockEntities(visible).iterator();
    }
    *///?}
    //?}

    @Inject(method = {"allChanged", "setLevel"}, at = @At("HEAD"), require = 0)
    private void tessera$forget(CallbackInfo ci) {
        KnownSections.clear();
    }

    //? <1.21.10 {
    //? >=1.20.2 {
    @Unique
    private static final String DRAW = "renderSectionLayer", BUILT = "addRecentlyCompiledSection";
    //?} else {
    /*@Unique
    private static final String DRAW = "renderChunkLayer", BUILT = "addRecentlyCompiledChunk";
    *///?}

    @Shadow
    private ViewArea viewArea;

    @Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
    private void tessera$frame(CallbackInfo ci) {
        TerrainRegions.beforeFrame((LevelRenderer) (Object) this);
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"), require = 0)
    private void tessera$shaders(CallbackInfo ci) {
        TerrainRegions.reloaded();
    }

    @Inject(method = {"allChanged", "setLevel", "close"}, at = @At("HEAD"), require = 0)
    private void tessera$close(CallbackInfo ci) {
        TerrainRegions.close((LevelRenderer) (Object) this);
    }

    @Inject(method = "close", at = @At("RETURN"), require = 0)
    private void tessera$context(CallbackInfo ci) {
        if (TerrainRegions.main((LevelRenderer) (Object) this)) {
            SectionLayers.close();
        }
    }

    @Inject(method = "allChanged", at = @At("RETURN"), require = 0)
    private void tessera$view(CallbackInfo ci) {
        TerrainRegions.newView((LevelRenderer) (Object) this, viewArea);
    }

    // A new frustum can replace every entry without changing the list's size. Partial updates only append.
    @Inject(method = "applyFrustum", at = @At("RETURN"), require = 0)
    private void tessera$frustum(CallbackInfo ci) {
        SectionLayers.frustum();
    }

    // The last thing done with a section that has been built, with something in it or not. Any thread.
    @Inject(method = BUILT, at = @At("HEAD"), require = 0)
    private void tessera$built(@Coerce Object section, CallbackInfo ci) {
        KnownSections.built();
        TerrainRegions.published((RegionSection) section);
    }

    @Inject(method = COMPILE, at = @At("RETURN"), require = 0)
    private void tessera$changed(CallbackInfo ci) {
        if (TerrainRegions.active()) {
            return;
        }
        SectionLayers.changed();
    }

    //? >=1.20.5 {
    @Inject(method = DRAW, at = @At("HEAD"), require = 0)
    private void tessera$begin(RenderType type, double x, double y, double z, Matrix4f frustum, Matrix4f projection, CallbackInfo ci) {
    //?} else {
    /*@Inject(method = DRAW, at = @At("HEAD"), require = 0)
    private void tessera$begin(RenderType type, PoseStack pose, double x, double y, double z, Matrix4f projection, CallbackInfo ci) {
    *///?}
        SectionLayers.begin(type);
        TerrainRegions.eye((LevelRenderer) (Object) this, x, y, z);
    }

    //? >=1.20.2 {
    @WrapOperation(method = DRAW, require = 0, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;listIterator(I)Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private <S> ObjectListIterator<S> tessera$drawn(ObjectArrayList<S> visible, int from, Operation<ObjectListIterator<S>> original,
                                                    RenderType type, /*? if <1.20.5 {*/ /*PoseStack pose, *//*?}*/ double x, double y, double z) {
        if (!TerrainRegions.main((LevelRenderer) (Object) this)) {
            return original.call(visible, from);
        }
        ObjectArrayList<S> drawn = SectionLayers.drawn(visible);
        // From the last one back, for what is seen through.
        return TerrainRegions.iterator(visible, original.call(drawn, from == 0 ? 0 : drawn.size()), type, x, y, z);
    }

    @WrapOperation(method = DRAW, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;bind()V"))
    private void tessera$bind(VertexBuffer buffer, Operation<Void> original) {
        if (!SectionLayers.bind(buffer)) {
            original.call(buffer);
        }
    }
    //?} else {
    /*// Forge brings no MixinExtras.
    @Redirect(method = DRAW, require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;listIterator(I)Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
    private <S> ObjectListIterator<S> tessera$drawn(ObjectArrayList<S> visible, int from, RenderType type, PoseStack pose,
                                                    double x, double y, double z) {
        if (!TerrainRegions.main((LevelRenderer) (Object) this)) {
            return visible.listIterator(from);
        }
        ObjectArrayList<S> drawn = SectionLayers.drawn(visible);
        return TerrainRegions.iterator(visible, drawn.listIterator(from == 0 ? 0 : drawn.size()), type, x, y, z);
    }

    @Redirect(method = DRAW, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;bind()V"))
    private void tessera$bind(VertexBuffer buffer) {
        if (!SectionLayers.bind(buffer)) {
            buffer.bind();
        }
    }
    *///?}

    @Inject(method = DRAW, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;unbind()V"))
    private void tessera$end(CallbackInfo ci) {
        SectionLayers.end();
    }
    //?} else {
    /*@Inject(method = {"prepareChunkRenders", "extractSectionDrawGroups"}, at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfoReturnable<?> cir) {
        WorldDrawing.begin();
    }
    *///?}

    //? >=1.21.10 {
    /*@WrapOperation(method = {"prepareChunkRenders", "extractSectionDrawGroups"}, require = 0, at = @At(value = "INVOKE",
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
