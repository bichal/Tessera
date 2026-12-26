//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.mesh.FastRenderChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

@Mixin(targets = "net.minecraft.client.renderer.chunk.RenderChunk")
public abstract class RenderChunkMixin implements FastRenderChunk {

    @Shadow
    @Final
    private List<PalettedContainer<BlockState>> sections;

    @Shadow
    @Final
    private boolean debug;

    @Shadow
    @Final
    LevelChunk wrapped;

    @Override
    public List<PalettedContainer<BlockState>> tessera$sections() {
        return this.sections;
    }

    @Override
    public boolean tessera$debug() {
        return this.debug;
    }

    @Override
    public LevelChunk tessera$wrapped() {
        return this.wrapped;
    }
}
//?}
