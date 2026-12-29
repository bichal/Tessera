//? <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.PoseStack;

/** A pose of the game's stack that is used again. */
public interface ReusedPose {

    void tessera$copy(PoseStack.Pose of);
}
//?}
