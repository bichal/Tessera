package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 {
/*import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.bichal.mods.tessera.world.RepeatedBinds;
import org.spongepowered.asm.mixin.injection.At;
*///?}

/** {@code fasterWorld}: the other half of {@link DrawCallsMixin}. */
@Pseudo
@Mixin(targets = {"com.mojang.blaze3d.opengl.VertexArrayCache$Separate", "com.mojang.blaze3d.opengl.VertexArrayCache$Emulated"})
public abstract class VertexArrayCacheMixin {

    //? >=1.21.10 {
    /*@WrapOperation(method = "bindVertexArray", require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindVertexArray(I)V"))
    private void tessera$array(int array, Operation<Void> original) {
        if (RepeatedBinds.array(array)) {
            original.call(array);
        }
    }
    *///?}
}
