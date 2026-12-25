package net.bichal.mods.tessera.world;

//? >=1.21 && <1.21.10 {
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;

import java.nio.ByteBuffer;

/** One rebuild of one section. The view may have recycled the section by the time its uploads run. */
public final class RegionUpload {

    public interface Task {
        void tessera$build(RegionUpload build);
    }

    private static final ThreadLocal<RegionUpload> BUILDING = new ThreadLocal<>();

    private final TerrainRegions view;
    final RenderSection section;
    final int x, y, z;
    private volatile boolean cancelled;

    private RegionUpload(TerrainRegions view, RenderSection section) {
        this.view = view;
        this.section = section;
        BlockPos origin = section.getOrigin();
        x = origin.getX();
        y = origin.getY();
        z = origin.getZ();
    }

    /** On the render thread, before the compile task can start. */
    public static void created(RenderSection section, Object task) {
        TerrainRegions view = TerrainRegions.current();
        if (view != null && task instanceof Task rebuild) {
            rebuild.tessera$build(new RegionUpload(view, section));
        }
    }

    boolean cancelled() {
        return cancelled;
    }

    public void cancel() {
        cancelled = true;
    }

    /** Only the compile task's forEach that hands its final meshes to the dispatcher. */
    public void submit(Runnable submit) {
        RegionUpload previous = BUILDING.get();
        BUILDING.set(this);
        try {
            submit.run();
        } finally {
            BUILDING.set(previous);
        }
    }

    /** On the compiling thread, including synchronous builds. Keep the game's queue, future and completion order. */
    public static Runnable prepare(Runnable original, MeshData mesh, VertexBuffer buffer) {
        RegionUpload build = BUILDING.get();
        if (build == null || !build.opaque(buffer)) {
            return original;
        }
        MeshData.DrawState state = mesh.drawState();
        if (state.format() != DefaultVertexFormat.BLOCK || state.mode() != VertexFormat.Mode.QUADS
                || state.format().getVertexSize() != 32 || state.format().getOffset(VertexFormatElement.POSITION) != 0
                || state.vertexCount() <= 0 || state.vertexCount() % 4 != 0 || state.indexCount() != state.vertexCount() / 4 * 6
                || mesh.indexBuffer() != null || mesh.vertexBuffer().remaining() != (long) state.vertexCount() * state.format().getVertexSize()) {
            return original;
        }
        build.translate(mesh.vertexBuffer(), 1);
        return () -> build.upload(original, mesh, buffer);
    }

    private boolean opaque(VertexBuffer buffer) {
        return buffer == section.getBuffer(RenderType.solid()) || buffer == section.getBuffer(RenderType.cutoutMipped())
                || buffer == section.getBuffer(RenderType.cutout());
    }

    void translate(ByteBuffer data, int sign) {
        VertexRegion.translate(data, DefaultVertexFormat.BLOCK.getVertexSize(), sign * (x & VertexRegion.MASK),
                sign * (y & VertexRegion.MASK), sign * (z & VertexRegion.MASK));
    }

    /** The mutable origin is safe to inspect again only on the render thread. */
    private void upload(Runnable original, MeshData mesh, VertexBuffer buffer) {
        BlockPos origin = section.getOrigin();
        if (cancelled || buffer.isInvalid() || view != TerrainRegions.current()
                || x != origin.getX() || y != origin.getY() || z != origin.getZ()) {
            mesh.close();
            return;
        }
        // Once another renderer has used this particular buffer, keep it up to date in the ordinary way.
        boolean regional = ((SectionBuffer) buffer).tessera$regional() || buffer.getFormat() == null;
        if (regional && view.upload(this, buffer, mesh)) {
            mesh.close();
        } else {
            translate(mesh.vertexBuffer(), -1);
            original.run();
        }
    }
}
//?}
