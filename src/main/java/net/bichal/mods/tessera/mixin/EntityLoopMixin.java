//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.bichal.mods.tessera.entity.EntityBatches;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code fasterEntities}: where each entity of the world begins and ends, for {@link EntityBatches}. */
@Mixin(LevelRenderer.class)
public abstract class EntityLoopMixin {

    @Shadow
    @Final
    private RenderBuffers renderBuffers;
    @Shadow
    @Final
    private EntityRenderDispatcher entityRenderDispatcher;

    @Inject(method = "renderEntity", at = @At("HEAD"))
    private void tessera$begin(Entity entity, double x, double y, double z, float partialTick, PoseStack poses, MultiBufferSource buffers,
                               CallbackInfo ci) {
        EntityBatches.begin(renderBuffers.bufferSource(), entityRenderDispatcher.getRenderer(entity).getClass(), buffers instanceof OutlineBufferSource);
    }

    @Inject(method = "renderEntity", at = @At("RETURN"))
    private void tessera$end(CallbackInfo ci) {
        EntityBatches.end();
    }
}
//?}
