//? <1.21.11 {
package net.bichal.mods.tessera.mixin;

//? >1.20.1 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?}
import net.bichal.mods.tessera.world.AmbientParticles;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
//? =1.20.1
/*import org.spongepowered.asm.mixin.injection.Redirect;*/
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game asks for the biome of a block only if {@link AmbientParticles} found one with particles nearby. */
@Mixin(ClientLevel.class)
public abstract class AmbientParticlesMixin {

    /** What the game asks before it looks for the biome, and for nothing else. */
    @Unique
    private static final String FULL = "Lnet/minecraft/world/level/block/state/BlockState;isCollisionShapeFullBlock(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z";

    @Inject(method = "animateTick", at = @At("HEAD"))
    private void tessera$begin(int x, int y, int z, CallbackInfo ci) {
        AmbientParticles.begin((ClientLevel) (Object) this, x, y, z);
    }

    @Inject(method = "animateTick", at = @At("RETURN"))
    private void tessera$end(int x, int y, int z, CallbackInfo ci) {
        AmbientParticles.end();
    }

    //? >1.20.1 {
    @WrapOperation(method = "doAnimateTick", require = 0, at = @At(value = "INVOKE", target = FULL))
    private boolean tessera$noParticles(BlockState state, BlockGetter level, BlockPos pos, Operation<Boolean> full) {
        return AmbientParticles.none() || full.call(state, level, pos);
    }
    //?} else {
    /*@Redirect(method = "doAnimateTick", require = 0, at = @At(value = "INVOKE", target = FULL))
    private boolean tessera$noParticles(BlockState state, BlockGetter level, BlockPos pos) {
        return AmbientParticles.none() || state.isCollisionShapeFullBlock(level, pos);
    }
    *///?}
}
//?}
