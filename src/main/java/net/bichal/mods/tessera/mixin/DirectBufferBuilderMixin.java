//? >=1.21 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
//? >=26.4
/*import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;*/
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(BufferBuilder.class)
public abstract class DirectBufferBuilderMixin implements DirectVertexWriter {

    @Shadow @Final private ByteBufferBuilder buffer;
    //? if >=26.4 {
    /*@Shadow @Final private PrimitiveTopology primitiveTopology;
    *///?} else {
    @Shadow @Final private VertexFormat.Mode mode;
    //?}
    @Shadow @Final private VertexFormat format;
    @Shadow @Final private int vertexSize;
    @Shadow private long vertexPointer;
    @Shadow private int vertices;

    @Shadow private void ensureBuilding() { throw new AssertionError(); }
    @Shadow private void endLastVertex() { throw new AssertionError(); }

    @Override
    public int tessera$stride() {
        return DirectVertexWriter.stride(buffer, /*? if >=26.4 {*//*primitiveTopology*//*?} else {*/ mode /*?}*/, format);
    }

    @Override
    public long tessera$reserveVertices(int count) {
        ensureBuilding();
        endLastVertex();
        //? if >=1.21.10 {
        /*if (vertices > 0xFFFFFF - count) {
            throw new IllegalStateException("Trying to write too many vertices (>16777215) into BufferBuilder");
        }
        *///?}
        long base = buffer.reserve(count * vertexSize);
        vertices += count;
        // As after addVertex with all attributes, the last vertex is current and elementsToFill is zero.
        vertexPointer = base + (long) (count - 1) * vertexSize;
        return base;
    }
}
//?}
