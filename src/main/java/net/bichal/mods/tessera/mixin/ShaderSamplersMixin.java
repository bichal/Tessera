//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.bichal.mods.tessera.frame.FrameSpeed;
import net.bichal.mods.tessera.frame.ShaderSamplers;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

@Mixin(value = ShaderInstance.class, priority = 1500)
public abstract class ShaderSamplersMixin {

    @Shadow @Final private Map<String, Object> samplerMap;
    @Shadow @Final private List<String> samplerNames;
    @Shadow @Final private List<Integer> samplerLocations;
    @Shadow public abstract void markDirty();

    @Unique private ShaderSamplers tessera$samplers;
    /** That nothing else has replaced {@code apply}: without it the game's own map has to be kept up to date. */
    @Unique private static boolean tessera$applies;

    @Inject(method = "updateLocations", at = @At("RETURN"))
    private void tessera$buildSamplers(CallbackInfo ci) {
        if (getClass() == (Class<?>) ShaderInstance.class) {
            tessera$samplers = ShaderSamplers.of(samplerNames, samplerLocations, samplerMap);
        }
    }

    @Inject(method = "setSampler", at = @At("HEAD"))
    private void tessera$mirrorSampler(String name, Object textureId, CallbackInfo ci) {
        ShaderSamplers samplers = tessera$samplers;
        if (samplers != null) {
            samplers.set(name, textureId);
        }
    }

    /** Update only the shader's declared Sampler0..Sampler11 slots, without building strings or boxing texture ids. */
    @ModifyConstant(method = "setDefaultUniforms", constant = @Constant(intValue = 12), require = 0)
    private int tessera$samplers(int count) {
        ShaderSamplers samplers = tessera$samplers;
        if (!tessera$applies || !FrameSpeed.shaders || samplers == null || count != ShaderSamplers.defaultSamplerCount()
                || samplers.count() != samplerLocations.size()) {
            return count;
        }
        samplers.setDefaults();
        markDirty();
        return 0;
    }

    @WrapOperation(method = "apply", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int tessera$applySamplers(List<?> list, Operation<Integer> original) {
        ShaderSamplers samplers = tessera$samplers;
        if (list == samplerLocations && samplers != null) {
            int size = original.call(list);
            tessera$applies = true;
            if (FrameSpeed.shaders && samplers.count() == size) {
                samplers.apply();
                return 0;
            }
            samplers.syncTo(samplerMap);
            return size;
        }
        return original.call(list);
    }

    @WrapOperation(method = "clear", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int tessera$clearSamplers(List<?> list, Operation<Integer> original) {
        ShaderSamplers samplers = tessera$samplers;
        if (list == samplerLocations && samplers != null) {
            int size = original.call(list);
            if (FrameSpeed.shaders && samplers.count() == size) {
                samplers.clear();
                return 0;
            }
            samplers.syncTo(samplerMap);
            return size;
        }
        return original.call(list);
    }
}
//?}
