//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.bichal.mods.tessera.entity.ReusedPose;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** {@code fasterEntities}: a pose that takes the values of another ({@link PoseStackMixin}). */
@Mixin(PoseStack.Pose.class)
public abstract class PoseMixin implements ReusedPose {

    @Shadow
    @Final
    Matrix4f pose;
    @Shadow
    @Final
    Matrix3f normal;
    //? >=1.20.5
    @Shadow boolean trustedNormals;

    @Override
    public void tessera$copy(PoseStack.Pose of) {
        PoseMixin from = (PoseMixin) (Object) of;
        pose.set(from.pose);
        normal.set(from.normal);
        //? >=1.20.5
        trustedNormals = from.trustedNormals;
    }
}
//?}
