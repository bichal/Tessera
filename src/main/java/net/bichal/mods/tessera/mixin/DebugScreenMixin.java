package net.bichal.mods.tessera.mixin;

import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
//? if <1.21.11 {
import net.bichal.mods.tessera.gui.DebugOverlay;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
//?}

/**
 * Up to 1.21.8: Tessera's lines at the end of F3's right column. From 1.21.9 on that method is gone, and they are debug
 * screen entries: {@link DebugScreenEntriesMixin}.
 */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugScreenMixin {

    // method_1839: its name on Fabric 1.21.5 - 1.21.8, which the build for 1.21.10 has none for.

    //? if <1.21.11 {
    @Inject(method = {"getSystemInformation", "method_1839"}, at = @At("RETURN"), require = 0)
    private void tessera$addLines(CallbackInfoReturnable<List<String>> cir) {
        DebugOverlay.addF3Lines(cir.getReturnValue());
    }
    //?}
}
