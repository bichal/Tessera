//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Vec3i;
import net.minecraft.util.FastColor;
import org.joml.Vector3f;

/** Read the packed block vertices in place. A uniform light needs neither of the two four-element arrays. */
public final class QuadCompiler {

    private static final ThreadLocal<Vector3f> TEMP = ThreadLocal.withInitial(Vector3f::new);

    private QuadCompiler() {
    }

    public static boolean write(DirectVertexWriter out, PoseStack.Pose pose, BakedQuad quad, float[] brightness,
                                float red, float green, float blue, float alpha, int[] lights, int light, int overlay, boolean tinted) {
        if (out == null || quad.getClass() != BakedQuad.class) {
            return false;
        }
        int[] data = quad.getVertices();
        if (data.length != 32 || (lights != null && lights.length < 4) || (brightness != null && brightness.length < 4)) {
            return false;
        }
        Vec3i dir = quad.getDirection().getNormal();
        Vector3f temp = TEMP.get();
        int normal = ModelVertices.normal(pose.transformNormal(dir.getX(), dir.getY(), dir.getZ(), temp));
        int stride = out.tessera$stride();
        long p = out.tessera$reserveVertices(4);
        for (int i = 0; i < 4; i++, p += stride) {
            int v = i * 8;
            int color = data[v + 3];
            float scale = brightness == null ? 1.0F : brightness[i];
            int r = (int) (tinted ? (color & 255) * scale * red : scale * red * 255.0F);
            int g = (int) (tinted ? (color >> 8 & 255) * scale * green : scale * green * 255.0F);
            int b = (int) (tinted ? (color >> 16 & 255) * scale * blue : scale * blue * 255.0F);
            int a = (int) (alpha * 255.0F);
            int uv = lights == null ? light : lights[i];
            //? if neoforge {
            if (tinted) {
                a = (int) (alpha * (color >>> 24) / 255.0F * 255.0F);
            }
            int baked = data[v + 6];
            uv = Math.max(uv & 65535, baked & 65535) | Math.max(uv >>> 16, baked >>> 16) << 16;
            // applyBakedNormals changes the running normal only when a nonzero normal is supplied.
            int n = data[v + 7];
            if ((n & 0xFFFFFF) != 0) {
                temp.set((byte) n / 127f, (byte) (n >> 8) / 127f, (byte) (n >> 16) / 127f).mul(pose.normal());
                normal = ModelVertices.normal(temp);
            }
            //?}
            int abgr = FastColor.ABGR32.fromArgb32(FastColor.ARGB32.color(a, r, g, b));
            pose.pose().transformPosition(Float.intBitsToFloat(data[v]), Float.intBitsToFloat(data[v + 1]),
                    Float.intBitsToFloat(data[v + 2]), temp);
            ModelVertices.put(p, stride, temp, abgr, Float.intBitsToFloat(data[v + 4]), Float.intBitsToFloat(data[v + 5]),
                    overlay, uv, normal);
        }
        return true;
    }
}
//?}
