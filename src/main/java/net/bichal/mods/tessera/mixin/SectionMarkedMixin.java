//? >=1.21.10 && <26.4 {
/*package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.KnownSections;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/^* {@code fasterWorld}: up to 26.1, tells of the sections to build again. Required: without it, none would be. From 26.2 on the marks are elsewhere. ^/
@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class SectionMarkedMixin {

    @Inject(method = {"reset", "setDirty"}, at = @At("RETURN"), require = 2)
    private void tessera$marked(CallbackInfo ci) {
        KnownSections.marked();
    }
}
*///?}
