package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
//? >=1.20.2 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?}
import net.bichal.mods.tessera.frame.FrameSpeed;
import net.bichal.mods.tessera.frame.ShaderSamplers;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
//? >=1.20.5 {
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
//?}
import org.spongepowered.asm.mixin.injection.Inject;
//? <1.20.2
/*import org.spongepowered.asm.mixin.injection.Redirect;*/
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;
//?}

//? <1.21.10 {
@Mixin(value = ShaderInstance.class, priority = 1500)
//?} else {
/*
@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.ShaderInstance", priority = 1500)
*///?}
public abstract class ShaderSamplersMixin {

    //? <1.21.10 {
    @Shadow @Final private Map<String, Object> samplerMap;
    @Shadow @Final private List<String> samplerNames;
    @Shadow @Final private List<Integer> samplerLocations;
    @Shadow public abstract void markDirty();

    @Unique private ShaderSamplers tessera$samplers;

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

    //? >=1.20.5 {
    /** Update only the shader's declared Sampler0..Sampler11 slots, without building strings or boxing texture ids. */
    @ModifyConstant(method = "setDefaultUniforms", constant = @Constant(intValue = 12), require = 0)
    private int tessera$samplers(int count) {
        ShaderSamplers samplers = tessera$samplers;
        if (!FrameSpeed.shaders || samplers == null || count != ShaderSamplers.defaultSamplerCount()
                || samplers.count() != samplerLocations.size()) {
            return count;
        }
        samplers.setDefaults();
        markDirty();
        return 0;
    }
    //?}

    //? >=1.20.2 {
    @WrapOperation(method = "apply", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int tessera$applySamplers(List<?> list, Operation<Integer> original) {
        ShaderSamplers samplers = tessera$samplers;
        if (list == samplerLocations && samplers != null) {
            int size = original.call(list);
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
    //?} else {
    /*@Redirect(method = "apply", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int tessera$applySamplers(List<?> list) {
        ShaderSamplers samplers = tessera$samplers;
        int size = list.size();
        if (list == samplerLocations && samplers != null) {
            if (FrameSpeed.shaders && samplers.count() == size) {
                samplers.apply();
                return 0;
            }
            samplers.syncTo(samplerMap);
        }
        return size;
    }

    @Redirect(method = "clear", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int tessera$clearSamplers(List<?> list) {
        ShaderSamplers samplers = tessera$samplers;
        int size = list.size();
        if (list == samplerLocations && samplers != null) {
            if (FrameSpeed.shaders && samplers.count() == size) {
                samplers.clear();
                return 0;
            }
            samplers.syncTo(samplerMap);
        }
        return size;
    }
    *///?}
    //?}
}
