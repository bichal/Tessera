//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Vec3i;
import net.minecraft.util.FastColor;
import org.joml.Math;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Read the packed block vertices in place. The game works out the normal, the colour and the matrix again for each of the four
 * vertices, which nearly always have the same.
 */
public final class QuadCompiler {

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
        Vector3f temp = new Vector3f();
        int normal = ModelVertices.normal(pose.transformNormal(dir.getX(), dir.getY(), dir.getZ(), temp));
        Matrix4f m = pose.pose();
        float m00 = m.m00(), m01 = m.m01(), m02 = m.m02(), m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
        float m20 = m.m20(), m21 = m.m21(), m22 = m.m22(), m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
        int stride = out.tessera$stride();
        long p = out.tessera$reserveVertices(4);
        int abgr = 0, color = 0;
        //? if neoforge
        int bakedNormal = 0;
        for (int i = 0; i < 4; i++, p += stride) {
            int v = i * 8;
            if (i == 0 || brightness != null || tinted && data[v + 3] != color) {
                color = data[v + 3];
                abgr = color(color, brightness == null ? 1.0F : brightness[i], red, green, blue, alpha, tinted);
            }
            int uv = lights == null ? light : lights[i];
            //? if neoforge {
            int baked = data[v + 6];
            uv = Math.max(uv & 65535, baked & 65535) | Math.max(uv >>> 16, baked >>> 16) << 16;
            // applyBakedNormals changes the running normal only when a nonzero normal is supplied.
            int n = data[v + 7] & 0xFFFFFF;
            if (n != 0 && n != bakedNormal) {
                bakedNormal = n;
                temp.set((byte) n / 127f, (byte) (n >> 8) / 127f, (byte) (n >> 16) / 127f).mul(pose.normal());
                normal = ModelVertices.normal(temp);
            }
            //?}
            float x = Float.intBitsToFloat(data[v]), y = Float.intBitsToFloat(data[v + 1]), z = Float.intBitsToFloat(data[v + 2]);
            // As Matrix4f.transformPosition adds them up.
            ModelVertices.put(p, stride, Math.fma(m00, x, Math.fma(m10, y, Math.fma(m20, z, m30))),
                    Math.fma(m01, x, Math.fma(m11, y, Math.fma(m21, z, m31))), Math.fma(m02, x, Math.fma(m12, y, Math.fma(m22, z, m32))),
                    abgr, Float.intBitsToFloat(data[v + 4]), Float.intBitsToFloat(data[v + 5]), overlay, uv, normal);
        }
        return true;
    }

    private static int color(int color, float scale, float red, float green, float blue, float alpha, boolean tinted) {
        int r = (int) (tinted ? (color & 255) * scale * red : scale * red * 255.0F);
        int g = (int) (tinted ? (color >> 8 & 255) * scale * green : scale * green * 255.0F);
        int b = (int) (tinted ? (color >> 16 & 255) * scale * blue : scale * blue * 255.0F);
        int a = (int) (alpha * 255.0F);
        //? if neoforge {
        if (tinted) {
            a = (int) (alpha * (color >>> 24) / 255.0F * 255.0F);
        }
        //?}
        return FastColor.ABGR32.fromArgb32(FastColor.ARGB32.color(a, r, g, b));
    }
}
//?}
