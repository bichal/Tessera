package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;

//? <1.21.11 {
import org.spongepowered.asm.mixin.gen.Accessor;
//?}

/** Up to 1.21.10: where an animated sprite is in its sequence. From 1.21.11 the class is gone (empty then). */
//? <1.21.11 {
@Mixin(targets = "net.minecraft.client.renderer.texture.SpriteContents$Ticker")
//?} else
/*@Mixin(net.minecraft.client.renderer.texture.SpriteContents.class)*/
public interface SpriteTickerAccessor {

    //? <1.21.11 {
    @Accessor("frame")
    int tessera$frame();

    @Accessor("subFrame")
    int tessera$subFrame();
    //?}
}
