package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;

import java.nio.ByteBuffer;

/** One rebuild of one section. The view may have recycled the section by the time its uploads run. */
public final class RegionUpload {

    public interface Task {
        void tessera$build(RegionUpload build);
    }

    private static final ThreadLocal<RegionUpload> BUILDING = new ThreadLocal<>();

    private final TerrainRegions view;
    final RegionSection section;
    final int x, y, z;
    private volatile boolean cancelled;

    private RegionUpload(TerrainRegions view, RegionSection section) {
        this.view = view;
        this.section = section;
        BlockPos origin = section.tessera$origin();
        x = origin.getX();
        y = origin.getY();
        z = origin.getZ();
    }

    /** On the render thread, before the compile task can start. */
    public static void created(RegionSection section, Object task) {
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
    public static Runnable prepare(Runnable original, LayerMesh mesh, VertexBuffer buffer) {
        RegionUpload build = BUILDING.get();
        if (build == null || !build.opaque(buffer) || !mesh.plain()) {
            return original;
        }
        build.translate(mesh.bytes(), 1);
        return () -> build.upload(original, mesh, buffer);
    }

    private boolean opaque(VertexBuffer buffer) {
        return buffer == section.tessera$buffer(RenderType.solid()) || buffer == section.tessera$buffer(RenderType.cutoutMipped())
                || buffer == section.tessera$buffer(RenderType.cutout());
    }

    void translate(ByteBuffer data, int sign) {
        VertexRegion.translate(data, DefaultVertexFormat.BLOCK.getVertexSize(), sign * (x & VertexRegion.MASK),
                sign * (y & VertexRegion.MASK), sign * (z & VertexRegion.MASK));
    }

    /** The mutable origin is safe to inspect again only on the render thread. */
    private void upload(Runnable original, LayerMesh mesh, VertexBuffer buffer) {
        BlockPos origin = section.tessera$origin();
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
            translate(mesh.bytes(), -1);
            original.run();
        }
    }
}
//?}
