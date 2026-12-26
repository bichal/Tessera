//? >=1.21 {
package net.bichal.mods.tessera.entity;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** A particle: a square turned to the camera, four vertices of position, texture, colour and light. */
public final class ParticleCompiler {

    private static final int SIZE = Math.abs(DirectVertexWriter.PARTICLE);

    private ParticleCompiler() {
    }

    //? if =1.21.11 || >=26.4 {
    /*public static void write(DirectVertexWriter out, float x, float y, float z, float rx, float ry, float rz, float rw,
                             float size, float u0, float u1, float v0, float v1, int color, int light) {
        int abgr = net.minecraft.util.ARGB.toABGR(color);
        Quaternionf rotation = new Quaternionf(rx, ry, rz, rw);
        Vector3f corner = new Vector3f();
        long p = out.tessera$reserveVertices(4);
        for (int i = 0; i < 4; i++) {
            boolean right = i < 2;
            boolean top = i == 1 || i == 2;
            corner.set(right ? 1f : -1f, top ? 1f : -1f, 0f).rotate(rotation).mul(size).add(x, y, z);
            put(p + i * SIZE, corner.x, corner.y, corner.z, right ? u1 : u0, top ? v0 : v1, abgr, light);
        }
    }
    *///?} else {
    public static void write(DirectVertexWriter out, Quaternionf rotation, float x, float y, float z, float size,
                             float u0, float u1, float v0, float v1, float red, float green, float blue, float alpha, int light) {
        int abgr = ((int) (alpha * 255.0F) & 255) << 24 | ((int) (blue * 255.0F) & 255) << 16
                | ((int) (green * 255.0F) & 255) << 8 | (int) (red * 255.0F) & 255;
        // The game turns all four corners. Two of them are the others seen from behind the centre.
        Vector3f corner = new Vector3f();
        rotation.transform(1.0F, -1.0F, 0.0F, corner).mul(size);
        long p = out.tessera$reserveVertices(4);
        put(p, corner.x + x, corner.y + y, corner.z + z, u1, v1, abgr, light);
        put(p + 2 * SIZE, x - corner.x, y - corner.y, z - corner.z, u0, v0, abgr, light);
        rotation.transform(1.0F, 1.0F, 0.0F, corner).mul(size);
        put(p + SIZE, corner.x + x, corner.y + y, corner.z + z, u1, v0, abgr, light);
        put(p + 3 * SIZE, x - corner.x, y - corner.y, z - corner.z, u0, v1, abgr, light);
    }

    //?}

    private static void put(long p, float x, float y, float z, float u, float v, int abgr, int light) {
        MemoryUtil.memPutFloat(p, x);
        MemoryUtil.memPutFloat(p + 4, y);
        MemoryUtil.memPutFloat(p + 8, z);
        MemoryUtil.memPutFloat(p + 12, u);
        MemoryUtil.memPutFloat(p + 16, v);
        MemoryUtil.memPutInt(p + 20, abgr);
        MemoryUtil.memPutInt(p + 24, light);
    }
}
//?}
