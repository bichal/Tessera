package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
//? >=1.21 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
//?}

import java.nio.ByteBuffer;
import java.util.function.Consumer;
//?}

/** Up to 1.21.4: what a worker made of one layer of a section, whichever class of the game it is in. */
public final class LayerMesh {

    //? <1.21.10 {
    //? >=1.21 {
    private final MeshData data;

    public LayerMesh(MeshData data) {
        this.data = data;
    }
    //?} else {
    /*private static BufferBuilder builder;

    private final BufferBuilder.RenderedBuffer data;

    public LayerMesh(BufferBuilder.RenderedBuffer data) {
        this.data = data;
    }
    *///?}

    /** Whether it is made of quads of the game's own format, in the order of their vertices: all that a region can take. */
    boolean plain() {
        var state = data.drawState();
        int count = state.vertexCount();
        return state.format() == DefaultVertexFormat.BLOCK && state.format().getVertexSize() == 32 && state.mode() == VertexFormat.Mode.QUADS
                && count > 0 && count % 4 == 0 && state.indexCount() == count / 4 * 6
                //? >=1.21 {
                && state.format().getOffset(VertexFormatElement.POSITION) == 0 && data.indexBuffer() == null
                //?} else
                /*&& state.format().getElements().get(0) == DefaultVertexFormat.ELEMENT_POSITION && state.sequentialIndex() && !state.indexOnly()*/
                && data.vertexBuffer().remaining() == count * 32;
    }

    int vertices() {
        return data.drawState().vertexCount();
    }

    ByteBuffer bytes() {
        return data.vertexBuffer();
    }

    void close() {
        //? >=1.21 {
        data.close();
        //?} else
        /*data.release();*/
    }

    /** Gives a section's own buffer, which is bound, the vertices that the consumer writes. Render thread. */
    static void upload(VertexBuffer buffer, int vertices, Consumer<ByteBuffer> writer) {
        VertexFormat format = DefaultVertexFormat.BLOCK;
        int bytes = vertices * format.getVertexSize();
        //? >=1.21 {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(bytes)) {
            memory.reserve(bytes);
            MeshData data = new MeshData(memory.build(), new MeshData.DrawState(format, vertices, vertices / 4 * 6, VertexFormat.Mode.QUADS, VertexFormat.IndexType.least(vertices)));
            writer.accept(data.vertexBuffer());
            buffer.upload(data);
        }
        //?} else {
        /*if (builder == null) {
            builder = new BufferBuilder(bytes);
        }
        builder.begin(VertexFormat.Mode.QUADS, format);
        for (int i = 0; i < vertices; i++) {
            for (VertexFormatElement element : format.getElements()) {
                if (element.getUsage() != VertexFormatElement.Usage.PADDING) {
                    builder.nextElement(); // which goes past the padding as well
                }
            }
            builder.endVertex();
        }
        BufferBuilder.RenderedBuffer data = builder.end();
        writer.accept(data.vertexBuffer());
        buffer.upload(data);
        *///?}
    }
    //?}
}
