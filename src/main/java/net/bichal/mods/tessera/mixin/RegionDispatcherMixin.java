//? >=26.1 && <26.4 {
/*package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.SectionRegions;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionRenderDispatcher.class)
public abstract class RegionDispatcherMixin {
    @Inject(method = "getRenderSectionSlice", at = @At("HEAD"))
    private void tessera$ensureAllocation(SectionMesh mesh, ChunkSectionLayer layer,
                                          CallbackInfoReturnable<SectionRenderDispatcher.RenderSectionBufferSlice> cir) {
        SectionRegions.ensureAllocation((SectionRenderDispatcher) (Object) this, mesh, layer);
    }
}
*///?}
