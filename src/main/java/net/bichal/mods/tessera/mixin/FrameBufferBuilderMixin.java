package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21 && <1.21.10 {
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.bichal.mods.tessera.frame.FrameBufferWriter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
//?}

/** {@code fasterFrames}: bulk vertex reservations on vanilla {@code BufferBuilder} for cached F3/GUI geometry. */
//? >=1.21 && <1.21.10 {
@Mixin(BufferBuilder.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.vertex.BufferBuilder")
*///?}
public abstract class FrameBufferBuilderMixin /*? if >=1.21 && <1.21.10 {*/ implements FrameBufferWriter /*?}*/ {

    //? >=1.21 && <1.21.10 {
    @Shadow @Final private ByteBufferBuilder buffer;
    @Shadow @Final private VertexFormat.Mode mode;
    @Shadow @Final private VertexFormat format;
    @Shadow @Final private int vertexSize;
    @Shadow private long vertexPointer;
    @Shadow private int vertices;

    @Shadow private void ensureBuilding() { throw new AssertionError(); }
    @Shadow private void endLastVertex() { throw new AssertionError(); }

    @Override
    public boolean tessera$matchesFrameFormat(VertexFormat expectedFormat) {
        return format == expectedFormat && FrameBufferWriter.isSupported(buffer, mode, format);
    }

    @Override
    public int tessera$frameVertexSize() {
        return vertexSize;
    }

    @Override
    public long tessera$frameReserve(int vertexCount) {
        ensureBuilding();
        endLastVertex();
        long base = buffer.reserve(vertexCount * vertexSize);
        vertices += vertexCount;
        vertexPointer = base + (long) (vertexCount - 1) * vertexSize;
        return base;
    }
    //?}
}
