package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import org.spongepowered.asm.mixin.Mixin;

//? <1.21.10 {
import org.spongepowered.asm.mixin.gen.Accessor;
//?}

/** Up to 1.21.4: where an image's pixels are (0 once closed). Later versions have {@code getPointer()}. */
@Mixin(NativeImage.class)
public interface NativeImageAccessor {

    //? <1.21.10 {
    @Accessor("pixels")
    long tessera$pixels();
    //?}
}
