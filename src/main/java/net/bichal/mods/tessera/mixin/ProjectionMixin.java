package net.bichal.mods.tessera.mixin;

import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
//? >=26.1 {
/*import net.bichal.mods.tessera.compress.SceneView;
import net.bichal.mods.tessera.world.WorldDrawing;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
*///?}

/** From 26.1 on: what the world is drawn with, which {@link SceneViewMixin} is not told there. Empty before. */
@Mixin(GameRenderer.class)
public abstract class ProjectionMixin {

    //? >=26.1 {
    /*@ModifyArg(method = "renderLevel", require = 0, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"))
    private Matrix4f tessera$projection(Matrix4f projection) {
        SceneView.projection(projection);
        WorldDrawing.projection(projection);
        return projection;
    }

    /^* 26.3. ^/
    @ModifyArg(method = "renderLevel", require = 0, at = @At(value = "INVOKE", ordinal = 0, remap = false,
            target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
    private Matrix4f tessera$projectionLater(Matrix4f projection) {
        SceneView.projection(projection);
        WorldDrawing.projection(projection);
        return projection;
    }
    *///?}
}
