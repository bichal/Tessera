//? if <=1.21.10 {
package net.bichal.mods.tessera.mixin;

//? if <1.21 {
/*import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
*///?} else {
import net.caffeinemc.mods.sodium.client.gui.options.OptionPage;
//?}
import net.bichal.mods.tessera.client.LegacySodiumPages;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Adds Tessera's settings to Sodium 0.5 – 0.7 and Embeddium 0.3's video settings screen. Only applied when that screen exists. */
@Pseudo
//? if <1.21 {
/*@Mixin(targets = "me.jellysquid.mods.sodium.client.gui.SodiumOptionsGUI", remap = false)
*///?} else {
@Mixin(targets = "net.caffeinemc.mods.sodium.client.gui.SodiumOptionsGUI", remap = false)
//?}
public abstract class LegacySodiumOptionsMixin {

    @Shadow
    private List<OptionPage> pages;

    @Shadow
    private void rebuildGUI() {
    }

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void tessera$addPages(Screen prevScreen, CallbackInfo ci) {
        LegacySodiumPages.addPages((Screen) (Object) this, this.pages, this::rebuildGUI);
    }
}
//?}
