package net.bichal.mods.tessera.mixin;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** Every texture the game has loaded, by location. */
@Mixin(TextureManager.class)
public interface TextureManagerAccessor {

    @Accessor("byPath")
    Map<?, AbstractTexture> tessera$byPath();
}
