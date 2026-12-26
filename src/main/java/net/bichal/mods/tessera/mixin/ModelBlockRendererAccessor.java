//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ModelBlockRenderer.class)
public interface ModelBlockRendererAccessor {

    @Accessor("blockColors")
    BlockColors tessera$blockColors();
}
//?}
