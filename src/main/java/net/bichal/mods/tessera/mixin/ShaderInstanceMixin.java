//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

//? >=1.20.2 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?} else
/*import com.mojang.blaze3d.shaders.Uniform;*/
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
//? <1.20.2
/*import org.spongepowered.asm.mixin.injection.Redirect;*/

import java.util.List;

/**
 * Up to 1.21.1 the game asks the driver where the textures of a shader go each time it draws with it. Drivers that work in a thread
 * of their own, such as NVIDIA's, have to finish everything they were told before they can answer. The game has known it since it
 * loaded the shader, and from 1.21.2 on it does not ask either.
 */
@Mixin(ShaderInstance.class)
public abstract class ShaderInstanceMixin {

    /** Those the shader does not have were taken out, so each is where its location is in the other list. */
    @Shadow @Final private List<String> samplerNames;
    @Shadow @Final private List<Integer> samplerLocations;

    //? >=1.20.2 {
    @WrapOperation(method = "apply", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/shaders/Uniform;glGetUniformLocation(ILjava/lang/CharSequence;)I"))
    private int tessera$knownLocation(int program, CharSequence name, Operation<Integer> original) {
        int known = tessera$known(name);
        return known >= 0 ? known : original.call(program, name);
    }
    //?} else {
    /*@Redirect(method = "apply", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/shaders/Uniform;glGetUniformLocation(ILjava/lang/CharSequence;)I"))
    private int tessera$knownLocation(int program, CharSequence name) {
        int known = tessera$known(name);
        return known >= 0 ? known : Uniform.glGetUniformLocation(program, name);
    }
    *///?}

    @Unique
    private int tessera$known(CharSequence name) {
        int at = samplerNames.indexOf(name);
        return at >= 0 && at < samplerLocations.size() ? samplerLocations.get(at) : -1;
    }
}
//?}
