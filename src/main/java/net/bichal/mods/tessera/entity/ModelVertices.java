//? >=1.21 {
package net.bichal.mods.tessera.entity;

import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** The two layouts handled by BufferBuilder.addVertex with all attributes. */
final class ModelVertices {

    private ModelVertices() {
    }

    static int normal(Vector3f n) {
        return pack(n.x) | pack(n.y) << 8 | pack(n.z) << 16;
    }

    private static int pack(float n) {
        return (int) (Math.clamp(n, -1.0F, 1.0F) * 127.0F) & 255;
    }

    static void put(long p, int stride, float x, float y, float z, int abgr, float u, float v, int overlay, int light, int normal) {
        MemoryUtil.memPutFloat(p, x);
        MemoryUtil.memPutFloat(p + 4, y);
        MemoryUtil.memPutFloat(p + 8, z);
        MemoryUtil.memPutInt(p + 12, abgr);
        MemoryUtil.memPutFloat(p + 16, u);
        MemoryUtil.memPutFloat(p + 20, v);
        if (stride == DirectVertexWriter.ENTITY) {
            MemoryUtil.memPutInt(p + 24, overlay);
            MemoryUtil.memPutInt(p + 28, light);
        } else {
            MemoryUtil.memPutInt(p + 24, light);
            //? >=26.1
            /*return;*/
        }
        // The fourth normal byte is padding. Leave it untouched, just as the game does.
        MemoryUtil.memPutShort(p + stride - 4, (short) normal);
        MemoryUtil.memPutByte(p + stride - 2, (byte) (normal >> 16));
    }
}
//?}
