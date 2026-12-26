package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.gpu.GlState;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
//?}

/** The game's side of region drawing. One instance per view area, owned by the render thread. */
public final class TerrainRegions {

    //? <1.21.10 {
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/TerrainRegions");
    static final int LAYER_COUNT = 5;
    static final int TRANSLUCENT = 3;
    private static final List<RenderType> LAYERS = List.of(
            RenderType.solid(), RenderType.cutoutMipped(), RenderType.cutout(), RenderType.translucent(), RenderType.tripwire());
    private static volatile TerrainRegions current;
    /** Those that keep more than one world, or draw the sections of this one from elsewhere. */
    private static final List<String> OTHER_WORLDS = List.of("immersive_portals", "immersive_portals_core", "imm_ptl_core");
    /** How long a region has to stay as it is before it gives back what it does not use. */
    private static final long IDLE = 5_000_000_000L;
    private static Boolean possible, shaders;
    private static boolean wanted, tried;

    final Object[] sections;
    private final Long2ObjectOpenHashMap<VertexRegion> regions = new Long2ObjectOpenHashMap<>();
    private final IntArrayList freeRegionSlots = new IntArrayList();
    private int nextRegionSlot;
    private final IdentityHashMap<VertexBuffer, Slice> meshes = new IdentityHashMap<>();
    /** Flat lookup by {@code sectionIndex * LAYER_COUNT + layer}, avoiding HashMap/IdentityHashMap on frustum rebuilds. */
    private Slice[] bySection = new Slice[0];
    @SuppressWarnings("unchecked")
    private final RegionCommands<VertexRegion>[] commands = new RegionCommands[]{
            new RegionCommands<>(), new RegionCommands<>(), new RegionCommands<>(), null, new RegionCommands<>()
    };
    private final TranslucentCommands<VertexRegion, Object> translucent = new TranslucentCommands<>();
    private final BitSet visible = new BitSet();
    private final ConcurrentLinkedQueue<RegionSection> published = new ConcurrentLinkedQueue<>();
    private final RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
    private final VertexRegion.Quads quads = new VertexRegion.Quads() {
        @Override public int stride() { return DefaultVertexFormat.BLOCK.getVertexSize(); }
        @Override public void attributes() { DefaultVertexFormat.BLOCK.setupBufferState(); }
        @Override public boolean hasIndices(int count) { return indices.hasStorage(count); }
        @Override public void bindIndices(int count) { indices.bind(count); }
    };
    private final int staging;
    private int draws, frames;

    private record Slice(RegionUpload build, VertexRegion region, int layer, int first, int vertices,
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
        staging = GL15C.glGenBuffers();
        if (staging == 0) {
            throw new IllegalStateException("No terrain staging buffer available");
        }
    }

    static TerrainRegions current() {
        return current;
    }

    public static boolean active() {
        return current != null;
    }

    public static void reloaded() {
        shaders = null;
    }

    private static boolean allowed() {
        if (possible == null) {
            possible = OTHER_WORLDS.stream().noneMatch(ModCompat::isLoaded);
        }
        if (!possible || !WorldDrawing.wanted()) {
            return false;
        }
        if (shaders == null) {
            shaders = stockShaders();
        }
        return shaders;
    }

    /** A pack may depend on Position being relative to the section, even when it declares ChunkOffset. */
    private static boolean stockShaders() {
        var resources = Minecraft.getInstance().getResourceManager();
        for (String file : LayerShader.FILES) {
            String pack = resources.getResource(/*? if >=1.21 {*/ ResourceLocation.withDefaultNamespace /*?} else {*/ /*new ResourceLocation *//*?}*/ ("shaders/" + file))
                    .map(resource -> resource.sourcePackId()).orElse("");
            if (!pack.equals("vanilla") && !pack.equals("tessera")) {
                LOGGER.info("Keeping section positions for {} from {}", file, pack);
                return false;
            }
        }
        return true;
    }

