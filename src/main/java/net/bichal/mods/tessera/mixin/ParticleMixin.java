package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.ClientTicks;
import net.bichal.mods.tessera.world.EmptySpace;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.AABB;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Particles with less work: what they need of the world is looked up once per tick, and collisions only next to a block. */
@Mixin(Particle.class)
public abstract class ParticleMixin {

    @Shadow @Final protected ClientLevel level;
    @Shadow protected boolean hasPhysics;
    @Shadow public abstract AABB getBoundingBox();

    @Unique private int tessera$light;
    /** The tick in which it was found. */
    @Unique private int tessera$since = -1;

    /** A particle moves once per tick, but the game looks for the light where it is in every frame. */
    @Inject(method = /*? if >=26.1 {*//*"getLightCoords"*//*?} else {*/ "getLightColor" /*?}*/, at = @At("HEAD"), cancellable = true)
    private void tessera$known(float partialTick, CallbackInfoReturnable<Integer> cir) {
        if (WorldDrawing.fast && tessera$since == ClientTicks.now) {
            cir.setReturnValue(tessera$light);
        }
    }

    @Inject(method = /*? if >=26.1 {*//*"getLightCoords"*//*?} else {*/ "getLightColor" /*?}*/, at = @At("RETURN"))
    private void tessera$found(float partialTick, CallbackInfoReturnable<Integer> cir) {
        tessera$light = cir.getReturnValueI();
        tessera$since = ClientTicks.now;
    }

    /** One that collides with nothing moves as one that cannot collide. */
    @Redirect(method = "move(DDD)V", require = 0, at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
            target = "Lnet/minecraft/client/particle/Particle;hasPhysics:Z"))
    private boolean tessera$collides(Particle self, double x, double y, double z) {
        return hasPhysics && !(WorldDrawing.fast && EmptySpace.around(level, getBoundingBox(), x, y, z));
    }
}
