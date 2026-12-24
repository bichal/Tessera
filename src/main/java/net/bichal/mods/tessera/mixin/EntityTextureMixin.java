package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.EntityMipmaps;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
//? >=1.21.10 {
/*import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
*///?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code entityMipmaps}: a texture the game makes of an image gets room for mip levels, and then the levels. Where the game
 * makes it in another way than expected, it stays without.
 */
//? >=1.21.10 {
/*@Mixin(net.minecraft.client.renderer.texture.ReloadableTexture.class)
*///?} else if <1.21 {
/*@Mixin(SimpleTexture.class)
*///?} else if fabric {
/*@Pseudo
@Mixin(value = SimpleTexture.class, targets = "net.minecraft.class_10537") // ReloadableTexture, from 1.21.4 on
*///?} else {
@Pseudo
@Mixin(value = SimpleTexture.class, targets = "net.minecraft.client.renderer.texture.ReloadableTexture") // from 1.21.4 on
//?}
public abstract class EntityTextureMixin {

    // method_65856: doLoad on Fabric 1.21.4, which the build for 1.21.1 has no name for.

    //? >=1.21.11 {
    /*@Shadow
    @Final
    private net.minecraft.resources.Identifier resourceId;
    *///?} else if >=1.21.10 {
    /*@Shadow
    @Final
    private net.minecraft.resources.ResourceLocation resourceId;
    *///?}

    @Unique
    private NativeImage[] tessera$levels;

    /** While the image is open: up to 1.21.3 the upload closes it. */
    //? >=1.21.11 {
    /*@Inject(method = {"doLoad", "method_65856"}, at = @At("HEAD"), require = 0)
    private void tessera$makeLevels(NativeImage image, CallbackInfo ci) {
    *///?} else {
    @Inject(method = {"doLoad", "method_65856"}, at = @At("HEAD"), require = 0)
    private void tessera$makeLevels(NativeImage image, boolean blur, boolean clamp, CallbackInfo ci) {
    //?}
        if (tessera$levels != null) {
            EntityMipmaps.close(tessera$levels); // the load before failed
        }
        EntityMipmaps.forget((AbstractTexture) (Object) this);
        boolean simple = ((Object) this).getClass() == SimpleTexture.class;
        //? >=1.21.10 {
        /*String name = resourceId.toString();
        *///?} else
        String name = simple ? GlTextures.locationOf((SimpleTexture) (Object) this) : "";
        tessera$levels = simple ? Health.<NativeImage[]>guard(Module.ENTITIES, () -> EntityMipmaps.make(name, image), null) : null;
    }

    //? >=1.21.10 {
    /*@ModifyArg(method = {"doLoad", "method_65856"}, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuDevice;createTexture(Ljava/util/function/Supplier;ILcom/mojang/blaze3d/textures/TextureFormat;IIII)Lcom/mojang/blaze3d/textures/GpuTexture;"),
            index = 6, require = 0)
    private int tessera$room(int levels) {
        return tessera$levels == null ? levels : tessera$levels.length;
    }

    /^* 26.2. ^/
    @ModifyArg(method = {"doLoad", "method_65856"}, at = @At(value = "INVOKE", remap = false, target = "Lcom/mojang/blaze3d/systems/GpuDevice;createTexture(Ljava/util/function/Supplier;ILcom/mojang/blaze3d/GpuFormat;IIII)Lcom/mojang/blaze3d/textures/GpuTexture;"),
            index = 6, require = 0)
    private int tessera$roomLater(int levels) {
        return tessera$levels == null ? levels : tessera$levels.length;
    }

    /^* 26.3. ^/
    @ModifyArg(method = {"doLoad", "method_65856"}, at = @At(value = "INVOKE", remap = false, target = "Lcom/mojang/renderpearl/api/device/GpuDevice;createTexture(Ljava/util/function/Supplier;ILcom/mojang/renderpearl/api/GpuFormat;IIII)Lcom/mojang/renderpearl/api/textures/GpuTexture;"),
            index = 6, require = 0)
    private int tessera$roomLatest(int levels) {
        return tessera$levels == null ? levels : tessera$levels.length;
    }

    /^* 1.21.5. ^/
    @ModifyArg(method = {"doLoad", "method_65856"}, at = @At(value = "INVOKE", remap = false, target = "Lcom/mojang/blaze3d/systems/GpuDevice;createTexture(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/textures/TextureFormat;III)Lcom/mojang/blaze3d/textures/GpuTexture;"),
            index = 4, require = 0)
    private int tessera$roomBefore(int levels) {
        return tessera$levels == null ? levels : tessera$levels.length;
    }
    *///?} else {
    @ModifyArg(method = {"doLoad", "method_65856"}, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/TextureUtil;prepareImage(IIII)V"),
            index = 1, require = 0)
    private int tessera$room(int maxLevel) {
        return tessera$levels == null ? maxLevel : tessera$levels.length - 1;
    }
    //?}

    @Inject(method = {"doLoad", "method_65856"}, at = @At("RETURN"), require = 0)
    private void tessera$fillLevels(CallbackInfo ci) {
        NativeImage[] levels = tessera$levels;
        tessera$levels = null;
        if (levels != null && !Health.guard(Module.ENTITIES, () -> EntityMipmaps.upload((AbstractTexture) (Object) this, levels))) {
            EntityMipmaps.close(levels); // turned off meanwhile; closing them twice does nothing
        }
    }
}
