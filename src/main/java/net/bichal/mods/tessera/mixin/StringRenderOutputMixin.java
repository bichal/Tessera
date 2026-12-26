//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * {@code fasterEntities}: the letters of a text are mostly in one texture. The buffer for them is asked for once and not for each
 * letter. Nothing else asks for one while a text is written, which is what would end this one.
 */
@Mixin(targets = "net.minecraft.client.gui.Font$StringRenderOutput")
public abstract class StringRenderOutputMixin {

    @Unique private RenderType tessera$type;
    @Unique private VertexConsumer tessera$buffer;

    @Redirect(method = "accept", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/MultiBufferSource;getBuffer(Lnet/minecraft/client/renderer/RenderType;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"),
            require = 0)
    private VertexConsumer tessera$buffer(MultiBufferSource buffers, RenderType type) {
        if (type == tessera$type && EntityDrawing.fast) {
            return tessera$buffer;
        }
        tessera$type = type;
        return tessera$buffer = buffers.getBuffer(type);
    }
}
//?}
