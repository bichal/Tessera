//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** A letter: four vertices of position, colour, texture and light. */
public final class GlyphCompiler {

    private static final ThreadLocal<Vector3f> TEMP = ThreadLocal.withInitial(Vector3f::new);

    private GlyphCompiler() {
    }

    /** Where a letter is in its texture, and how it lies around the point where it is written. */
    public record Shape(float u0, float u1, float v0, float v1, float left, float right, float up, float down) {
    }

    public static boolean write(VertexConsumer consumer, Shape shape, boolean italic, float x, float y, Matrix4f matrix,
                                float red, float green, float blue, float alpha, int light) {
        return write(DirectVertexWriter.text(consumer), shape, italic, x, y, matrix, red, green, blue, alpha, light);
    }

    static boolean write(DirectVertexWriter out, Shape shape, boolean italic, float x, float y, Matrix4f matrix,
                         float red, float green, float blue, float alpha, int light) {
        if (out == null) {
            return false;
        }
        float left = x + shape.left, right = x + shape.right, top = y + shape.up, bottom = y + shape.down;
        float topSlant = italic ? 1.0F - 0.25F * shape.up : 0.0F, bottomSlant = italic ? 1.0F - 0.25F * shape.down : 0.0F;
        int abgr = ((int) (alpha * 255.0F) & 255) << 24 | ((int) (blue * 255.0F) & 255) << 16
                | ((int) (green * 255.0F) & 255) << 8 | (int) (red * 255.0F) & 255;
        Vector3f temp = TEMP.get();
        long p = out.tessera$reserveVertices(4);
        put(p, matrix.transformPosition(left + topSlant, top, 0.0F, temp), abgr, shape.u0, shape.v0, light);
        put(p + DirectVertexWriter.TEXT, matrix.transformPosition(left + bottomSlant, bottom, 0.0F, temp), abgr, shape.u0, shape.v1, light);
        put(p + 2 * DirectVertexWriter.TEXT, matrix.transformPosition(right + bottomSlant, bottom, 0.0F, temp), abgr, shape.u1, shape.v1, light);
        put(p + 3 * DirectVertexWriter.TEXT, matrix.transformPosition(right + topSlant, top, 0.0F, temp), abgr, shape.u1, shape.v0, light);
        return true;
    }

    private static void put(long p, Vector3f position, int abgr, float u, float v, int light) {
        MemoryUtil.memPutFloat(p, position.x);
        MemoryUtil.memPutFloat(p + 4, position.y);
        MemoryUtil.memPutFloat(p + 8, position.z);
        MemoryUtil.memPutInt(p + 12, abgr);
        MemoryUtil.memPutFloat(p + 16, u);
        MemoryUtil.memPutFloat(p + 20, v);
        MemoryUtil.memPutInt(p + 24, light);
    }
}
//?}
