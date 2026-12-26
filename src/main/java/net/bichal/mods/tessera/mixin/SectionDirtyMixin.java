//? >=26.4 {
/*package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.KnownSections;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/^* {@code fasterWorld}: from 26.4, tells of the sections to build again. Required: without it, none would be. ^/
@Mixin(targets = "net.minecraft.client.SectionUpdateTracker$SectionDirtyState")
public abstract class SectionDirtyMixin {

    @Inject(method = {"<init>", "setDirty", "setSectionNode"}, at = @At("RETURN"), require = 3)
    private void tessera$marked(CallbackInfo ci) {
        KnownSections.marked();
    }
}
*///?}
