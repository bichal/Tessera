//? >=26.4 {
/*package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.bichal.mods.tessera.world.KnownSections;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/^* {@code fasterWorld}: from 26.4, the two places where the game goes through all the sections in view in every frame. ^/
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorMixin {

    @Shadow
    private SectionUpdateTracker sectionUpdateTracker;

    @WrapOperation(method = "extract", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections()Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
    private ObjectArrayList<RenderSection> tessera$toBuild(LevelRenderer renderer, Operation<ObjectArrayList<RenderSection>> original) {
        return KnownSections.toBuild(original.call(renderer), section -> {
            var marks = sectionUpdateTracker.getDirtyState(section.getSectionNode());
            return marks != null && marks.isDirty();
        });
    }

    @WrapOperation(method = "extractVisibleBlockEntities", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections()Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
    private ObjectArrayList<RenderSection> tessera$blockEntities(LevelRenderer renderer, Operation<ObjectArrayList<RenderSection>> original) {
        return KnownSections.withBlockEntities(original.call(renderer));
    }
}
*///?}
