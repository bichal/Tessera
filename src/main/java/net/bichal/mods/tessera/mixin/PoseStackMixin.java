//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.ReusedPose;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Deque;

/**
 * {@code fasterEntities}: every part of a model begins with a copy of the pose of the one it belongs to, three objects that are thrown
 * away with its last cube. The copies that were given back are used again, as the game itself does from 1.21.5 on, and Sodium before.
 */
@Mixin(PoseStack.class)
public abstract class PoseStackMixin {

    /** Deeper than any model. */
    @Unique
    private static final int MOST = 16;

    @Shadow
    @Final
    private Deque<PoseStack.Pose> poseStack;

    @Unique
    private PoseStack.Pose[] tessera$free;
    @Unique
    private int tessera$count;

    @Inject(method = "pushPose", at = @At("HEAD"), cancellable = true)
    private void tessera$reuse(CallbackInfo ci) {
        if (tessera$count > 0) {
            PoseStack.Pose pose = tessera$free[--tessera$count];
            ((ReusedPose) (Object) pose).tessera$copy(poseStack.getLast());
            poseStack.addLast(pose);
            ci.cancel();
        }
    }

    @Redirect(method = "popPose", require = 0, at = @At(value = "INVOKE", target = "Ljava/util/Deque;removeLast()Ljava/lang/Object;", remap = false))
    private Object tessera$keep(Deque<PoseStack.Pose> poses) {
        PoseStack.Pose pose = poses.removeLast();
        if (EntityDrawing.fast && tessera$count < MOST) {
            if (tessera$free == null) {
                tessera$free = new PoseStack.Pose[MOST];
            }
            tessera$free[tessera$count++] = pose;
        }
        return pose;
    }
}
//?}
