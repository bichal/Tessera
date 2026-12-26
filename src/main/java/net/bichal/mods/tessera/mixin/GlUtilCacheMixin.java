package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import com.mojang.blaze3d.platform.GlUtil;
import net.bichal.mods.tessera.frame.FrameSpeed;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?}

/**
 * {@code fasterFrames}: OpenGL vendor, renderer and version strings are fixed for the lifetime of the context.
 * F3 otherwise calls {@code glGetString} three times every frame.
 */
//? <1.21.10 {
@Mixin(GlUtil.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.platform.GlUtil")
*///?}
public abstract class GlUtilCacheMixin {

    //? <1.21.10 {
    @Unique private static String tessera$vendor;
    @Unique private static String tessera$renderer;
    @Unique private static String tessera$version;

    @Inject(method = "getVendor", at = @At("HEAD"), cancellable = true)
    private static void tessera$cachedVendor(CallbackInfoReturnable<String> cir) {
        if (FrameSpeed.debug && tessera$vendor != null) {
            cir.setReturnValue(tessera$vendor);
        }
    }

    @Inject(method = "getVendor", at = @At("RETURN"))
    private static void tessera$rememberVendor(CallbackInfoReturnable<String> cir) {
        if (FrameSpeed.debug && tessera$vendor == null && cir.getReturnValue() != null) {
            tessera$vendor = cir.getReturnValue();
        }
    }

    @Inject(method = "getRenderer", at = @At("HEAD"), cancellable = true)
    private static void tessera$cachedRenderer(CallbackInfoReturnable<String> cir) {
        if (FrameSpeed.debug && tessera$renderer != null) {
            cir.setReturnValue(tessera$renderer);
        }
    }

    @Inject(method = "getRenderer", at = @At("RETURN"))
    private static void tessera$rememberRenderer(CallbackInfoReturnable<String> cir) {
        if (FrameSpeed.debug && tessera$renderer == null && cir.getReturnValue() != null) {
            tessera$renderer = cir.getReturnValue();
        }
    }

    @Inject(method = "getOpenGLVersion", at = @At("HEAD"), cancellable = true)
    private static void tessera$cachedVersion(CallbackInfoReturnable<String> cir) {
        if (FrameSpeed.debug && tessera$version != null) {
            cir.setReturnValue(tessera$version);
        }
    }

    @Inject(method = "getOpenGLVersion", at = @At("RETURN"))
    private static void tessera$rememberVersion(CallbackInfoReturnable<String> cir) {
        if (FrameSpeed.debug && tessera$version == null && cir.getReturnValue() != null) {
            tessera$version = cir.getReturnValue();
        }
    }
    //?}
}
