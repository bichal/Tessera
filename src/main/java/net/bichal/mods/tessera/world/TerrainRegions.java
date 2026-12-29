package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.BlockPos;
import org.lwjgl.opengl.GL15C;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
//?}

/** Up to 1.21.4: the game's side of region drawing, backed by {@link RegionArena}. One instance per view area, render thread. */
public final class TerrainRegions {

    //? <1.21.10 {
    static final int LAYER_COUNT = 5;
    static final int TRANSLUCENT = 3;
    private static final List<RenderType> LAYERS = List.of(
            RenderType.solid(), RenderType.cutoutMipped(), RenderType.cutout(), RenderType.translucent(), RenderType.tripwire());
    private static volatile TerrainRegions current;

    final Object[] sections;
    private final RegionArena<Object> arena;
    private final IdentityHashMap<VertexBuffer, Slice> meshes = new IdentityHashMap<>();
    /** Flat lookup by {@code sectionIndex * LAYER_COUNT + layer}, avoiding IdentityHashMap on frustum rebuilds. */
    private Slice[] bySection = new Slice[0];
    private final ConcurrentLinkedQueue<RegionSection> published = new ConcurrentLinkedQueue<>();
    private final RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);

    private record Slice(RegionUpload build, VertexRegion region, int layer, int first, int vertices, QuadFaces faces,
                         int indexFirst, int indexBytes, int indexType) {
        boolean sorted() {
            return indexBytes > 0;
        }

        int indexWords() {
            return indexBytes / Integer.BYTES;
        }
    }

    private TerrainRegions(ViewArea area) {
        //? >=1.20.2 {
        sections = area.sections;
        //?} else
        /*sections = area.chunks;*/
        VertexRegion.Quads quads = new VertexRegion.Quads() {
            @Override public int stride() { return DefaultVertexFormat.BLOCK.getVertexSize(); }
            @Override public void attributes() { DefaultVertexFormat.BLOCK.setupBufferState(); }
            @Override public boolean hasIndices(int count) { return indices.hasStorage(count); }
            @Override public void bindIndices(int count) { indices.bind(count); }
        };
        arena = new RegionArena<>(sections, LAYER_COUNT, TRANSLUCENT, quads);
    }

    static TerrainRegions current() {
        return current;
    }

    public static boolean active() {
        return current != null;
    }

    public static void reloaded() {
        RegionArena.reloaded();
    }

    private static boolean allowed() {
        return RegionArena.allowed(() -> true, () -> LayerShader.stock(LayerShader.FILES));
    }

    /** An explicit allChanged (including a change of distance) already takes care of the transition. */
    public static void beforeFrame(LevelRenderer renderer) {
        if (!main(renderer)) {
            return;
        }
        if (allowed() != RegionArena.wanted()) {
            renderer.allChanged();
        } else if (current != null) {
            current.arena.tickTrim(BufferUploader::invalidate);
        }
    }

    /** Before each layer: what faces away from there is not drawn. */
    public static void eye(LevelRenderer renderer, double x, double y, double z) {
        if (current != null && main(renderer) && current.arena.eye(x, y, z)) {
            SectionLayers.changed();
        }
    }

    /** Some mods make renderers of their own, whose sections are not those of the world around the player. */
    public static boolean main(LevelRenderer renderer) {
        return renderer == Minecraft.getInstance().levelRenderer;
    }

    public static void newView(LevelRenderer renderer, ViewArea area) {
        if (!main(renderer)) {
            return;
        }
        if (RegionArena.checkAndWant(area != null && Minecraft.getInstance().level != null,
                () -> true, () -> LayerShader.stock(LayerShader.FILES))) {
            try {
                current = new TerrainRegions(area);
            } catch (RuntimeException | LinkageError failure) {
                RegionArena.failed(failure);
                RegionArena.clearWanted();
            }
        }
    }

    public static void close(LevelRenderer renderer) {
        if (!main(renderer)) {
            return;
        }
        TerrainRegions view = current;
        current = null;
        RegionArena.clearWanted();
        SectionLayers.clear();
        if (view != null) {
            for (VertexBuffer buffer : view.meshes.keySet()) {
                ((SectionBuffer) buffer).tessera$regional(false);
            }
            view.meshes.clear();
            view.bySection = new Slice[0];
            view.published.clear();
            view.arena.close();
        }
    }

    private void putSlot(int sectionIndex, int layer, Slice slice) {
        int at = sectionIndex * LAYER_COUNT + layer;
        if (at >= bySection.length) {
            int size = Math.max(at + LAYER_COUNT, bySection.length == 0 ? 4096 * LAYER_COUNT : bySection.length * 2);
            bySection = Arrays.copyOf(bySection, size);
        }
        bySection[at] = slice;
    }

    private void clearSlot(Slice slice) {
        int at = slice.build.section.tessera$index() * LAYER_COUNT + slice.layer;
        if (at < bySection.length && bySection[at] == slice) {
            bySection[at] = null;
        }
    }

    RegionUpload buildOf(VertexBuffer buffer) {
        Slice slice = meshes.get(buffer);
        return slice == null || !slice.sorted() ? null : slice.build;
    }

    /** @param faces the order its quads are in, or null */
    boolean upload(RegionUpload build, VertexBuffer buffer, int layer, LayerMesh mesh, QuadFaces faces) {
        if (Health.failed(Module.WORLD)) {
            return false;
        }
        try {
            VertexRegion region = arena.region(build.x, build.y, build.z);
            BufferUploader.invalidate(); // resize can unbind even when it fails
            int first = arena.upload(region, mesh.bytes());
            if (first < 0) {
                return false;
            }
            return install(build, buffer, new Slice(build, region, layer, first, mesh.vertices(), faces, 0, 0, 0));
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            return false;
        }
    }

    boolean uploadTranslucent(RegionUpload build, VertexBuffer buffer, LayerMesh mesh) {
        if (Health.failed(Module.WORLD)) {
            return false;
        }
        try {
            VertexRegion region = arena.region(build.x, build.y, build.z);
            BufferUploader.invalidate(); // resize can unbind even when it fails
            ByteBuffer sorted = mesh.indices();
            int indexBytes = sorted.remaining();
            long slot = arena.uploadSorted(region, mesh.bytes(), sorted);
            if (slot < 0) {
                return false;
            }
            if (!build.section.tessera$isEmpty(RenderType.translucent())) {
                build.replacing(build.section.tessera$compiledMesh());
            }
            return install(build, buffer, new Slice(build, region, TRANSLUCENT, VertexRegion.vertexFirst(slot), mesh.vertices(), null,
                    VertexRegion.indexFirst(slot), indexBytes, mesh.indexType()));
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            return false;
        }
    }

    private boolean install(RegionUpload build, VertexBuffer buffer, Slice slice) {
        Slice old = meshes.put(buffer, slice);
        putSlot(build.section.tessera$index(), slice.layer, slice);
        ((SectionBuffer) buffer).tessera$regional(true);
        release(old);
        changed(build.section);
        return true;
    }

    /**
     * Updates a regional translucent section's sorted indices in place, with no VAO bind and no driver wait.
     *
     * @return 1 if handled (or stale and discarded), 0 if the caller should fall back to vanilla's own upload
     */
    int uploadIndices(RegionUpload expected, VertexBuffer buffer, ByteBuffer data, int indexType) {
        Slice slice = meshes.get(buffer);
        if (slice == null) {
            // Reset or empty rebuild cancelled the build; otherwise bound() moved this section back to its own buffer.
            return expected.cancelled() ? 1 : 0;
        }
        if (slice.build != expected || !slice.sorted() || slice.indexBytes != data.remaining()
                || (indexType != 0 && slice.indexType != indexType)) {
            return 1;
        }
        if (Health.failed(Module.WORLD)) {
            return 0;
        }
        try {
            arena.updateIndices(slice.region, slice.indexFirst, data);
            return 1;
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            return 0;
        }
    }

    /** The old range can be reused immediately. The next write is an ordered GPU copy. */
    private void release(Slice slice) {
        if (slice != null) {
            clearSlot(slice);
            arena.release(slice.region, slice.first, slice.vertices, slice.indexFirst, slice.indexWords());
            changed(slice.build.section);
        }
    }

    private void changed(RegionSection section) {
        if (arena.visible.get(section.tessera$index())) {
            SectionLayers.changed();
        }
    }

    public static void discard(VertexBuffer buffer) {
        TerrainRegions view = current;
        if (view != null) {
            ((SectionBuffer) buffer).tessera$regional(false);
            view.release(view.meshes.remove(buffer));
        }
    }

    public static void reset(RegionSection section) {
        TerrainRegions view = current;
        if (view != null && section.tessera$indexIn(view.sections) >= 0) {
            view.changed(section);
            for (RenderType layer : LAYERS) {
                discard(section.tessera$buffer(layer));
            }
        }
    }

    /** Empty builds can publish on a worker. Only the render thread may release a range or change a draw list. */
    public static void published(RegionSection section) {
        TerrainRegions view = current;
        if (view != null && section.tessera$indexIn(view.sections) >= 0) {
            view.published.add(section);
        }
    }

    static void update() {
        TerrainRegions view = current;
        if (view != null) {
            RegionSection section;
            while ((section = view.published.poll()) != null) {
                view.changed(section);
                for (RenderType type : LAYERS) {
                    if (section.tessera$isEmpty(type)) {
                        VertexBuffer buffer = section.tessera$buffer(type);
                        Slice slice = view.meshes.get(buffer);
                        // A new upload may precede its own publication while an earlier one is in this queue.
                        if (slice != null && slice.build.cancelled()) {
                            discard(buffer);
                        }
                    }
                }
            }
        }
    }

    /** An outside caller has bound this section's own VAO. Hand it back the ordinary, section-local mesh. */
    public static void bound(VertexBuffer buffer) {
        TerrainRegions view = current;
        if (view == null) {
            return;
        }
        Slice slice = view.meshes.get(buffer);
        if (slice == null) {
            return;
        }
        int previous = GL15C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING);
        try {
            LayerMesh.upload(buffer, slice.vertices, data -> { // which also retires the slice
                slice.region.read(slice.first, data);
                slice.build.translate(data, -1);
            }, slice.sorted() ? slice.indexBytes : 0,
                    slice.sorted() ? sorted -> slice.region.readIndices(slice.indexFirst, sorted) : null);
        } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            RegionArena.failed(failure); // the game builds every section again before the next frame
        } finally {
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, previous);
        }
    }

    void clearCommands() {
        arena.clearCommands();
    }

    static int layerIndex(RenderType layer) {
        return LAYERS.indexOf(layer);
    }

    void include(int sectionIndex) {
        arena.visible.set(sectionIndex);
    }

    boolean add(int sectionIndex, int layer) {
        int at = sectionIndex * LAYER_COUNT + layer;
        if (at >= bySection.length) {
            return false;
        }
        Slice slice = bySection[at];
        if (slice == null) {
            return false;
        }
        arena.draw(layer, slice.region, slice.first, slice.vertices, slice.faces);
        return true;
    }

    /** Called in vanilla's reverse visible order (far to near) for each non-empty translucent section. */
    void addTranslucent(int sectionIndex, RegionSection place, Object section) {
        int at = sectionIndex * LAYER_COUNT + TRANSLUCENT;
        Slice slice = at >= 0 && at < bySection.length ? bySection[at] : null;
        if (slice != null && slice.sorted()) {
            VertexRegion region = slice.region;
            arena.translucent.addRegional(region.x, region.y, region.z, region, region.slot, slice.first,
                    (long) slice.indexFirst * Integer.BYTES, slice.vertices / 4 * 6, slice.indexType);
        } else {
            BlockPos origin = place.tessera$origin();
            arena.translucent.addFallback(origin.getX() & ~VertexRegion.MASK, origin.getY() & ~VertexRegion.MASK,
                    origin.getZ() & ~VertexRegion.MASK, section);
        }
    }

    boolean hasRegionalTranslucent() {
        return arena.translucent.hasRegional();
    }

    /** The game asks for the iterator before applying the shader. Draw on its first test, after apply.
     * Keeping both decisions here makes it impossible to filter out meshes without also drawing them. */
    public static <S> ObjectListIterator<S> iterator(ObjectArrayList<S> visible, ObjectListIterator<S> rest, RenderType type,
                                                      double x, double y, double z) {
        TerrainRegions view = current;
        int index = view == null || !WorldDrawing.on() ? -1 : LAYERS.indexOf(type);
        if (index < 0) {
            return rest;
        }
        if (index == TRANSLUCENT) {
            if (!view.arena.translucent.hasRegional()) {
                return rest;
            }
            if (!view.arena.translucent.hasFallbacks()) {
                return new ObjectListIterator<>() {
                    private ObjectListIterator<S> remaining = rest;
                    private boolean begun;

                    @Override
                    public boolean hasPrevious() {
                        if (!begun) {
                            begun = true;
                            if (!view.drawTranslucent(x, y, z)) {
                                remaining = visible.listIterator(visible.size());
                            }
                        }
                        return remaining.hasPrevious();
                    }

                    @Override public S previous() { return remaining.previous(); }
                    @Override public boolean hasNext() { return remaining.hasNext(); }
                    @Override public S next() { return remaining.next(); }
                    @Override public int nextIndex() { return remaining.nextIndex(); }
                    @Override public int previousIndex() { return remaining.previousIndex(); }
                };
            }
            return view.mixedTranslucent(visible, x, y, z);
        }
        if (view.arena.commands[index].size() == 0) {
            return rest;
        }
        return new ObjectListIterator<>() {
            private ObjectListIterator<S> remaining = rest;
            private boolean begun;

            @Override
            public boolean hasNext() {
                if (!begun) {
                    begun = true;
                    if (!view.draw(index, x, y, z)) {
                        remaining = visible.listIterator(0);
                    }
                }
                return remaining.hasNext();
            }

            @Override public S next() { return remaining.next(); }
            @Override public boolean hasPrevious() { return remaining.hasPrevious(); }
            @Override public S previous() { return remaining.previous(); }
            @Override public int nextIndex() { return remaining.nextIndex(); }
            @Override public int previousIndex() { return remaining.previousIndex(); }
        };
    }

    /** Interleaves regional multi-draws and vanilla fallback sections in back-to-front region order. */
    private <S> ObjectListIterator<S> mixedTranslucent(ObjectArrayList<S> visible, double x, double y, double z) {
        return new ObjectListIterator<>() {
            private ObjectListIterator<S> fallbackAll;
            private Uniform offset;
            private VertexRegion offsetRegion;
            private S nextSection;
            private int bucketIdx, stepIdx;
            private boolean begun, checked, afterFallback, drewAny;

            @Override
            @SuppressWarnings("unchecked")
            public boolean hasPrevious() {
                if (fallbackAll != null) {
                    return fallbackAll.hasPrevious();
                }
                if (nextSection != null) {
                    return true;
                }
                try {
                    if (!begun) {
                        begun = true;
                        offset = LayerShader.offset(TRANSLUCENT);
                        if (offset == null) {
                            RegionArena.disableShaders();
                            fallbackAll = visible.listIterator(visible.size());
                            return fallbackAll.hasPrevious();
                        }
                        checked = arena.beginDraw();
                        arena.translucent.order(x, y, z);
                        BufferUploader.invalidate();
                    } else if (afterFallback) {
                        SectionLayers.end();
                        BufferUploader.invalidate();
                        afterFallback = false;
                        offsetRegion = null;
                    }
                    while (bucketIdx < arena.translucent.bucketCount()) {
                        TranslucentCommands.Bucket<VertexRegion, Object> bucket = arena.translucent.bucket(bucketIdx);
                        while (stepIdx < bucket.stepCount()) {
                            TranslucentCommands.Step<Object> step = bucket.step(stepIdx++);
                            if (step.fallback != null) {
                                nextSection = (S) step.fallback;
                                afterFallback = true;
                                return true;
                            }
                            VertexRegion region = bucket.region;
                            if (region != offsetRegion) {
                                offset.set((float) (region.x - x), (float) (region.y - y), (float) (region.z - z));
                                offset.upload();
                                offsetRegion = region;
                            }
                            region.drawSorted(step.counts, step.offsets, step.bases, step.indexType);
                            drewAny = true;
                        }
                        bucketIdx++;
                        stepIdx = 0;
                    }
                    arena.endDraw(checked);
                    return false;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    VertexBuffer.unbind();
                    RegionArena.failed(failure);
                    if (!drewAny) {
                        fallbackAll = visible.listIterator(visible.size());
                        return fallbackAll.hasPrevious();
                    }
                    return false;
                }
            }

            @Override
            public S previous() {
                if (fallbackAll != null) {
                    return fallbackAll.previous();
                }
                S result = nextSection;
                nextSection = null;
                return result;
            }

            @Override public boolean hasNext() { return fallbackAll != null && fallbackAll.hasNext(); }
            @Override public S next() { return fallbackAll.next(); }
            @Override public int nextIndex() { return fallbackAll != null ? fallbackAll.nextIndex() : 0; }
            @Override public int previousIndex() { return fallbackAll != null ? fallbackAll.previousIndex() : -1; }
        };
    }

    private boolean draw(int index, double x, double y, double z) {
        try {
            Uniform offset = LayerShader.offset(index);
            if (offset == null) {
                RegionArena.disableShaders();
                return false;
            }
            boolean checked = arena.beginDraw();
            BufferUploader.invalidate();
            arena.drawOpaque(index, indices.type().asGLType, region -> uploadOffset(offset, region, x, y, z));
            arena.endDraw(checked);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            RegionArena.failed(failure);
            return false;
        }
    }

    private boolean drawTranslucent(double x, double y, double z) {
        try {
            Uniform offset = LayerShader.offset(TRANSLUCENT);
            if (offset == null) {
                RegionArena.disableShaders();
                return false;
            }
            boolean checked = arena.beginDraw();
            BufferUploader.invalidate();
            arena.drawTranslucent(x, y, z, (region, tag) -> uploadOffset(offset, region, x, y, z), () -> {}, unused -> {});
            arena.endDraw(checked);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            RegionArena.failed(failure);
            return false;
        }
    }

    private static void uploadOffset(Uniform offset, VertexRegion region, double x, double y, double z) {
        offset.set((float) (region.x - x), (float) (region.y - y), (float) (region.z - z));
        offset.upload();
    }
    //?}
}
