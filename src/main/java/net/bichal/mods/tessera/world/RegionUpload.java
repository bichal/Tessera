package net.bichal.mods.tessera.world;

//? <1.21.10 {
//? >=1.21
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;

import java.nio.ByteBuffer;
import java.util.function.Supplier;

/** One rebuild (or translucent resort) of one section. The view may have recycled the section by the time its uploads run. */
public final class RegionUpload {

    public interface Task {
        void tessera$build(RegionUpload build);
    }

    /** One ResortTransparencyTask, tied to the live build whose vertices it is resorting. */
    public static final class Resort {
        private final TerrainRegions view;
        private final RegionUpload expected;
        private volatile boolean cancelled;

        private Resort(TerrainRegions view, RegionUpload expected) {
            this.view = view;
            this.expected = expected;
        }

        public void cancel() {
            cancelled = true;
        }

        public <T> T submit(Supplier<T> submit) {
            Resort previous = RESORTING.get();
            RESORTING.set(this);
            try {
                return submit.get();
            } finally {
                RESORTING.set(previous);
            }
        }

        private void upload(Runnable original, ByteBuffer data, int indexType, Runnable close, VertexBuffer buffer) {
            if (buffer.isInvalid() || view != TerrainRegions.current()) {
                close.run();
                return;
            }
            BlockPos origin = expected.section.tessera$origin();
            if (expected.x != origin.getX() || expected.y != origin.getY() || expected.z != origin.getZ()) {
                close.run();
                return;
            }
            int status = view.uploadIndices(expected, buffer, data, indexType);
            if (status > 0) {
                close.run();
            } else if (cancelled) {
                close.run();
            } else {
                original.run();
            }
        }
    }

    private static final ThreadLocal<RegionUpload> BUILDING = new ThreadLocal<>();
    private static final ThreadLocal<Resort> RESORTING = new ThreadLocal<>();
    /** Set on the render thread only while RenderSection.resortTransparency constructs its task. */
    private static Resort pendingResort;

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

    /** On the render thread, before ResortTransparencyTask is constructed. */
    public static void beginResort(RegionSection section) {
        TerrainRegions view = TerrainRegions.current();
        if (view == null) {
            pendingResort = null;
            return;
        }
        RegionUpload expected = view.buildOf(section.tessera$buffer(RenderType.translucent()));
        pendingResort = expected == null ? null : new Resort(view, expected);
    }

    public static Resort currentResort() {
        return pendingResort;
    }

    public static void endResort() {
        pendingResort = null;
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
        if (mesh.indexOnly()) {
            Resort resort = RESORTING.get();
            if (resort == null || !mesh.plainIndices()) {
                return original;
            }
            return () -> resort.upload(original, mesh.indices(), mesh.indexType(), mesh::close, buffer);
        }
        RegionUpload build = BUILDING.get();
        if (build == null) {
            return original;
        }
        int layer = build.layer(buffer);
        boolean translucent = layer == TerrainRegions.TRANSLUCENT;
        if (layer < 0 || !mesh.plain(translucent)) {
            return original;
        }
        build.translate(mesh.bytes(), 1);
        return () -> build.upload(original, mesh, buffer, layer);
    }

    //? >=1.21 {
    /** On the sorting thread (1.21+): replaces only the sorted indices of a regional translucent section. */
    public static Runnable prepareIndices(Runnable original, ByteBufferBuilder.Result indices, VertexBuffer buffer) {
        Resort resort = RESORTING.get();
        if (resort == null) {
            return original;
        }
        return () -> resort.upload(original, indices.byteBuffer(), 0, indices::close, buffer);
    }
    //?}

    private int layer(VertexBuffer buffer) {
        if (buffer == section.tessera$buffer(RenderType.solid())) {
            return 0;
        }
        if (buffer == section.tessera$buffer(RenderType.cutoutMipped())) {
            return 1;
        }
        if (buffer == section.tessera$buffer(RenderType.cutout())) {
            return 2;
        }
        if (buffer == section.tessera$buffer(RenderType.translucent())) {
            return 3;
        }
        if (buffer == section.tessera$buffer(RenderType.tripwire())) {
            return 4;
        }
        return -1;
    }

    void translate(ByteBuffer data, int sign) {
        VertexRegion.translate(data, DefaultVertexFormat.BLOCK.getVertexSize(), sign * (x & VertexRegion.MASK),
                sign * (y & VertexRegion.MASK), sign * (z & VertexRegion.MASK));
    }

    /** The mutable origin is safe to inspect again only on the render thread. */
    private void upload(Runnable original, LayerMesh mesh, VertexBuffer buffer, int layer) {
        BlockPos origin = section.tessera$origin();
        if (cancelled || buffer.isInvalid() || view != TerrainRegions.current()
                || x != origin.getX() || y != origin.getY() || z != origin.getZ()) {
            mesh.close();
            return;
        }
        // Once another renderer has used this particular buffer, keep it up to date in the ordinary way.
        boolean regional = ((SectionBuffer) buffer).tessera$regional() || buffer.getFormat() == null;
        if (regional && (layer == TerrainRegions.TRANSLUCENT ? view.uploadTranslucent(this, buffer, mesh) : view.upload(this, buffer, layer, mesh))) {
            mesh.close();
        } else {
            translate(mesh.bytes(), -1);
            original.run();
        }
    }
}
//?}
