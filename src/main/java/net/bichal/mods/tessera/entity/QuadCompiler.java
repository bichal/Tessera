//? >=1.21 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.PoseStack;
//? if >=26.1 {
/*import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.client.resources.model.geometry.BakedQuad;
*///?} else {
import net.minecraft.client.renderer.block.model.BakedQuad;
//?}
//? if >=1.21.11
/*import net.minecraft.client.model.geom.builders.UVPair;*/
//? if >=1.21.10 && <26.1
/*import net.minecraft.client.renderer.LightTexture;*/
//? if <1.21.11 {
import net.minecraft.core.Vec3i;
import org.joml.Math;
import org.joml.Matrix4f;
//?}
//? if >=1.21.10 {
/*import net.minecraft.util.ARGB;
*///?} else {
import net.minecraft.util.FastColor;
//?}
import org.joml.Vector3f;
//? if >=1.21.11
/*import org.joml.Vector3fc;*/

/**
 * Read the packed block vertices in place. The game works out the normal, the colour and the matrix again for each of the four
 * vertices, which nearly always have the same.
 */
public final class QuadCompiler {

    private QuadCompiler() {
    }

    //? if <1.21.11 {
    public static boolean write(DirectVertexWriter out, PoseStack.Pose pose, BakedQuad quad, float[] brightness,
                                float red, float green, float blue, float alpha, int[] lights, int light, int overlay, boolean tinted) {
        if (out == null || quad.getClass() != BakedQuad.class) {
            return false;
        }
        int[] data = quad./*? if >=1.21.10 {*//*vertices()*//*?} else {*/ getVertices() /*?}*/;
        if (data.length != 32 || (lights != null && lights.length < 4) || (brightness != null && brightness.length < 4)) {
            return false;
        }
        Vec3i dir = quad./*? if >=1.21.10 {*//*direction().getUnitVec3i()*//*?} else {*/ getDirection().getNormal() /*?}*/;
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
            //? if >=1.21.10
            /*uv = LightTexture.lightCoordsWithEmission(uv, quad.lightEmission());*/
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
        //? if >=1.21.10 {
        /*return ARGB.toABGR(ARGB.color(a, r, g, b));
        *///?} else {
        return FastColor.ABGR32.fromArgb32(FastColor.ARGB32.color(a, r, g, b));
        //?}
    }
    //?} else {
    /*//? if >=26.1 {
    public static boolean write(DirectVertexWriter out, PoseStack.Pose pose, BakedQuad quad, QuadInstance instance) {
        if (out == null || instance.getClass() != QuadInstance.class) {
            return false;
        }
        int emission = quad.materialInfo().lightEmission(), overlay = instance.overlayCoords();
    //?} else {
    /^public static boolean write(DirectVertexWriter out, PoseStack.Pose pose, BakedQuad quad, float[] brightness,
                                float red, float green, float blue, float alpha, int[] lights, int light, int overlay) {
        if (out == null || brightness != null && brightness.length < 4 || lights != null && lights.length < 4) {
            return false;
        }
        int emission = quad.lightEmission();
    ^///?}
        Vector3f temp = new Vector3f();
        int normal = ModelVertices.normal(pose.transformNormal(quad.direction().getUnitVec3f(), temp));
        int stride = out.tessera$stride();
        long p = out.tessera$reserveVertices(4);
        int abgr = 0;
        //? if <26.1 || >=26.4
        float shade = 0.0F;
        //? if neoforge {
        int bakedColor = 0, bakedNormal = 0;
        //?}
        for (int i = 0; i < 4; i++, p += stride) {
            boolean another = i == 0;
            //? if neoforge {
            another |= quad.bakedColors().color(i) != bakedColor;
            bakedColor = quad.bakedColors().color(i);
            //?}
            //? if >=26.4 {
            another |= instance.getBrightness(i) != shade;
            shade = instance.getBrightness(i);
            //?} else if >=26.1 {
            /^another = true;
            ^///?} else {
            /^float scale = brightness == null ? 1.0F : brightness[i];
            another |= scale != shade;
            shade = scale;
            ^///?}
            if (another) {
                //? if >=26.4 {
                int color = instance.getColor();
                //?} else if >=26.1 {
                /^int color = instance.getColor(i);
                ^///?} else {
                /^int color = ARGB.colorFromFloat(alpha, shade * red, shade * green, shade * blue);
                ^///?}
                //? if neoforge
                color = ARGB.multiply(color, bakedColor);
                //? if >=26.4
                color = ARGB.scaleRGB(color, (int) shade);
                abgr = ARGB.toABGR(color);
            }
            //? if neoforge {
            // applyBakedNormals changes the running normal only when a nonzero normal is supplied.
            int n = quad.bakedNormals().normal(i) & 0xFFFFFF;
            if (n != 0 && n != bakedNormal) {
                bakedNormal = n;
                temp.set((byte) n / 127f, (byte) (n >> 8) / 127f, (byte) (n >> 16) / 127f).mul(pose.normal());
                normal = ModelVertices.normal(temp);
            }
            //?}
            //? if >=26.1 {
            int uv = instance.getLightCoordsWithEmission(i, emission);
            //?} else {
            /^int uv = LightTexture.lightCoordsWithEmission(lights == null ? light : lights[i], emission);
            ^///?}
            Vector3fc at = quad.position(i);
            pose.pose().transformPosition(at.x(), at.y(), at.z(), temp);
            long sprite = quad.packedUV(i);
            ModelVertices.put(p, stride, temp.x, temp.y, temp.z, abgr, UVPair.unpackU(sprite), UVPair.unpackV(sprite), overlay, uv, normal);
        }
        return true;
    }
    *///?}
}
//?}
