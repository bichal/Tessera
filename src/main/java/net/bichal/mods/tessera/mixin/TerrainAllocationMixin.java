//? >=26.4 {
/*package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.UberGpuBuffer;
import net.bichal.mods.tessera.world.TerrainDraws;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(UberGpuBuffer.class)
public abstract class TerrainAllocationMixin {

    // Every staged key goes through freeAllocation, even a resort that leaves the mesh itself unchanged.
    @Inject(method = {"freeAllocation", "close"}, at = @At("HEAD"), require = 2)
    private void tessera$invalidate(CallbackInfo ci) {
        TerrainDraws.buffersChanged();
    }
}
*///?}
