package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.SectionContent;
import org.spongepowered.asm.mixin.Mixin;
//? >=1.20.2 {
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
//?} else {
/*import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
*///?}
//? >=1.21 && <1.21.10 {
import net.bichal.mods.tessera.world.RegionUpload;
import net.bichal.mods.tessera.world.TerrainRegions;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?}
//? >=1.21.10 {
/*import net.bichal.mods.tessera.world.SectionMeshes;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
*///?}

/** {@code fasterWorld}: from 1.21.6, whether a section has nothing to draw, kept in it. Without these methods, it is not known. */
//? >=1.20.2 {
@Mixin(SectionRenderDispatcher.RenderSection.class)
//?} else
/*@Mixin(targets = "net.minecraft.client.renderer.LevelRenderer$RenderChunkInfo")*/
public abstract class RenderSectionMixin implements SectionContent {

    //? >=1.21 && <1.21.10 {
    @Inject(method = "createCompileTask", at = @At("RETURN"), require = 0)
    private void tessera$build(CallbackInfoReturnable<?> cir) {
        RegionUpload.created((SectionRenderDispatcher.RenderSection) (Object) this, cir.getReturnValue());
    }

    @Inject(method = "reset", at = @At("HEAD"), require = 0)
    private void tessera$move(CallbackInfo ci) {
        TerrainRegions.reset((SectionRenderDispatcher.RenderSection) (Object) this);
    }

    @Inject(method = "setCompiled", at = @At("RETURN"), require = 0)
    private void tessera$published(CallbackInfo ci) {
        TerrainRegions.published((SectionRenderDispatcher.RenderSection) (Object) this);
    }
    //?}

    //? <1.20.2 {
    /*@Shadow
    @Final
    ChunkRenderDispatcher.RenderChunk chunk;

    @Override
    public ChunkRenderDispatcher.CompiledChunk tessera$compiled() {
        return chunk.getCompiledChunk();
    }
    *///?}

    //? >=1.21.10 {
    /*@Unique
    private volatile boolean tessera$empty;

    @Inject(method = "reset", at = @At("RETURN"), require = 0)
    private synchronized void tessera$reset(CallbackInfo ci) {
        tessera$empty = false;
    }

    // Any thread.
    @Inject(method = "setSectionMesh", at = @At("RETURN"), require = 0)
    //? <26.1 {
    private void tessera$set(CallbackInfo ci) {
    //?} else
    /^private void tessera$set(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<?> cir) {^/
        tessera$look();
    }

    /^* At the mesh it has by now, one thread at a time, so that the last to look sees the last one set. ^/
    @Unique
    private synchronized void tessera$look() {
        tessera$empty = SectionMeshes.empty((SectionRenderDispatcher.RenderSection) (Object) this);
    }

    @Override
    public boolean tessera$empty() {
        return tessera$empty;
    }
    *///?}
}