    /** An explicit allChanged (including a change of distance) already takes care of the transition. */
    public static void beforeFrame(LevelRenderer renderer) {
        if (!main(renderer)) {
            return;
        }
        if (allowed() != wanted) {
            renderer.allChanged();
        } else if (current != null && ++current.frames % 32 == 0) {
            current.trim();
        }
    }

    /** Some mods make renderers of their own, whose sections are not those of the world around the player. */
    public static boolean main(LevelRenderer renderer) {
        return renderer == Minecraft.getInstance().levelRenderer;
    }

    /** One region at a time gives back what it grew too much. */
    private void trim() {
        long now = System.nanoTime();
        try {
            for (VertexRegion region : regions.values()) {
                if (region.trim(now, IDLE)) {
                    return;
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
        } finally {
            BufferUploader.invalidate();
        }
    }

    public static void newView(LevelRenderer renderer, ViewArea area) {
        if (!main(renderer)) {
            return;
        }
        // Without a shader to go back to after the test (its pack was just closed), the next frame asks for a new view.
        wanted = area != null && Minecraft.getInstance().level != null && allowed() && (tried || GlState.canDraw());
        if (wanted) {
            try {
                if (!tried) {
                    String wrong = !GL.getCapabilities().OpenGL32 ? "the graphics driver has no OpenGL 3.2" : Health.trusts(Module.WORLD) ? null : RegionCheck.run();
                    tried = true;
                    LOGGER.info(wrong == null ? "Drawing terrain in regions of 8x8x8 sections" : "Drawing terrain section by section: {}", wrong);
                    possible = wrong == null;
                }
                if (possible) {
                    current = new TerrainRegions(area);
                } else {
                    wanted = false;
                }
            } catch (RuntimeException | LinkageError failure) {
                failed(failure);
                wanted = false;
            }
        }
    }

    public static void close(LevelRenderer renderer) {
        if (!main(renderer)) {
            return;
        }
        TerrainRegions view = current;
        current = null;
        wanted = false;
        SectionLayers.clear();
        if (view != null) {
            view.regions.values().forEach(VertexRegion::close);
            view.regions.clear();
            for (VertexBuffer buffer : view.meshes.keySet()) {
                ((SectionBuffer) buffer).tessera$regional(false);
            }
            view.meshes.clear();
            view.bySection = new Slice[0];
            view.freeRegionSlots.clear();
            view.published.clear();
            view.clearCommands();
            GL15C.glDeleteBuffers(view.staging);
        }
    }

    private static void failed(Throwable cause) {
        Health.report(Module.WORLD, "Could not draw terrain in regions", cause);
    }

    private static long key(int x, int y, int z) {
        return BlockPos.asLong(x & ~VertexRegion.MASK, y & ~VertexRegion.MASK, z & ~VertexRegion.MASK);
    }

    private VertexRegion region(int x, int y, int z) {
        long key = key(x, y, z);
        VertexRegion region = regions.get(key);
        if (region == null) {
            int slot = freeRegionSlots.isEmpty() ? nextRegionSlot++ : freeRegionSlots.popInt();
            region = new VertexRegion(x, y, z, slot, quads);
            regions.put(key, region);
        }
        return region;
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

    boolean upload(RegionUpload build, VertexBuffer buffer, int layer, LayerMesh mesh) {
        if (Health.failed(Module.WORLD)) {
            return false;
        }
        try {
            VertexRegion region = region(build.x, build.y, build.z);
            BufferUploader.invalidate(); // resize can unbind even when it fails
            int first = region.upload(staging, mesh.bytes());
            if (first < 0) {
                return false;
            }
            Slice slice = new Slice(build, region, layer, first, mesh.vertices(), 0, 0, 0);
            Slice old = meshes.put(buffer, slice);
            putSlot(build.section.tessera$index(), layer, slice);
            ((SectionBuffer) buffer).tessera$regional(true);
            release(old);
            changed(build.section);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
            return false;
        }
    }

    boolean uploadTranslucent(RegionUpload build, VertexBuffer buffer, LayerMesh mesh) {
        if (Health.failed(Module.WORLD)) {
            return false;
        }
        try {
            VertexRegion region = region(build.x, build.y, build.z);
            BufferUploader.invalidate(); // resize can unbind even when it fails
            ByteBuffer sorted = mesh.indices();
            int indexBytes = sorted.remaining();
            long slot = region.uploadSorted(staging, mesh.bytes(), sorted);
            if (slot < 0) {
                return false;
            }
            if (!build.section.tessera$isEmpty(RenderType.translucent())) {
                build.replacing(build.section.tessera$compiledMesh());
            }
            Slice slice = new Slice(build, region, TRANSLUCENT, VertexRegion.vertexFirst(slot), mesh.vertices(),
                    VertexRegion.indexFirst(slot), indexBytes, mesh.indexType());
            Slice old = meshes.put(buffer, slice);
            putSlot(build.section.tessera$index(), TRANSLUCENT, slice);
            ((SectionBuffer) buffer).tessera$regional(true);
            release(old);
            changed(build.section);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
            return false;
        }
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
            slice.region.updateIndices(staging, slice.indexFirst, data);
            return 1;
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
            return 0;
        }
    }

    /** The old range can be reused immediately. The next write is an ordered GPU copy. */
    private void release(Slice slice) {
        if (slice != null) {
            clearSlot(slice);
            VertexRegion region = slice.region;
            if (region.release(slice.first, slice.vertices, slice.indexFirst, slice.indexWords())) {
                regions.remove(key(region.x, region.y, region.z));
                freeRegionSlots.push(region.slot);
                region.close();
            }
            changed(slice.build.section);
        }
    }

    private void changed(RegionSection section) {
        if (visible.get(section.tessera$index())) {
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
            if (slice.sorted()) {
                LayerMesh.upload(buffer, slice.vertices, data -> { // which also retires the slice
                    slice.region.read(slice.first, data);
                    slice.build.translate(data, -1);
                }, slice.indexBytes, sorted -> slice.region.readIndices(slice.indexFirst, sorted));
            } else {
                LayerMesh.upload(buffer, slice.vertices, data -> {
                    slice.region.read(slice.first, data);
                    slice.build.translate(data, -1);
                }, 0, null);
            }
        } finally {
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, previous);
        }
    }

    void clearCommands() {
        visible.clear();
        for (RegionCommands<VertexRegion> command : commands) {
            if (command != null) {
                command.clear();
            }
        }
        translucent.clear();
    }

    static int layerIndex(RenderType layer) {
        return LAYERS.indexOf(layer);
    }

    void include(int sectionIndex) {
        visible.set(sectionIndex);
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
        VertexRegion region = slice.region;
        commands[layer].add(region, region.slot, slice.first, slice.vertices / 4 * 6);
        return true;
    }

    /** Called in vanilla's reverse visible order (far to near) for each non-empty translucent section. */
    void addTranslucent(int sectionIndex, RegionSection place, Object section) {
        int at = sectionIndex * LAYER_COUNT + TRANSLUCENT;
        Slice slice = at >= 0 && at < bySection.length ? bySection[at] : null;
        if (slice != null && slice.sorted()) {
            VertexRegion region = slice.region;
            translucent.addRegional(region.x, region.y, region.z, region, region.slot, slice.first,
                    (long) slice.indexFirst * Integer.BYTES, slice.vertices / 4 * 6, slice.indexType);
        } else {
            BlockPos origin = place.tessera$origin();
            translucent.addFallback(origin.getX() & ~VertexRegion.MASK, origin.getY() & ~VertexRegion.MASK,
                    origin.getZ() & ~VertexRegion.MASK, section);
        }
    }

    boolean hasRegionalTranslucent() {
        return translucent.hasRegional();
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
            if (!view.translucent.hasRegional()) {
                return rest;
            }
            if (!view.translucent.hasFallbacks()) {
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
        if (view.commands[index].size() == 0) {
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
                        if (Health.breaks("WORLD") && draws == 20) {
                            throw new IllegalStateException("Told to break world drawing");
                        }
                        offset = LayerShader.offset(TRANSLUCENT);
                        if (offset == null) {
                            LOGGER.info("Another mod draws the terrain with a shader of its own: its sections are drawn one by one");
                            shaders = false;
                            fallbackAll = visible.listIterator(visible.size());
                            return fallbackAll.hasPrevious();
                        }
                        checked = draws < 64 || draws % 4096 == 0;
                        draws++;
                        if (checked) {
                            GlState.clearErrors();
                        }
                        translucent.order(x, y, z);
                        BufferUploader.invalidate();
                    } else if (afterFallback) {
                        SectionLayers.end();
                        BufferUploader.invalidate();
                        afterFallback = false;
                        offsetRegion = null;
                    }
                    while (bucketIdx < translucent.bucketCount()) {
                        TranslucentCommands.Bucket<VertexRegion, Object> bucket = translucent.bucket(bucketIdx);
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
                    if (checked) {
                        VertexRegion.check();
                    }
                    return false;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    VertexBuffer.unbind();
                    failed(failure);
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
            if (Health.breaks("WORLD") && draws == 20) {
                throw new IllegalStateException("Told to break world drawing");
            }
            Uniform offset = LayerShader.offset(index);
            if (offset == null) {
                LOGGER.info("Another mod draws the terrain with a shader of its own: its sections are drawn one by one");
                shaders = false;
                return false;
            }
            RegionCommands<VertexRegion> layer = commands[index];
            // Asking makes the driver wait for what it has been told, so not in every frame once it has worked.
            boolean checked = draws < 64 || draws % 4096 == 0;
            draws++;
            if (checked) {
                GlState.clearErrors();
            }
            // A larger mesh, even outside this view, can change the type of the shared quad indices.
            int type = indices.type().asGLType;
            BufferUploader.invalidate();
            for (int i = 0; i < layer.size(); i++) {
                RegionCommands.Group<VertexRegion> group = layer.get(i);
                VertexRegion region = group.region;
                offset.set((float) (region.x - x), (float) (region.y - y), (float) (region.z - z));
                offset.upload();
                region.draw(group, type);
            }
            if (checked) {
                VertexRegion.check();
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            failed(failure);
            return false;
        }
    }

    private boolean drawTranslucent(double x, double y, double z) {
        try {
            if (Health.breaks("WORLD") && draws == 20) {
                throw new IllegalStateException("Told to break world drawing");
            }
            Uniform offset = LayerShader.offset(TRANSLUCENT);
            if (offset == null) {
                LOGGER.info("Another mod draws the terrain with a shader of its own: its sections are drawn one by one");
                shaders = false;
                return false;
            }
            boolean checked = draws < 64 || draws % 4096 == 0;
            draws++;
            if (checked) {
                GlState.clearErrors();
            }
            translucent.order(x, y, z);
            BufferUploader.invalidate();
            for (int i = 0; i < translucent.bucketCount(); i++) {
                TranslucentCommands.Bucket<VertexRegion, Object> bucket = translucent.bucket(i);
                VertexRegion region = bucket.region;
                offset.set((float) (region.x - x), (float) (region.y - y), (float) (region.z - z));
                offset.upload();
                for (int j = 0; j < bucket.stepCount(); j++) {
                    TranslucentCommands.Step<Object> step = bucket.step(j);
                    region.drawSorted(step.counts, step.offsets, step.bases, step.indexType);
                }
            }
            if (checked) {
                VertexRegion.check();
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            failed(failure);
            return false;
        }
    }
    //?}
}
