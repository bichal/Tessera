package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.bichal.mods.tessera.compress.SceneView;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? <26.1 {
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
//?} else
/*import net.minecraft.client.renderer.state.level.CameraRenderState;*/

/** {@code surfaceRelief} and what goes with it: the camera, while the world is drawn ({@link SceneView}). */
@Mixin(LevelRenderer.class)
public abstract class SceneViewMixin {

    //? <26.1 {
    @Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfo ci, @Local(argsOnly = true) Camera camera, @Local(argsOnly = true, ordinal = 0) Matrix4f rotation,
                               @Local(argsOnly = true, ordinal = 1) Matrix4f projection) {
        //? >=1.21.11 {
        /*Vec3 at = camera.position();
        *///?} else
        Vec3 at = camera.getPosition();
        SceneView.begin(projection, rotation, at.x, at.y, at.z);
    }
    //?} else {
    /*@Inject(method = {"renderLevel", "render"}, at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfo ci, @Local(argsOnly = true) CameraRenderState camera) {
        SceneView.begin(camera.viewRotationMatrix, camera.pos.x, camera.pos.y, camera.pos.z);
    }
    *///?}

    @Inject(method = {"renderLevel", "render"}, at = @At("RETURN"), require = 0)
    private void tessera$end(CallbackInfo ci) {
        SceneView.end();
    }
}
