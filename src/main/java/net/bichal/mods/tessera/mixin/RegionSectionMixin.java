package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.bichal.mods.tessera.world.KnownSections;
import net.bichal.mods.tessera.world.RegionSection;
import net.bichal.mods.tessera.world.RegionUpload;
import net.bichal.mods.tessera.world.TerrainRegions;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?}
//? >=1.20.2 && <1.21.10
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.CompiledSection;
//? <1.20.2
/*import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.CompiledChunk;*/

/** {@code fasterWorld}: tells the regions when a section is built again and when it moves. */
//? >=1.20.2 && <1.21.10
@Mixin(net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection.class)
//? <1.20.2
/*@Mixin(net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.RenderChunk.class)*/
//? >=1.21.10
/*@Mixin(net.minecraft.client.renderer.LevelRenderer.class)*/
public abstract class RegionSectionMixin /*? if <1.21.10 {*/ implements RegionSection /*?}*/ {

    //? <1.21.10 {
    @Shadow
    @Final
    public int index;

    @Shadow
    public abstract BlockPos getOrigin();

    @Shadow
    public abstract VertexBuffer getBuffer(RenderType layer);

    //? >=1.20.2 {
    @Shadow
    public abstract CompiledSection getCompiled();
    //?} else {
    /*@Shadow
    public abstract CompiledChunk getCompiledChunk();
    *///?}

    @Override
    public int tessera$index() {
        return index;
    }

    @Override
    public BlockPos tessera$origin() {
        return getOrigin();
    }

    @Override
    public VertexBuffer tessera$buffer(RenderType layer) {
        return getBuffer(layer);
    }

    @Override
    public Object tessera$compiledMesh() {
        //? >=1.20.2 {
        return getCompiled();
        //?} else
        /*return getCompiledChunk();*/
    }

    @Override
    public boolean tessera$isEmpty(RenderType layer) {
        //? >=1.20.2 {
        return getCompiled().isEmpty(layer);
        //?} else
        /*return getCompiledChunk().isEmpty(layer);*/
    }

    @Inject(method = "createCompileTask", at = @At("RETURN"), require = 0)
    private void tessera$build(CallbackInfoReturnable<?> cir) {
        RegionUpload.created(this, cir.getReturnValue());
    }

    @Inject(method = "reset", at = @At("HEAD"), require = 0)
    private void tessera$move(CallbackInfo ci) {
        TerrainRegions.reset(this);
    }

    // Required: without it, no section would be built again.
    @Inject(method = {"reset", "setDirty"}, at = @At("RETURN"), require = 2)
    private void tessera$marked(CallbackInfo ci) {
        KnownSections.marked();
    }
    //?}
}
