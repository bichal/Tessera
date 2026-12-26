package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import net.bichal.mods.tessera.frame.DebugCaches;
import net.minecraft.client.gui.font.FontSet;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//?}

/** Invalidates cached F3 text vertices whenever a {@link FontSet} rebuilds or closes its glyph textures. */
//? <1.21.10 {
@Mixin(FontSet.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "net.minecraft.client.gui.font.FontSet")
*///?}
public abstract class FontReloadMixin {

    //? <1.21.10 {
    @Inject(method = "closeTextures", at = @At("HEAD"), require = 0)
    private void tessera$fontChanged(CallbackInfo ci) {
        DebugCaches.fontReloaded();
    }
    //?}
}
