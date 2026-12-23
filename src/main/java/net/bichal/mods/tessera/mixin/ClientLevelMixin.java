package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compress.GroundMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code groundTransitions}: tells the map of the ground at once of a block that changed; without this it finds out in some seconds. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {

    @Inject(method = "setBlocksDirty", at = @At("HEAD"), require = 0)
    private void tessera$changed(BlockPos pos, BlockState before, BlockState after, CallbackInfo ci) {
        GroundMap.changed(pos);
    }
}
