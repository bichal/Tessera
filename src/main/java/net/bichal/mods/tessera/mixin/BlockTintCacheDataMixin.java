package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.mesh.TintChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.client.color.block.BlockTintCache$CacheData")
public abstract class BlockTintCacheDataMixin implements TintChunkData {

    @Shadow
    public abstract int[] getLayer(int height);

    @Shadow
    public abstract boolean isInvalidated();

    @Override
    public int[] tessera$getLayer(int y) {
        return getLayer(y);
    }

    @Override
    public boolean tessera$isInvalidated() {
        return isInvalidated();
    }
}
