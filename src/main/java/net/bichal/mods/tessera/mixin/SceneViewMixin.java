package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.compress.SceneView;
import net.bichal.mods.tessera.selftest.ModesRun;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? >=1.20.5 {
import com.llamalad7.mixinextras.sugar.Local;
//?} else {
/*import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
*///?}
//? <26.1 {
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
//?} else
/*import net.minecraft.client.renderer.state.level.CameraRenderState;*/

/** {@code surfaceRelief} and what goes with it: the camera, while the world is drawn ({@link SceneView}). */
@Mixin(LevelRenderer.class)
public abstract class SceneViewMixin {

    //? <1.20.5 {
    /*@Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
    private void tessera$begin(PoseStack pose, float partial, long nanos, boolean outline, Camera camera, GameRenderer renderer,
                               LightTexture light, Matrix4f projection, CallbackInfo ci) {
        Vec3 at = camera.getPosition();
        SceneView.begin(projection, pose.last().pose(), at.x, at.y, at.z);
        WorldDrawing.projection(projection);
    }
    *///?} else <26.1 {
    @Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
    private void tessera$begin(CallbackInfo ci, @Local(argsOnly = true) Camera camera, @Local(argsOnly = true, ordinal = 0) Matrix4f rotation,
                               @Local(argsOnly = true, ordinal = 1) Matrix4f projection) {
        //? >=1.21.11 {
        /*Vec3 at = camera.position();
        *///?} else
        Vec3 at = camera.getPosition();
        SceneView.begin(projection, rotation, at.x, at.y, at.z);
        WorldDrawing.projection(projection);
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
        if (TesseraSelfTest.ENABLED) {
            ModesRun.frame();
        }
    }
}
