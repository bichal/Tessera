package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? <26.4 {
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.entity.QuadIndices;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Shadow;
//?}
//? >=1.21 && <26.4 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.spongepowered.asm.mixin.Final;
//?}
//? <1.21 {
/*import com.mojang.blaze3d.vertex.BufferBuilder;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;
*///?}

/** The translucent quads of a batch, sorted in one step ({@code QuadIndices}). */
//? <1.21 {
/*@Mixin(BufferBuilder.class)
public abstract class SortedBatchMixin {

    /^* Stands for the points of a batch, which are only made if somebody asks for them. ^/
    @Unique private static final Vector3f[] TESSERA$AT_ONCE = {};

    @Shadow private ByteBuffer buffer;
    @Shadow private VertexFormat format;
    @Shadow private VertexFormat.Mode mode;
    @Shadow private int vertices;
    @Shadow private boolean indexOnly;
    @Shadow private int renderedBufferPointer;
    @Shadow private int nextElementByte;
    @Shadow private Vector3f[] sortingPoints;
    @Shadow private VertexSorting sorting;

    @Shadow private Vector3f[] makeQuadSortingPoints() {
        throw new AssertionError();
    }

    @Inject(method = "setQuadSorting", at = @At("HEAD"), cancellable = true)
    private void tessera$sortAtOnce(VertexSorting sorting, CallbackInfo ci) {
        if (EntityDrawing.fast && mode == VertexFormat.Mode.QUADS && sortingPoints == null && !indexOnly
                && getClass() == (Class<?>) BufferBuilder.class && QuadIndices.knows(sorting)
                && QuadIndices.supported(0, format.getVertexSize(), vertices, buffer.remaining() - renderedBufferPointer)) {
            this.sorting = sorting;
            sortingPoints = tessera$inOrder() ? null : TESSERA$AT_ONCE;
            ci.cancel();
        }
    }

    @Unique
    private boolean tessera$inOrder() {
        return QuadIndices.inOrder(MemoryUtil.memAddress(buffer) + renderedBufferPointer, format.getVertexSize(), vertices / 4, sorting);
    }

    /^* The game sets both or none. ^/
    @Inject(method = "getSortState", at = @At("HEAD"))
    private void tessera$points(CallbackInfoReturnable<BufferBuilder.SortState> cir) {
        if (sorting != null && (sortingPoints == null || sortingPoints == TESSERA$AT_ONCE)) {
            sortingPoints = makeQuadSortingPoints();
        }
    }

    @Inject(method = "putSortedQuadIndices", at = @At("HEAD"), cancellable = true)
    private void tessera$writeAtOnce(VertexFormat.IndexType type, CallbackInfo ci) {
        if (sortingPoints == TESSERA$AT_ONCE) {
            tessera$inOrder(); // measures them
            QuadIndices.write(vertices / 4, MemoryUtil.memAddress(buffer, 0) + nextElementByte, type == VertexFormat.IndexType.INT);
            ci.cancel();
        }
    }
}
*///?} else if <26.4 {
@Mixin(MeshData.class)
public abstract class SortedBatchMixin implements QuadIndices.Batch {

    @Shadow @Final private ByteBufferBuilder.Result vertexBuffer;
    @Shadow private ByteBufferBuilder.Result indexBuffer;
    @Shadow @Final private MeshData.DrawState drawState;

    @Override
    public boolean tessera$sortAtOnce(ByteBufferBuilder target, VertexSorting sorting) {
        if (!EntityDrawing.fast || drawState.mode() != VertexFormat.Mode.QUADS || !QuadIndices.knows(sorting)
                || getClass() != (Class<?>) MeshData.class || target.getClass() != ByteBufferBuilder.class || indexBuffer != null) {
            return false;
        }
        int stride = drawState.format().getVertexSize();
        var bytes = vertexBuffer.byteBuffer();
        if (!QuadIndices.supported(drawState.format().getOffset(VertexFormatElement.POSITION), stride, drawState.vertexCount(), bytes.remaining())) {
            return false;
        }
        int quads = drawState.vertexCount() / 4;
        if (!QuadIndices.inOrder(MemoryUtil.memAddress(bytes), stride, quads, sorting)) {
            QuadIndices.write(quads, target.reserve(quads * 6 * drawState.indexType().bytes), drawState.indexType() == VertexFormat.IndexType.INT);
            indexBuffer = target.build();
        }
        return true;
    }
}
//?} else {
/*@Mixin(net.minecraft.client.Minecraft.class)
public abstract class SortedBatchMixin {
}
*///?}
