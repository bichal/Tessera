//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import java.nio.ByteOrder;

/** The size of a vertex is also the tag of its layout, below zero where another has the same. Only the game's own buffers of quads have one. */
public interface DirectVertexWriter {

    int BLOCK = 32;
    int ENTITY = 36;
    int TEXT = 28;
    int PARTICLE = -28;

    static int stride(ByteBufferBuilder buffer, VertexFormat.Mode mode, VertexFormat format) {
        if (mode != VertexFormat.Mode.QUADS || buffer.getClass() != ByteBufferBuilder.class
                || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
            return 0;
        }
        if (format == DefaultVertexFormat.NEW_ENTITY && format.getVertexSize() == ENTITY) {
            return ENTITY;
        }
        if (format == DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP && format.getVertexSize() == TEXT) {
            return TEXT;
        }
        if (format == DefaultVertexFormat.PARTICLE && format.getVertexSize() == -PARTICLE) {
            return PARTICLE;
        }
        return format == DefaultVertexFormat.BLOCK && format.getVertexSize() == BLOCK ? BLOCK : 0;
    }

    /** What {@code consumer} writes to, if it is the game's own and nothing else changes the vertices on the way. */
    static DirectVertexWriter model(VertexConsumer consumer) {
        // A subclass inherits the mixin too. It may intercept any of the individual attributes.
        if (consumer.getClass() == BufferBuilder.class && consumer instanceof DirectVertexWriter writer) {
            int stride = writer.tessera$stride();
            if (stride == ENTITY || stride == BLOCK) {
                return writer;
            }
        }
        return null;
    }

    /** The same for letters. */
    static DirectVertexWriter text(VertexConsumer consumer) {
        return consumer.getClass() == BufferBuilder.class && consumer instanceof DirectVertexWriter writer && writer.tessera$stride() == TEXT
                ? writer : null;
    }

    /** The same for particles. */
    static DirectVertexWriter particle(VertexConsumer consumer) {
        return consumer.getClass() == BufferBuilder.class && consumer instanceof DirectVertexWriter writer && writer.tessera$stride() == PARTICLE
                ? writer : null;
    }

    int tessera$stride();

    /** Valid until the next reservation. Never call out to the model or a consumer while holding it. */
    long tessera$reserveVertices(int count);
}
//?}
