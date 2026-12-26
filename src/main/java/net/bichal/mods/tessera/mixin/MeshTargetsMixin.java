//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

/** Gives the compatibility check the transformed bytecode of the other methods section building can bypass. */
@Mixin(value = {BlockRenderDispatcher.class, LiquidBlockRenderer.class, Block.class, BlockState.class,
        BlockBehaviour.BlockStateBase.class}, targets = "net.minecraft.client.renderer.block.ModelBlockRenderer$AmbientOcclusionFace")
public abstract class MeshTargetsMixin {
}
//?}
