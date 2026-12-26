//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.util.List;

/** Exposes package-private {@code RenderChunk} fields for bulk section unpacking. */
public interface FastRenderChunk {

    List<PalettedContainer<BlockState>> tessera$sections();

    boolean tessera$debug();

    LevelChunk tessera$wrapped();
}
//?}
