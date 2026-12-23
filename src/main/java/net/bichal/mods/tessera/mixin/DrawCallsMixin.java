package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 {
/*import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.bichal.mods.tessera.world.RepeatedBinds;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
*///?}

/** {@code fasterWorld}: from 1.21.6 to 26.2, what the game draws many of in a row ({@link net.bichal.mods.tessera.world.RepeatedBinds}). */
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
public abstract class DrawCallsMixin {

    //? >=1.21.10 {
    /*@Inject(method = "executeDrawMultiple", at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfo ci) {
        RepeatedBinds.begin();
    }

    @Inject(method = "executeDrawMultiple", at = @At("RETURN"), require = 0)
    private void tessera$end(CallbackInfo ci) {
        RepeatedBinds.end();
    }

    @WrapOperation(method = "drawFromBuffers", require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindBuffer(II)V"))
    private void tessera$indices(int target, int buffer, Operation<Void> original) {
        if (RepeatedBinds.indices(buffer)) {
            original.call(target, buffer);
        }
    }
    *///?}
}
