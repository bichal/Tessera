//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.GlyphCompiler;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code fasterEntities}: a letter, on a sign, over a mob or in a menu, written in one step. */
@Mixin(BakedGlyph.class)
public abstract class BakedGlyphMixin {

    @Shadow @Final private float u0;
    @Shadow @Final private float u1;
    @Shadow @Final private float v0;
    @Shadow @Final private float v1;
    @Shadow @Final private float left;
    @Shadow @Final private float right;
    @Shadow @Final private float up;
    @Shadow @Final private float down;

    @Unique private GlyphCompiler.Shape tessera$shape;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void tessera$render(boolean italic, float x, float y, Matrix4f matrix, VertexConsumer buffer,
                                float red, float green, float blue, float alpha, int light, CallbackInfo ci) {
        if (!EntityDrawing.fast) {
            return;
        }
        if (tessera$shape == null) {
            tessera$shape = new GlyphCompiler.Shape(u0, u1, v0, v1, left, right, up, down);
        }
        if (GlyphCompiler.write(buffer, tessera$shape, italic, x, y, matrix, red, green, blue, alpha, light)) {
            ci.cancel();
        }
    }
}
//?}
