package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? >=26.4 {
/*import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureProvider;
import org.spongepowered.asm.mixin.gen.Accessor;
*///?}

/** From 26.4 on: what the game keeps of a location, whatever is loaded for it at the moment. Empty before. */
//? >=26.4 {
/*@Mixin(targets = "net.minecraft.client.renderer.texture.TextureManager$Entry")
*///?} else
@Mixin(net.minecraft.client.renderer.texture.TextureManager.class)
public interface TextureEntryAccessor {

    //? >=26.4 {
    /*@Accessor("provider")
    TextureProvider<?, ?> tessera$provider();

    /^* Null until it is first drawn. ^/
    @Accessor("current")
    TextureHandle tessera$current();

    @Accessor("current")
    void tessera$setCurrent(TextureHandle texture);
    *///?}
}
