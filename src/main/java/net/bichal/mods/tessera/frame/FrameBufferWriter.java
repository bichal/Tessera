//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.frame;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.util.FastColor;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteOrder;

/**
 * Bulk vertex copying into vanilla {@link BufferBuilder} instances for cached GUI/F3 geometry.
 */
public interface FrameBufferWriter {

    static boolean isSupported(ByteBufferBuilder buffer, VertexFormat.Mode mode, VertexFormat format) {
        if (mode != VertexFormat.Mode.QUADS || buffer.getClass() != ByteBufferBuilder.class
                || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
            return false;
        }
        return format == DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP
                || format == DefaultVertexFormat.POSITION_COLOR;
    }

    static FrameBufferWriter of(VertexConsumer consumer, VertexFormat expectedFormat) {
        if (consumer.getClass() == BufferBuilder.class && consumer instanceof FrameBufferWriter writer
                && writer.tessera$matchesFrameFormat(expectedFormat)) {
            return writer;
        }
        return null;
    }

    boolean tessera$matchesFrameFormat(VertexFormat expectedFormat);

    int tessera$frameVertexSize();

    long tessera$frameReserve(int vertexCount);

    static void copyLongs(FrameBufferWriter writer, long[] words, int vertexCount) {
        long base = writer.tessera$frameReserve(vertexCount);
        for (int i = 0; i < words.length; i++) {
            MemoryUtil.memPutLong(base + ((long) i << 3), words[i]);
        }
    }

    /**
     * Writes the exact four {@code POSITION_COLOR} vertices of {@code GuiGraphics.fill(minX, minY, maxX, maxY, 0, argb)}
     * under a pure Z-translation matrix (translation {@code (0, 0, z)}).
     */
    static void fillRect(FrameBufferWriter writer, int minX, int minY, int maxX, int maxY, float z, int argb) {
        if (minX < maxX) {
            int tmp = minX;
            minX = maxX;
            maxX = tmp;
        }
        if (minY < maxY) {
            int tmp = minY;
            minY = maxY;
            maxY = tmp;
        }
        int abgr = FastColor.ABGR32.fromArgb32(argb);
        float x0 = (float) minX;
        float y0 = (float) minY;
        float x1 = (float) maxX;
        float y1 = (float) maxY;
        long p = writer.tessera$frameReserve(4);
        MemoryUtil.memPutFloat(p, x0);
        MemoryUtil.memPutFloat(p + 4L, y0);
        MemoryUtil.memPutFloat(p + 8L, z);
        MemoryUtil.memPutInt(p + 12L, abgr);

        MemoryUtil.memPutFloat(p + 16L, x0);
        MemoryUtil.memPutFloat(p + 20L, y1);
        MemoryUtil.memPutFloat(p + 24L, z);
        MemoryUtil.memPutInt(p + 28L, abgr);

        MemoryUtil.memPutFloat(p + 32L, x1);
        MemoryUtil.memPutFloat(p + 36L, y1);
        MemoryUtil.memPutFloat(p + 40L, z);
        MemoryUtil.memPutInt(p + 44L, abgr);

        MemoryUtil.memPutFloat(p + 48L, x1);
        MemoryUtil.memPutFloat(p + 52L, y0);
        MemoryUtil.memPutFloat(p + 56L, z);
        MemoryUtil.memPutInt(p + 60L, abgr);
    }
}
//?}
