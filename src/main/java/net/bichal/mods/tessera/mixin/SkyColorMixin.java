//? <1.21.11 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import net.bichal.mods.tessera.world.ClientTicks;
import net.bichal.mods.tessera.world.NearbyBiomes;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The colour of the sky, from {@link NearbyBiomes}, and once per frame: the fog asks for it, and then the sky. */
@Mixin(ClientLevel.class)
public abstract class SkyColorMixin {

    @Unique private int tessera$frame = -1;
    @Unique private Vec3 tessera$place;
    @Unique private float tessera$partialTick;
    @Unique private Object tessera$color;

    // method_23777: the same on Fabric 1.21.2 to 1.21.4, where it returns something else than in the build for 1.21.1.
    @Inject(method = {"getSkyColor", "method_23777"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$begin(Vec3 place, float partialTick, CallbackInfoReturnable<Object> cir) {
        if (WorldDrawing.fast && tessera$frame == ClientTicks.frame && tessera$partialTick == partialTick && place.equals(tessera$place) && RenderSystem.isOnRenderThread()) {
            cir.setReturnValue(tessera$color);
            return;
        }
        NearbyBiomes.begin();
    }

    @Inject(method = {"getSkyColor", "method_23777"}, at = @At("RETURN"), require = 0)
    private void tessera$end(Vec3 place, float partialTick, CallbackInfoReturnable<Object> cir) {
        NearbyBiomes.end();
        if (RenderSystem.isOnRenderThread()) {
            tessera$frame = ClientTicks.frame;
            tessera$place = place;
            tessera$partialTick = partialTick;
            tessera$color = cir.getReturnValue();
        }
    }
}
//?}
