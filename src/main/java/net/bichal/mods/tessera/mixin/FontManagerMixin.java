//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@code fasterEntities}: the font is asked for with each letter, and the game compares its name each time, sign by sign. */
@Mixin(FontManager.class)
public abstract class FontManagerMixin {

    @Shadow private volatile FontSet lastFontSetCache;

    /** What {@link #lastFontSetCache} was asked for with: mostly the same object. */
    @Unique private ResourceLocation tessera$name;
    @Unique private FontSet tessera$set;

    @Inject(method = "getFontSetCached", at = @At("HEAD"), cancellable = true)
    private void tessera$same(ResourceLocation name, CallbackInfoReturnable<FontSet> cir) {
        // The game forgets the set when it loads the fonts again.
        if (name == tessera$name && tessera$set != null && tessera$set == lastFontSetCache) {
            cir.setReturnValue(tessera$set);
        }
    }

    @Inject(method = "getFontSetCached", at = @At("RETURN"))
    private void tessera$remember(ResourceLocation name, CallbackInfoReturnable<FontSet> cir) {
        tessera$name = name;
        tessera$set = cir.getReturnValue();
    }
}
//?}
