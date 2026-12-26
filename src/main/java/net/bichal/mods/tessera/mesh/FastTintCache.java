package net.bichal.mods.tessera.mesh;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;

/** Fast entry point on {@link net.minecraft.client.color.block.BlockTintCache} that knows its level and resolver. */
public interface FastTintCache {

    int tessera$getColor(BlockPos pos, ClientLevel level, ColorResolver resolver);
}
