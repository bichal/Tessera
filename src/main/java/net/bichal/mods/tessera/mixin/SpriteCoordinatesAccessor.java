//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** {@code fasterEntities}: what chests, signs, beds and shields draw through, to do the same in one step. */
@Mixin(SpriteCoordinateExpander.class)
public interface SpriteCoordinatesAccessor {

    @Accessor("delegate")
    VertexConsumer tessera$delegate();

    @Accessor("sprite")
    TextureAtlasSprite tessera$sprite();
}
//?}
