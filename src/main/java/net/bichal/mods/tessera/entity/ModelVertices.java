//? >=1.21 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** The two layouts handled by BufferBuilder.addVertex with all attributes. */
final class ModelVertices {

    private static final Vector3f RENDER_THREAD = new Vector3f();

    private ModelVertices() {
    }

    /** What to transform into, for as long as one shape takes: a thread-local one costs more than some of them. */
    static Vector3f temp() {
        return RenderSystem.isOnRenderThread() ? RENDER_THREAD : new Vector3f();
    }

    static int normal(Vector3f n) {
        return pack(n.x) | pack(n.y) << 8 | pack(n.z) << 16;
    }

    /** What the game makes of a component, clamped after it is a whole number: {@code Math.clamp} of floats took a tenth of a frame. */
    static int pack(float n) {
        int whole = (int) (n * 127.0F);
        return (whole > 127 ? 127 : whole < -127 ? -127 : whole) & 255;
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
