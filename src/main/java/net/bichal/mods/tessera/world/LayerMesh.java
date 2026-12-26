package net.bichal.mods.tessera.world;

//? <26.4 {
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
//?}
//? <1.21.10 {
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import java.util.function.Consumer;
//?}
//? >=1.21 && <26.4 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
//?}

/** What a worker made of one layer of a section, whichever class of the game it is in. */
public final class LayerMesh {

    //? >=1.21 && <26.4 {
    /** Whether a {@code MeshData} is made of standard block quads, either sequential or with aligned sorted indices. */
    static boolean plain(MeshData data, boolean sorted) {
        var state = data.drawState();
        int count = state.vertexCount();
        int stride = state.format().getVertexSize();
        if (state.format() != DefaultVertexFormat.BLOCK || stride < 12 || (stride & 3) != 0
                || state.mode() != VertexFormat.Mode.QUADS || count <= 0 || count % 4 != 0
                || state.indexCount() != count / 4 * 6
                || state.format().getOffset(VertexFormatElement.POSITION) != 0
                || data.vertexBuffer().remaining() != count * stride) {
            return false;
        }
        if (!sorted) {
            return data.indexBuffer() == null;
        }
        ByteBuffer indices = data.indexBuffer();
        return indices != null && indices.remaining() == state.indexCount() * state.indexType().bytes
                && indices.remaining() % Integer.BYTES == 0;
    }
    //?}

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

    /** Whether this upload only replaces sorted indices, without touching the section's vertices (up to 1.20.6). */
    boolean indexOnly() {
        //? >=1.21 {
        return false;
        //?} else
        /*return data.drawState().indexOnly();*/
    }

    /** Whether it is made of quads of the game's own format, either sequential or with sorted quad indices. */
    boolean plain(boolean sorted) {
        //? >=1.21 {
        return plain(data, sorted);
        //?} else {
        /*var state = data.drawState();
        int count = state.vertexCount();
        if (state.format() != DefaultVertexFormat.BLOCK || state.format().getVertexSize() != 32 || state.mode() != VertexFormat.Mode.QUADS
                || count <= 0 || count % 4 != 0 || state.indexCount() != count / 4 * 6
                || state.format().getElements().get(0) != DefaultVertexFormat.ELEMENT_POSITION || state.indexOnly()
                || data.vertexBuffer().remaining() != count * 32) {
            return false;
        }
        if (!sorted) {
            return state.sequentialIndex();
        }
        return !state.sequentialIndex() && data.indexBuffer().remaining() == state.indexCount() * state.indexType().bytes
                && data.indexBuffer().remaining() % 4 == 0;
        *///?}
    }

    /** Whether an index-only upload carries sorted quad indices of the expected size (up to 1.20.6). */
    boolean plainIndices() {
        //? >=1.21 {
        return false;
        //?} else {
        /*var state = data.drawState();
        int count = state.vertexCount();
        return state.indexOnly() && !state.sequentialIndex() && state.mode() == VertexFormat.Mode.QUADS
                && count > 0 && count % 4 == 0 && state.indexCount() == count / 4 * 6
                && data.indexBuffer().remaining() == state.indexCount() * state.indexType().bytes
                && data.indexBuffer().remaining() % 4 == 0;
        *///?}
    }

    int vertices() {
        return data.drawState().vertexCount();
    }

    ByteBuffer bytes() {
        return data.vertexBuffer();
    }

    ByteBuffer indices() {
        return data.indexBuffer();
    }

    int indexType() {
        return data.drawState().indexType().asGLType;
    }

    void close() {
        //? >=1.21 {
        data.close();
        //?} else
        /*data.release();*/
    }

    /** Gives a section's own buffer, which is bound, the vertices (and sorted indices, if any) that the consumers write. Render thread. */
    static void upload(VertexBuffer buffer, int vertices, Consumer<ByteBuffer> writer, int indexBytes, Consumer<ByteBuffer> indexWriter) {
        VertexFormat format = DefaultVertexFormat.BLOCK;
        int bytes = vertices * format.getVertexSize();
        //? >=1.21 {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(bytes + indexBytes)) {
            memory.reserve(bytes);
            VertexFormat.IndexType type = indexWriter != null
                    ? (indexBytes == vertices / 4 * 6 * VertexFormat.IndexType.SHORT.bytes ? VertexFormat.IndexType.SHORT : VertexFormat.IndexType.INT)
                    : VertexFormat.IndexType.least(vertices);
            MeshData data = new MeshData(memory.build(), new MeshData.DrawState(format, vertices, vertices / 4 * 6, VertexFormat.Mode.QUADS, type));
            writer.accept(data.vertexBuffer());
            ByteBufferBuilder.Result sorted = null;
            if (indexWriter != null) {
                memory.reserve(indexBytes);
                sorted = memory.build();
                indexWriter.accept(sorted.byteBuffer());
            }
            buffer.upload(data);
            if (sorted != null) {
                buffer.uploadIndexBuffer(sorted);
            }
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
        if (indexWriter != null) {
            builder.setQuadSorting(points -> new int[points.length]);
        }
        BufferBuilder.RenderedBuffer data = builder.end();
        try {
            writer.accept(data.vertexBuffer());
            if (indexWriter != null) {
                indexWriter.accept(data.indexBuffer());
            }
        } catch (RuntimeException | Error e) {
            data.release();
            throw e;
        }
        buffer.upload(data);
        *///?}
    }
    //?}
}
