package net.bichal.mods.tessera.world;

//? >=1.21.10 && <26.4 {
/*import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.opengl.GlBuffer;
import com.mojang.blaze3d.opengl.GlRenderPipeline;
import com.mojang.blaze3d.opengl.Uniform;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.bichal.mods.tessera.compat.OptionalMixins;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.mixin.GlBufferAccessor;
import net.bichal.mods.tessera.mixin.GlRenderPassAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

//? <26.1 {
import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlRenderPass;
import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.Zone;
import java.util.Map;
//?} else {
/^import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.world.phys.Vec3;^/
//?}

//? >=1.21.11 {
/^import com.mojang.blaze3d.textures.GpuTextureView;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.util.Util;^/
//?} else {
import org.joml.Vector3f;
import org.joml.Vector4f;
//?}

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
*///?}

/**
 * From 1.21.6 to 26.1: draws terrain in 8x8x8 regions through {@code GlRenderPass} / {@code GlCommandEncoder},
 * backed by {@link RegionArena}. One instance per view area, render thread.
 */
public final class SectionRegions {

    //? >=1.21.10 && <26.4 {
    /*private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
    public static final int LAYER_COUNT = LAYERS.length;
    private static final int TRANSLUCENT = ChunkSectionLayer.TRANSLUCENT.ordinal();
    private static final int STRIDE = DefaultVertexFormat.BLOCK.getVertexSize();
    //? >=1.21.11 {
    /^private static final String UBO_NAME = "ChunkSection";^/
    //?} else {
    private static final String UBO_NAME = "DynamicTransforms";
    private static final Vector4f WHITE = new Vector4f(1.0f, 1.0f, 1.0f, 1.0f);
    private static final Matrix4f IDENTITY = new Matrix4f();
    //?}
    private static final GpuBufferSlice[] EMPTY_SLICES = new GpuBufferSlice[0];

    private static volatile SectionRegions current;
    private static Boolean hooksOk;
    private static Plan activePlan;
    private static ChunkSectionLayer activeLayer;
    //? >=26.1
    /^private static final ThreadLocal<Boolean> BYPASS_UPLOAD = ThreadLocal.withInitial(() -> Boolean.FALSE);^/

    private final RegionArena<FallbackDraw> arena;
    private final RegionArena.QuadIndices quadIndices;
    private final ConcurrentLinkedQueue<RenderSection> published = new ConcurrentLinkedQueue<>();
    //? >=26.1 {
    /^private final ArrayList<PendingUpload> pendingUploads = new ArrayList<>();^/
    //?}
    private final ConcurrentLinkedQueue<Slice> toRelease = new ConcurrentLinkedQueue<>();
    private final ObjectArrayList<RenderSection> snapshot = new ObjectArrayList<>();
    private final ObjectArrayList<Slice> translucentScratch = new ObjectArrayList<>();
    private final ArrayList<VertexRegion> visibleRegions = new ArrayList<>();
    //? >=1.21.11 {
    /^private final ArrayList<FadingKey> fadingKeys = new ArrayList<>();
    private final Long2ObjectOpenHashMap<FadingKey> fadingByKey = new Long2ObjectOpenHashMap<>();
    private RegionCommands<FadingKey>[] fadingCommands;
    private boolean hasFading;^/
    //?}
    private final ArrayList<RenderSection> fallbackSections = new ArrayList<>();
    private final ArrayList<FallbackDraw>[] fallbackDraws;
    private ObjectArrayList<RenderSection> source;
    private int[] regionSeen = new int[32], regionUbo = new int[32];
    private int regionSeenEpoch = 1, sourceSize, maxFallbackIndices;
    private boolean dirty = true;
    private int revision;

    public static final class Slice {
        final SectionRegions view;
        final VertexRegion region;
        final int sectionIndex, layer, first, vertices, indexFirst, indexBytes, indexType, ox, oy, oz;
        /^* The order its quads are in, or null. ^/
        final QuadFaces faces;
        volatile boolean released;

        Slice(SectionRegions view, VertexRegion region, int sectionIndex, int layer, int first, int vertices, QuadFaces faces,
              int indexFirst, int indexBytes, int indexType, int ox, int oy, int oz) {
            this.view = view; this.region = region; this.sectionIndex = sectionIndex; this.layer = layer;
            this.first = first; this.vertices = vertices; this.faces = faces; this.indexFirst = indexFirst; this.indexBytes = indexBytes;
            this.indexType = indexType; this.ox = ox; this.oy = oy; this.oz = oz;
        }
        boolean sorted() { return indexBytes > 0; }
        int indexWords() { return indexBytes / Integer.BYTES; }
    }

    //? >=1.21.11
    /^private record FadingKey(VertexRegion region, RenderSection sample, long uploadedTime, long fadeDuration, int index) {}^/

    //? <26.1 {
    private record FallbackDraw(int sectionIdx, SectionBuffers buffers) {}

    @FunctionalInterface
    public interface FallbackDrawer {
        void draw(SectionBuffers buffers);
    }
    //?} else {
    /^public record FallbackDraw(int sectionIdx, GpuBuffer vertexBuffer, GpuBuffer indexBuffer,
                               VertexFormat.IndexType indexType, int firstIndex, int indexCount, int baseVertex) {}

    @FunctionalInterface
    public interface FallbackDrawer {
        void draw(FallbackDraw draw);
    }

    private record PendingUpload(RenderSection section, CompiledSectionMesh mesh, ChunkSectionLayer layer,
                                 long expectedNode, int ox, int oy, int oz, int vertices, QuadFaces faces,
                                 ByteBuffer vbuf, ByteBuffer ibuf, int glIndexType) implements AutoCloseable {
        @Override
        public void close() {
            if (vbuf != null) MemoryUtil.memFree(vbuf);
            if (ibuf != null) MemoryUtil.memFree(ibuf);
        }
    }^/
    //?}

    // Per-frame draw plan attached to ChunkSectionsToRender.
    public static final class Plan {
        final SectionRegions view;
        final GpuBufferSlice[] slices;
        final int fadingUboBase, fallbackUboBase, regionalLayerMask;
        private final int revision;
        final Matrix4f frustumMatrix;
        final double x, y, z;
        private ChunkSectionsToRender vanilla;
        //? >=26.1
        /^final SectionRenderDispatcher dispatcher;^/
        private boolean fallbackAll;
        private int pendingFallbackMask;

        Plan(SectionRegions view, GpuBufferSlice[] slices, int fadingUboBase, int fallbackUboBase, Matrix4f frustumMatrix,
             double x, double y, double z,
             //? >=26.1
             /^SectionRenderDispatcher dispatcher,^/
             int regionalLayerMask) {
            this.view = view; this.slices = slices; this.fadingUboBase = fadingUboBase; this.fallbackUboBase = fallbackUboBase;
            this.frustumMatrix = frustumMatrix; this.x = x; this.y = y; this.z = z;
            //? >=26.1
            /^this.dispatcher = dispatcher;^/
            this.regionalLayerMask = regionalLayerMask;
            this.revision = view.revision;
        }

        // Record readers need the complete draws, matching uniforms and sequential index limit together.
        public ChunkSectionsToRender vanilla() {
            if (vanilla == null) {
                fallbackAll = true;
                //? >=26.1
                /^view.restoreVisible(dispatcher, view.snapshot);^/
                RegionalPass.Renderer renderer = (RegionalPass.Renderer) Minecraft.getInstance().levelRenderer;
                vanilla = renderer.tessera$vanilla(frustumMatrix, x, y, z);
            }
            return vanilla;
        }

        public boolean hasRegional(ChunkSectionLayer layer) { return (regionalLayerMask & (1 << layer.ordinal())) != 0; }
        public boolean expired() { return view.arena.closed || view != current; }
        public boolean needsFullFallback() {
            return fallbackAll || revision != view.revision || view.dirty || Health.failed(Module.WORLD) || RegionArena.shadersDisabled();
        }

        // A group may be drawn repeatedly. If a draw hook is missing, only replay the layers it missed.
        public void beginGroup(ChunkSectionLayerGroup group) {
            pendingFallbackMask = regionalLayerMask & groupMask(group);
        }

        public void scheduleFallback(ChunkSectionLayer layer) { fallbackAll = true; pendingFallbackMask |= (1 << layer.ordinal()); }
        public void addPendingFallback(ChunkSectionLayer layer) { pendingFallbackMask |= (1 << layer.ordinal()); }
        public boolean hasPendingFallback() { return pendingFallbackMask != 0; }
        public int consumePendingFallback() { int m = pendingFallbackMask; pendingFallbackMask = 0; return m; }
    }

    @SuppressWarnings("unchecked")
    private SectionRegions(ViewArea area) {
        quadIndices = new RegionArena.QuadIndices();
        try {
            VertexRegion.Quads quads = new VertexRegion.Quads() {
                @Override public int stride() { return STRIDE; }
                @Override public void attributes() { setupBlockAttributes(); }
                @Override public boolean hasIndices(int count) { return quadIndices.hasStorage(count); }
                @Override public void bindIndices(int count) { quadIndices.bind(count); }
            };
            arena = new RegionArena<>(area.sections, LAYER_COUNT, TRANSLUCENT, quads);
        } catch (RuntimeException | Error e) {
            quadIndices.close();
            throw e;
        }
        fallbackDraws = new ArrayList[LAYER_COUNT];
        for (int i = 0; i < LAYER_COUNT; i++) {
            fallbackDraws[i] = new ArrayList<>();
        }
    }

    public static boolean active() { return current != null; }
    public static boolean drawing() {
        if (activePlan == null) return false;
        activePlan.pendingFallbackMask &= ~(1 << activeLayer.ordinal());
        return true;
    }
    public static void reloaded() { RegionArena.reloaded(); }

    // Turns regions off cleanly if any target class/mixin was absent (e.g. 1.21.5 or Vulkan 26.2+).
    private static boolean hooksReady() {
        if (hooksOk == null) {
            if (OptionalMixins.regionUnavailable()) {
                hooksOk = false;
            } else {
                try {
                    //? <26.1 {
                    Class<?> encoderClass = GlCommandEncoder.class;
                    Class<?> passClass = GlRenderPass.class;
                    //?} else {
                    /^Class<?> encoderClass = Class.forName("com.mojang.blaze3d.opengl.GlCommandEncoder");
                    Class<?> passClass = Class.forName("com.mojang.blaze3d.opengl.GlRenderPass");^/
                    //?}
                    hooksOk = RegionalMesh.class.isAssignableFrom(CompiledSectionMesh.class)
                            && RegionSection.class.isAssignableFrom(RenderSection.class)
                            && RegionalPass.class.isAssignableFrom(ChunkSectionsToRender.class)
                            && RegionalPass.Encoder.class.isAssignableFrom(encoderClass)
                            && GlBufferAccessor.class.isAssignableFrom(GlBuffer.class)
                            && GlRenderPassAccessor.class.isAssignableFrom(passClass);
                } catch (Throwable failure) {
                    hooksOk = false;
                }
            }
        }
        return hooksOk;
    }

    private static boolean isGlDevice() {
        if (!hooksReady()) return false;
        try {
            GpuDevice device = RenderSystem.getDevice();
            // The backend itself is package private behind GpuDevice from 26.1.
            //? >=26.1 {
            /^return "OpenGL".equals(device.getBackendName());^/
            //?} else {
            return device instanceof com.mojang.blaze3d.opengl.GlDevice;
            //?}
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static boolean main(LevelRenderer renderer) {
        return renderer == Minecraft.getInstance().levelRenderer;
    }

    public static void beforeFrame(LevelRenderer renderer) {
        if (!main(renderer)) {
            return;
        }
        if (RegionArena.allowed(SectionRegions::isGlDevice, () -> LayerShader.stock(LayerShader.FILES)) != RegionArena.wanted()) {
            renderer.allChanged();
        } else if (current != null) {
            current.arena.tickTrim(RepeatedBinds::invalidate);
        }
    }

    public static void newView(LevelRenderer renderer, ViewArea area) {
        if (!main(renderer)) {
            return;
        }
        if (RegionArena.checkAndWant(area != null && Minecraft.getInstance().level != null,
                SectionRegions::isGlDevice, () -> LayerShader.stock(LayerShader.FILES))) {
            try {
                current = new SectionRegions(area);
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
        SectionRegions view = current;
        current = null;
        RegionArena.clearWanted();
        if (view != null) {
            view.published.clear();
            //? >=26.1 {
            /^synchronized (view.pendingUploads) {
                view.arena.closed = true;
                view.pendingUploads.forEach(PendingUpload::close);
                view.pendingUploads.clear();
            }^/
            //?}
            view.toRelease.clear();
            view.clearLists();
            view.arena.close();
            view.quadIndices.close();
        }
    }

    public static void frustum() {
        SectionRegions view = current;
        if (view != null && !view.dirty && view.source != null && !view.snapshot.equals(view.source)) {
            view.dirty = true;
        }
    }

    public static void published(RenderSection section) {
        SectionRegions view = current;
        if (view != null && ((RegionSection) section).tessera$indexIn(view.arena.sections) >= 0) {
            view.published.add(section);
        }
    }

    public static void reset(RegionSection section) {
        SectionRegions view = current;
        if (view != null) {
            int idx = section.tessera$indexIn(view.arena.sections);
            if (idx >= 0 && view.arena.visible.get(idx)) {
                view.dirty = true;
            }
        }
    }

    private static void setupBlockAttributes() {
        VertexFormat format = DefaultVertexFormat.BLOCK;
        int stride = format.getVertexSize();
        List<VertexFormatElement> elements = format.getElements();
        for (int i = 0; i < elements.size(); i++) {
            VertexFormatElement e = elements.get(i);
            GL32C.glEnableVertexAttribArray(i);
            int glType = switch (e.type()) {
                case FLOAT -> GL32C.GL_FLOAT;
                case UBYTE -> GL32C.GL_UNSIGNED_BYTE;
                case BYTE -> GL32C.GL_BYTE;
                case USHORT -> GL32C.GL_UNSIGNED_SHORT;
                case SHORT -> GL32C.GL_SHORT;
                case UINT -> GL32C.GL_UNSIGNED_INT;
                case INT -> GL32C.GL_INT;
            };
            long offset = format.getOffset(e);
            //? <26.1 {
            boolean normalized = e.usage() == VertexFormatElement.Usage.NORMAL || e.usage() == VertexFormatElement.Usage.COLOR;
            //?} else {
            /^boolean normalized = e.normalized();^/
            //?}
            if (!normalized && e.type() != VertexFormatElement.Type.FLOAT) {
                GL32C.glVertexAttribIPointer(i, e.count(), glType, stride, offset);
            } else {
                GL32C.glVertexAttribPointer(i, e.count(), glType, normalized, stride, offset);
            }
        }
    }

    //? <26.1 {
    // Worker thread (or render thread if sync): shifts vertices into region coordinates before queueing upload.
    public static Runnable prepareUpload(Runnable original, RenderSection section,
                                         Map<ChunkSectionLayer, MeshData> renderedLayers, CompiledSectionMesh mesh) {
        SectionRegions view = current;
        RegionSection place = (RegionSection) section;
        if (view == null || renderedLayers.isEmpty() || place.tessera$indexIn(view.arena.sections) < 0) {
            return original;
        }
        long expectedNode = place.tessera$node();
        int ox = SectionPos.sectionToBlockCoord(SectionPos.x(expectedNode)) & VertexRegion.MASK;
        int oy = SectionPos.sectionToBlockCoord(SectionPos.y(expectedNode)) & VertexRegion.MASK;
        int oz = SectionPos.sectionToBlockCoord(SectionPos.z(expectedNode)) & VertexRegion.MASK;
        int translated = 0;
        QuadFaces[] faces = new QuadFaces[LAYER_COUNT];
        for (Map.Entry<ChunkSectionLayer, MeshData> entry : renderedLayers.entrySet()) {
            // Tripwire blends in forward section order, including across region and fade boundaries.
            if (entry.getKey() != ChunkSectionLayer.TRIPWIRE
                    && LayerMesh.plain(entry.getValue(), entry.getKey() == ChunkSectionLayer.TRANSLUCENT)) {
                VertexRegion.translate(entry.getValue().vertexBuffer(), STRIDE, ox, oy, oz);
                translated |= (1 << entry.getKey().ordinal());
                if (entry.getKey() != ChunkSectionLayer.TRANSLUCENT) { // which is sorted by distance
                    faces[entry.getKey().ordinal()] = QuadFaces.split(entry.getValue().vertexBuffer(), STRIDE);
                }
            }
        }
        if (translated == 0) {
            return original;
        }
        final int mask = translated;
        return () -> {
            if (place.tessera$node() != expectedNode || view != current || view.arena.closed || Health.failed(Module.WORLD)) {
                renderedLayers.forEach((layer, data) -> {
                    if ((mask & (1 << layer.ordinal())) != 0) VertexRegion.translate(data.vertexBuffer(), STRIDE, -ox, -oy, -oz);
                });
                original.run();
                return;
            }
            int closedMask = 0;
            try {
                for (Map.Entry<ChunkSectionLayer, MeshData> entry : renderedLayers.entrySet()) {
                    ChunkSectionLayer layer = entry.getKey();
                    MeshData data = entry.getValue();
                    int bit = 1 << layer.ordinal();
                    try (Zone zone = Profiler.get().zone("Upload Section Layer")) {
                        int glType = data.drawState().indexType() == VertexFormat.IndexType.SHORT ? GL32C.GL_UNSIGNED_SHORT : GL32C.GL_UNSIGNED_INT;
                        if ((mask & bit) == 0 || !view.upload(place.tessera$index(), (RegionalMesh) mesh, layer,
                                data.vertexBuffer(), data.indexBuffer(), data.drawState().vertexCount(), faces[layer.ordinal()], glType, expectedNode, ox, oy, oz)) {
                            if ((mask & bit) != 0) VertexRegion.translate(data.vertexBuffer(), STRIDE, -ox, -oy, -oz);
                            mesh.uploadMeshLayer(layer, data, place.tessera$node());
                        }
                    } finally {
                        closedMask |= bit;
                        data.close();
                    }
                    //? =1.21.11
                    /^place.tessera$markUploaded();^/
                }
            } finally {
                for (Map.Entry<ChunkSectionLayer, MeshData> entry : renderedLayers.entrySet()) {
                    if ((closedMask & (1 << entry.getKey().ordinal())) == 0) entry.getValue().close();
                }
            }
        };
    }
    //?} else {
    /^// Worker thread (or render thread if sync): copies and translates mesh bytes into pendingUploads without touching GL.
    public static boolean stageUpload(RenderSection section, ChunkSectionLayer layer, CompiledSectionMesh mesh,
                                      ByteBuffer vertexBuffer, ByteBuffer indexBuffer) {
        if (BYPASS_UPLOAD.get()) return false;
        SectionRegions view = current;
        if (view == null || view.arena.closed || Health.failed(Module.WORLD)) return false;
        RegionSection place = (RegionSection) section;
        if (place.tessera$indexIn(view.arena.sections) < 0) return false;
        long node = place.tessera$node();
        if (vertexBuffer == null) {
            return indexBuffer != null && layer == ChunkSectionLayer.TRANSLUCENT
                    && (((RegionalMesh) mesh).tessera$sliceMask() & (1 << TRANSLUCENT)) != 0
                    && view.enqueue(section, mesh, layer, node, null, indexBuffer, 0, 0);
        }
        SectionMesh.SectionDraw draw = mesh.getSectionDraw(layer);
        if (draw == null) return false;
        int idxCount = draw.indexCount();
        if (idxCount <= 0 || idxCount % 6 != 0) return false;
        int vertices = idxCount / 6 * 4;
        if (STRIDE < 12 || (STRIDE & 3) != 0 || DefaultVertexFormat.BLOCK.getOffset(VertexFormatElement.POSITION) != 0
                || vertexBuffer.remaining() != (long) vertices * STRIDE) {
            return false;
        }
        boolean sorted = layer == ChunkSectionLayer.TRANSLUCENT;
        if (!sorted) {
            if (draw.hasCustomIndexBuffer() || indexBuffer != null) return false;
        } else {
            if (!draw.hasCustomIndexBuffer() || indexBuffer == null
                    || indexBuffer.remaining() != (long) idxCount * draw.indexType().bytes
                    || indexBuffer.remaining() % Integer.BYTES != 0) {
                return false;
            }
        }
        int type = sorted && draw.indexType() == VertexFormat.IndexType.SHORT ? GL32C.GL_UNSIGNED_SHORT : GL32C.GL_UNSIGNED_INT;
        return view.enqueue(section, mesh, layer, node, vertexBuffer, indexBuffer, vertices, type);
    }

    private boolean enqueue(RenderSection section, CompiledSectionMesh mesh, ChunkSectionLayer layer, long node,
                            ByteBuffer vertices, ByteBuffer indices, int count, int type) {
        int ox = SectionPos.sectionToBlockCoord(SectionPos.x(node)) & VertexRegion.MASK;
        int oy = SectionPos.sectionToBlockCoord(SectionPos.y(node)) & VertexRegion.MASK;
        int oz = SectionPos.sectionToBlockCoord(SectionPos.z(node)) & VertexRegion.MASK;
        ByteBuffer v = null, i = null;
        QuadFaces faces = null;
        boolean queued = false;
        try {
            if (vertices != null) {
                v = MemoryUtil.memAlloc(vertices.remaining());
                MemoryUtil.memCopy(vertices, v);
                VertexRegion.translate(v, STRIDE, ox, oy, oz);
                if (layer != ChunkSectionLayer.TRANSLUCENT) { // which is sorted by distance
                    faces = QuadFaces.split(v, STRIDE);
                }
            }
            if (indices != null) {
                i = MemoryUtil.memAlloc(indices.remaining());
                MemoryUtil.memCopy(indices, i);
            }
            synchronized (pendingUploads) {
                if (arena.closed || this != current) return false;
                pendingUploads.add(new PendingUpload(section, mesh, layer, node, ox, oy, oz, count, faces, v, i, type));
                queued = true;
                return true;
            }
        } finally {
            if (!queued) {
                if (v != null) MemoryUtil.memFree(v);
                if (i != null) MemoryUtil.memFree(i);
            }
        }
    }

    private static void uploadVanilla(RegionSection place, ChunkSectionLayer layer, CompiledSectionMesh mesh,
                                      ByteBuffer vbuf, ByteBuffer ibuf) {
        BYPASS_UPLOAD.set(Boolean.TRUE);
        try {
            // A full staging buffer is flushed by addSectionBuffersToUberBuffer on the render thread.
            if (!place.tessera$uploadVanilla(layer, mesh, vbuf, ibuf)
                    && !place.tessera$uploadVanilla(layer, mesh, vbuf, ibuf)) {
                throw new IllegalStateException("No room in the section staging buffer after flushing");
            }
        } finally {
            BYPASS_UPLOAD.remove();
        }
    }

    // The dispatcher lock covers callbacks, mesh closure, publication and allocation offsets as in prepareChunkRenders.
    private void drainPending(SectionRenderDispatcher dispatcher) {
        PendingUpload[] batch;
        synchronized (pendingUploads) {
            batch = pendingUploads.isEmpty() ? null : pendingUploads.toArray(PendingUpload[]::new);
            pendingUploads.clear();
        }
        if (batch != null) {
            try {
                for (PendingUpload p : batch) finishUpload(p);
            } finally {
                for (PendingUpload p : batch) p.close();
            }
        }
        dispatcher.uploadGlobalGeomBuffersToGPU();
    }

    private void finishUpload(PendingUpload p) {
        RegionalMesh rm = (RegionalMesh) p.mesh;
        if (rm.tessera$closed()) return;
        RegionSection place = (RegionSection) p.section;
        if (place.tessera$node() != p.expectedNode) {
            if (p.vbuf != null && p.section.getSectionMesh() != p.mesh) place.tessera$discard(p.mesh);
            return;
        }
        if (p.vbuf == null) {
            if (p.section.getSectionMesh() != p.mesh) return;
            Slice slice = rm.tessera$slice(TRANSLUCENT);
            if (slice == null) {
                // An external reader moved the layer to the game's buffers while this resort was queued.
                uploadVanilla(place, p.layer, p.mesh, null, p.ibuf);
            } else if (!updateIndices(slice, p.ibuf)) {
                materializeToUber(p.section, p.mesh, p.layer, slice);
                uploadVanilla(place, p.layer, p.mesh, null, p.ibuf);
            }
        } else if (upload(place.tessera$index(), rm, p.layer, p.vbuf, p.ibuf, p.vertices, p.faces, p.glIndexType,
                p.expectedNode, p.ox, p.oy, p.oz)) {
            p.mesh.setVertexBufferUploaded(p.layer);
            p.mesh.setIndexBufferUploaded(p.layer);
            place.tessera$checkSectionMesh(p.mesh);
        } else {
            VertexRegion.translate(p.vbuf, STRIDE, -p.ox, -p.oy, -p.oz);
            uploadVanilla(place, p.layer, p.mesh, p.vbuf, p.ibuf);
        }
    }^/
    //?}

    private boolean upload(int sectionIndex, RegionalMesh mesh, ChunkSectionLayer layer,
                           ByteBuffer vertexBuffer, ByteBuffer sortedIndices, int vertices, QuadFaces faces, int glIndexType,
                           long sectionNode, int ox, int oy, int oz) {
        if (Health.failed(Module.WORLD)) {
            return false;
        }
        int x = SectionPos.sectionToBlockCoord(SectionPos.x(sectionNode));
        int y = SectionPos.sectionToBlockCoord(SectionPos.y(sectionNode));
        int z = SectionPos.sectionToBlockCoord(SectionPos.z(sectionNode));
        int layerIdx = layer.ordinal();
        try {
            VertexRegion region = arena.region(x, y, z);
            Slice slice;
            if (layerIdx == TRANSLUCENT) {
                long slot = arena.uploadSorted(region, vertexBuffer, sortedIndices);
                if (slot < 0) return false;
                slice = new Slice(this, region, sectionIndex, layerIdx, VertexRegion.vertexFirst(slot), vertices, null,
                        VertexRegion.indexFirst(slot), sortedIndices.remaining(), glIndexType, ox, oy, oz);
            } else {
                int first = arena.upload(region, vertexBuffer);
                if (first < 0) return false;
                slice = new Slice(this, region, sectionIndex, layerIdx, first, vertices, faces, 0, 0, glIndexType, ox, oy, oz);
            }
            Slice old = mesh.tessera$slice(layerIdx);
            mesh.tessera$setSlice(layerIdx, slice);
            if (old != null) release(old);
            if (arena.visible.get(sectionIndex)) dirty = true;
            return true;
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            return false;
        }
    }

    // Zero-wait in-place index update for ResortTransparencyTask. Render thread.
    public static boolean updateIndices(Slice slice, ByteBuffer data) {
        SectionRegions view = slice.view;
        if (slice.released || view.arena.closed || view != current) {
            return true;
        }
        if (Health.failed(Module.WORLD) || !slice.sorted() || slice.indexBytes != data.remaining()) {
            return false;
        }
        try {
            view.arena.updateIndices(slice.region, slice.indexFirst, data);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            return false;
        }
    }

    public static void releaseSlice(Slice slice) {
        if (slice == null || slice.released) return;
        if (!RenderSystem.isOnRenderThread()) {
            slice.view.toRelease.add(slice);
            return;
        }
        slice.view.release(slice);
    }

    private void release(Slice slice) {
        if (slice == null || slice.released) return;
        slice.released = true;
        if (arena.closed) return;
        arena.release(slice.region, slice.first, slice.vertices, slice.indexFirst, slice.indexWords());
        if (arena.visible.get(slice.sectionIndex)) dirty = true;
    }

    private static void readBack(RegionalMesh mesh, Slice slice, java.util.function.BiConsumer<ByteBuffer, ByteBuffer> upload) {
        if (slice.released || slice.view.arena.closed) {
            mesh.tessera$clearSlice(slice.layer);
            return;
        }
        ByteBuffer vertices = MemoryUtil.memAlloc(slice.vertices * STRIDE);
        ByteBuffer indices = null;
        try {
            slice.region.read(slice.first, vertices);
            VertexRegion.translate(vertices, STRIDE, -slice.ox, -slice.oy, -slice.oz);
            if (slice.sorted()) {
                indices = MemoryUtil.memAlloc(slice.indexBytes);
                slice.region.readIndices(slice.indexFirst, indices);
            }
            upload.accept(vertices, indices);
            mesh.tessera$clearSlice(slice.layer);
            slice.view.release(slice);
        } finally {
            MemoryUtil.memFree(vertices);
            if (indices != null) MemoryUtil.memFree(indices);
        }
    }

    //? <26.1 {
    public static SectionBuffers materialize(RegionalMesh mesh, ChunkSectionLayer layer, Slice slice) {
        if (!RenderSystem.isOnRenderThread()) return null;
        try {
            RegionArena.withUploadArray(() -> readBack(mesh, slice, (vertices, indices) -> store(mesh, layer, slice, vertices, indices)));
        } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            RegionArena.failed(failure); // the game builds every section again before the next frame
        }
        return mesh.tessera$rawBuffers(layer);
    }

    /^* Into buffers of the section's own. ^/
    private static void store(RegionalMesh mesh, ChunkSectionLayer layer, Slice slice, ByteBuffer vertices, ByteBuffer indices) {
        GpuDevice device = RenderSystem.getDevice();
        GpuBuffer vb = device.createBuffer(() -> "Section vertex buffer", 40, vertices);
        GpuBuffer ib = null;
        try {
            if (indices != null) ib = device.createBuffer(() -> "Section index buffer", 72, indices);
            VertexFormat.IndexType type = slice.indexType == GL32C.GL_UNSIGNED_SHORT ? VertexFormat.IndexType.SHORT : VertexFormat.IndexType.INT;
            mesh.tessera$putBuffers(layer, new SectionBuffers(vb, ib, slice.vertices / 4 * 6, type));
        } catch (RuntimeException | Error failure) {
            vb.close();
            if (ib != null) ib.close();
            throw failure;
        }
    }
    //?} else {
    /^public static void ensureAllocation(SectionRenderDispatcher dispatcher, SectionMesh mesh, ChunkSectionLayer layer) {
        if (!(mesh instanceof CompiledSectionMesh compiled) || !RenderSystem.isOnRenderThread()) return;
        RegionalMesh rm = (RegionalMesh) compiled;
        if ((rm.tessera$sliceMask() & (1 << layer.ordinal())) == 0) return;
        dispatcher.lock();
        try {
            Slice slice = rm.tessera$slice(layer.ordinal());
            if (slice == null || slice.view != current || rm.tessera$closed()) return;
            RenderSection section = (RenderSection) slice.view.arena.sections[slice.sectionIndex];
            materializeToUber(section, compiled, layer, slice);
            dispatcher.uploadGlobalGeomBuffersToGPU();
        } finally {
            dispatcher.unlock();
        }
    }

    private static void materializeToUber(RenderSection section, CompiledSectionMesh mesh, ChunkSectionLayer layer, Slice slice) {
        try {
            readBack((RegionalMesh) mesh, slice, (vertices, indices) ->
                    uploadVanilla((RegionSection) section, layer, mesh, vertices, indices));
        } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            RegionArena.failed(failure); // the game builds every section again before the next frame
        }
    }^/
    //?}

    private void clearLists() {
        arena.clearCommands();
        snapshot.clear();
        translucentScratch.clear();
        source = null;
        sourceSize = 0;
        dirty = true;
        //? >=1.21.11 {
        /^hasFading = false;
        if (fadingCommands != null) {
            for (RegionCommands<FadingKey> cmd : fadingCommands) {
                if (cmd != null) cmd.clear();
            }
        }
        fadingKeys.clear();
        fadingByKey.clear();^/
        //?}
        for (ArrayList<FallbackDraw> list : fallbackDraws) list.clear();
        visibleRegions.clear();
        fallbackSections.clear();
        maxFallbackIndices = 0;
    }

    private void noteRegion(VertexRegion region) {
        int slot = region.slot;
        if (slot >= regionSeen.length) {
            int next = Math.max(slot + 1, regionSeen.length * 2);
            regionSeen = Arrays.copyOf(regionSeen, next);
            regionUbo = Arrays.copyOf(regionUbo, next);
        }
        if (regionSeen[slot] != regionSeenEpoch) {
            regionSeen[slot] = regionSeenEpoch;
            visibleRegions.add(region);
        }
    }

    //? >=1.21.11 {
    /^@SuppressWarnings("unchecked")
    private RegionCommands<FadingKey> fadingCmd(int layer) {
        if (fadingCommands == null) fadingCommands = new RegionCommands[LAYER_COUNT];
        if (fadingCommands[layer] == null) fadingCommands[layer] = new RegionCommands<>();
        return fadingCommands[layer];
    }

    private FadingKey fadingKey(VertexRegion region, RenderSection section, RegionSection rs) {
        long uploaded = rs.tessera$uploadedTime();
        long duration = rs.tessera$fadeDuration();
        long k = ((long) region.slot << 32) ^ (uploaded * 0x9E3779B97F4A7C15L) ^ (duration << 16);
        FadingKey existing = fadingByKey.get(k);
        if (existing != null && existing.region == region && existing.uploadedTime == uploaded && existing.fadeDuration == duration) {
            return existing;
        }
        FadingKey created = new FadingKey(region, section, uploaded, duration, fadingKeys.size());
        fadingKeys.add(created);
        if (existing == null) fadingByKey.put(k, created);
        return created;
    }^/
    //?}

    //? <26.1 {
    private static SectionBuffers rawBuffersOf(SectionMesh mesh, ChunkSectionLayer layer) {
        return mesh instanceof RegionalMesh rm ? rm.tessera$rawBuffers(layer) : mesh.getBuffers(layer);
    }
    //?} else {
    /^private FallbackDraw uberFallbackOf(SectionRenderDispatcher dispatcher, SectionMesh mesh, ChunkSectionLayer layer, int fbIdx) {
        if (dispatcher == null) return null;
        SectionMesh.SectionDraw draw = mesh.getSectionDraw(layer);
        if (draw == null) return null;
        SectionRenderDispatcher.RenderSectionBufferSlice slice = dispatcher.getRenderSectionSlice(mesh, layer);
        if (slice == null || (draw.hasCustomIndexBuffer() && slice.indexBuffer() == null)) return null;
        VertexFormat.IndexType idxType = draw.hasCustomIndexBuffer() ? draw.indexType() : null;
        GpuBuffer ib = draw.hasCustomIndexBuffer() ? slice.indexBuffer() : null;
        int firstIndex = draw.hasCustomIndexBuffer() ? (int) (slice.indexBufferOffset() / idxType.bytes) : 0;
        int baseVertex = (int) (slice.vertexBufferOffset() / layer.pipeline().getVertexFormat().getVertexSize());
        if (!draw.hasCustomIndexBuffer() && draw.indexCount() > maxFallbackIndices) maxFallbackIndices = draw.indexCount();
        return new FallbackDraw(fbIdx, slice.vertexBuffer(), ib, idxType, firstIndex, draw.indexCount(), baseVertex);
    }^/
    //?}

    private void rebuildLists(ObjectArrayList<RenderSection> visibleSections,
                              //? >=26.1
                              /^SectionRenderDispatcher dispatcher,^/
                              long now) {
        clearLists();
        revision++;
        dirty = false;
        source = visibleSections;
        sourceSize = visibleSections.size();
        snapshot.addAll(visibleSections);
        if (++regionSeenEpoch == 0) {
            Arrays.fill(regionSeen, 0);
            regionSeenEpoch = 1;
        }
        Object[] allSections = arena.sections;
        for (int i = 0, n = visibleSections.size(); i < n; i++) {
            RenderSection section = visibleSections.get(i);
            RegionSection rs = (RegionSection) section;
            int sectionIndex = rs.tessera$indexIn(allSections);
            if (sectionIndex >= 0) arena.visible.set(sectionIndex);
            if (((SectionContent) section).tessera$empty()) continue;
            SectionMesh mesh = section.getSectionMesh();
            if (mesh == CompiledSectionMesh.UNCOMPILED || mesh == CompiledSectionMesh.EMPTY) continue;
            //? >=1.21.11 {
            /^boolean fading = section.getVisibility(now) < 1.0f;
            if (fading) hasFading = true;^/
            //?}
            RegionalMesh rm = sectionIndex >= 0 && mesh instanceof RegionalMesh regional ? regional : null;
            int mask = rm != null && !rm.tessera$hasRawBuffers() ? rm.tessera$sliceMask() : (1 << LAYER_COUNT) - 1;
            Slice[] slices = rm == null ? null : rm.tessera$slices();
            int fbIdx = -1;
            for (int bits = mask; bits != 0; bits &= bits - 1) {
                int l = Integer.numberOfTrailingZeros(bits);
                Slice slice = slices == null ? null : slices[l];
                if (slice != null && !slice.released && slice.view == this && slice.sectionIndex == sectionIndex) {
                    if (l == TRANSLUCENT) {
                        translucentScratch.add(slice);
                    //? >=1.21.11 {
                    /^} else if (fading) {
                        fadingCmd(l).add(fadingKey(slice.region, section, rs), slice.first, slice.vertices / 4 * 6);^/
                    //?}
                    } else {
                        noteRegion(slice.region);
                        arena.draw(l, slice.region, slice.first, slice.vertices, slice.faces);
                    }
                    continue;
                }
                int nextIdx = fbIdx < 0 ? fallbackSections.size() : fbIdx;
                //? <26.1 {
                SectionBuffers sb = rawBuffersOf(mesh, LAYERS[l]);
                if (sb == null) continue;
                if (sb.getIndexBuffer() == null) maxFallbackIndices = Math.max(maxFallbackIndices, sb.getIndexCount());
                FallbackDraw fb = new FallbackDraw(nextIdx, sb);
                //?} else {
                /^FallbackDraw fb = uberFallbackOf(dispatcher, mesh, LAYERS[l], nextIdx);
                if (fb == null) continue;^/
                //?}
                if (fbIdx < 0) {
                    fbIdx = nextIdx;
                    fallbackSections.add(section);
                }
                fallbackDraws[l].add(fb);
                if (l == TRANSLUCENT) translucentScratch.add(null);
            }
        }

        // Vanilla reverses a wholly non-regional list itself. In mixed lists each null consumes one
        // fallback in reverse order, keeping the exact mesh and allocation captured in the first pass.
        ArrayList<FallbackDraw> water = fallbackDraws[TRANSLUCENT];
        if (translucentScratch.size() > water.size()) {
            int next = water.size();
            for (int i = translucentScratch.size() - 1; i >= 0; i--) {
                Slice slice = translucentScratch.get(i);
                if (slice == null) {
                    FallbackDraw fb = water.get(--next);
                    BlockPos origin = ((RegionSection) fallbackSections.get(fb.sectionIdx)).tessera$origin();
                    arena.translucent.addFallback(origin.getX() & ~VertexRegion.MASK, origin.getY() & ~VertexRegion.MASK,
                            origin.getZ() & ~VertexRegion.MASK, fb);
                    continue;
                }
                VertexRegion region = slice.region;
                int tag = -1;
                //? >=1.21.11 {
                /^RenderSection section = (RenderSection) allSections[slice.sectionIndex];
                if (section.getVisibility(now) < 1.0f) tag = fadingKey(region, section, (RegionSection) section).index;^/
                //?}
                if (tag < 0) noteRegion(region);
                arena.translucent.addRegional(region.x, region.y, region.z, region, region.slot, slice.first,
                        (long) slice.indexFirst * Integer.BYTES, slice.vertices / 4 * 6, slice.indexType, tag);
            }
            water.clear();
        }
        translucentScratch.clear();
    }

    //? <26.1 {
    // Replaces vanilla's per-section prepareChunkRenders loop with one uniform block per visible region.
    public static ChunkSectionsToRender prepare(LevelRenderer renderer, ObjectArrayList<RenderSection> visibleSections,
                                                Matrix4fc frustumMatrix, double x, double y, double z) {
        SectionRegions view = current;
        if (view == null || view.arena.closed || !WorldDrawing.on() || !main(renderer)) return null;
        try {
            return view.prepareFrame(visibleSections, frustumMatrix, x, y, z);
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            return null;
        }
    }

    private static RenderPass.Draw<GpuBufferSlice[]> drawOf(FallbackDraw fb, int uboIdx) {
        SectionBuffers sb = fb.buffers;
        GpuBuffer ib = sb.getIndexBuffer();
        return new RenderPass.Draw<>(0, sb.getVertexBuffer(), ib, ib == null ? null : sb.getIndexType(),
                0, sb.getIndexCount(), (all, uploader) -> uploader.upload(UBO_NAME, all[uboIdx]));
    }
    //?} else {
    /^public static ChunkSectionsToRender prepare(LevelRenderer renderer, SectionRenderDispatcher dispatcher,
                                                ObjectArrayList<RenderSection> visibleSections, Matrix4fc modelViewMatrix) {
        SectionRegions view = current;
        if (view == null || view.arena.closed || !main(renderer)) return null;
        if (!WorldDrawing.on()) {
            view.restoreVisible(dispatcher, visibleSections);
            return null;
        }
        try {
            Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().position();
            dispatcher.lock();
            try {
                return view.prepareFrame(dispatcher, visibleSections, modelViewMatrix, cam.x, cam.y, cam.z);
            } finally {
                dispatcher.unlock();
            }
        } catch (RuntimeException | LinkageError failure) {
            RegionArena.failed(failure);
            view.restoreVisible(dispatcher, visibleSections);
            return null;
        }
    }

    private static RenderPass.Draw<GpuBufferSlice[]> drawOf(FallbackDraw fb, int uboIdx) {
        return new RenderPass.Draw<>(0, fb.vertexBuffer, fb.indexBuffer, fb.indexType,
                fb.firstIndex, fb.indexCount, fb.baseVertex, (all, uploader) -> uploader.upload(UBO_NAME, all[uboIdx]));
    }^/
    //?}

    private ChunkSectionsToRender prepareFrame(//? >=26.1
                                               /^SectionRenderDispatcher dispatcher,^/
                                               ObjectArrayList<RenderSection> visibleSections,
                                               Matrix4fc frustumMatrix, double x, double y, double z) {
        //? >=26.1
        /^drainPending(dispatcher);^/
        Slice rel;
        while ((rel = toRelease.poll()) != null) release(rel);
        RenderSection pub;
        while ((pub = published.poll()) != null) {
            int idx = ((RegionSection) pub).tessera$indexIn(arena.sections);
            if (idx >= 0 && arena.visible.get(idx)) dirty = true;
        }
        dirty |= arena.eye(x, y, z);
        boolean needRebuild = dirty || source != visibleSections || sourceSize != visibleSections.size();
        //? >=26.1
        /^needRebuild |= !fallbackSections.isEmpty(); // UberGpuBuffer can relocate allocations during a flush.^/
        //? >=1.21.11 {
        /^long now = needRebuild || hasFading || !fallbackSections.isEmpty() ? Util.getMillis() : 0L;
        if (!needRebuild && hasFading) {
            for (int i = 0, n = fadingKeys.size(); i < n; i++) {
                if (fadingKeys.get(i).sample.getVisibility(now) >= 1.0f) {
                    needRebuild = true;
                    break;
                }
            }
        }^/
        //?} else {
        long now = 0L;
        //?}
        if (needRebuild) {
            rebuildLists(visibleSections,
                    //? >=26.1
                    /^dispatcher,^/
                    now);
        }

        Matrix4f mv = new Matrix4f(frustumMatrix);
        int nRegions = visibleRegions.size(), nFallback = fallbackSections.size();
        //? >=1.21.11 {
        /^int nFading = fadingKeys.size();
        GpuTextureView blocksView = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        int atlasW = blocksView.getWidth(0), atlasH = blocksView.getHeight(0);^/
        //?} else {
        int nFading = 0;
        //?}
        int total = nRegions + nFading + nFallback;

        GpuBufferSlice[] slices = EMPTY_SLICES;
        if (total > 0) {
            //? >=1.21.11 {
            /^DynamicUniforms.ChunkSectionInfo[] infos = new DynamicUniforms.ChunkSectionInfo[total];
            for (int i = 0; i < nRegions; i++) {
                VertexRegion r = visibleRegions.get(i);
                if (r.slot >= regionUbo.length) regionUbo = Arrays.copyOf(regionUbo, Math.max(r.slot + 1, regionUbo.length * 2));
                regionUbo[r.slot] = i;
                infos[i] = new DynamicUniforms.ChunkSectionInfo(mv, r.x, r.y, r.z, 1.0f, atlasW, atlasH);
            }
            for (int i = 0; i < nFading; i++) {
                FadingKey fk = fadingKeys.get(i);
                infos[nRegions + i] = new DynamicUniforms.ChunkSectionInfo(mv, fk.region.x, fk.region.y, fk.region.z,
                        fk.sample.getVisibility(now), atlasW, atlasH);
            }
            for (int i = 0; i < nFallback; i++) {
                RenderSection s = fallbackSections.get(i);
                BlockPos p = ((RegionSection) s).tessera$origin();
                infos[nRegions + nFading + i] = new DynamicUniforms.ChunkSectionInfo(mv, p.getX(), p.getY(), p.getZ(), s.getVisibility(now), atlasW, atlasH);
            }
            slices = RenderSystem.getDynamicUniforms().writeChunkSections(infos);^/
            //?} else {
            DynamicUniforms.Transform[] infos = new DynamicUniforms.Transform[total];
            for (int i = 0; i < nRegions; i++) {
                VertexRegion r = visibleRegions.get(i);
                if (r.slot >= regionUbo.length) regionUbo = Arrays.copyOf(regionUbo, Math.max(r.slot + 1, regionUbo.length * 2));
                regionUbo[r.slot] = i;
                infos[i] = new DynamicUniforms.Transform(mv, WHITE, new Vector3f((float) (r.x - x), (float) (r.y - y), (float) (r.z - z)), IDENTITY, 1.0f);
            }
            for (int i = 0; i < nFallback; i++) {
                BlockPos p = ((RegionSection) fallbackSections.get(i)).tessera$origin();
                infos[nRegions + i] = new DynamicUniforms.Transform(mv, WHITE,
                        new Vector3f((float) (p.getX() - x), (float) (p.getY() - y), (float) (p.getZ() - z)), IDENTITY, 1.0f);
            }
            slices = RenderSystem.getDynamicUniforms().writeTransforms(infos);
            //?}
        }

        int regionalMask = 0, fallbackBase = nRegions + nFading;
        //? >=26.1 {
        /^EnumMap<ChunkSectionLayer, Int2ObjectOpenHashMap<List<RenderPass.Draw<GpuBufferSlice[]>>>> draws = new EnumMap<>(ChunkSectionLayer.class);^/
        //?} else {
        EnumMap<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> draws = new EnumMap<>(ChunkSectionLayer.class);
        //?}
        for (int l = 0; l < LAYER_COUNT; l++) {
            boolean hasLayer = l == TRANSLUCENT ? arena.translucent.hasRegional() : arena.commands[l].size() > 0;
            //? >=1.21.11
            /^hasLayer |= fadingCommands != null && fadingCommands[l] != null && fadingCommands[l].size() > 0;^/
            if (hasLayer) regionalMask |= (1 << l);
            ArrayList<FallbackDraw> fallbacks = fallbackDraws[l];
            List<RenderPass.Draw<GpuBufferSlice[]>> list = fallbacks.isEmpty() ? Collections.emptyList() : new ArrayList<>(fallbacks.size());
            for (int i = 0; i < fallbacks.size(); i++) {
                FallbackDraw fb = fallbacks.get(i);
                list.add(drawOf(fb, fallbackBase + fb.sectionIdx));
            }
            //? >=26.1 {
            /^var groups = new Int2ObjectOpenHashMap<List<RenderPass.Draw<GpuBufferSlice[]>>>();
            if (hasLayer || !list.isEmpty()) groups.put(0, list);
            draws.put(LAYERS[l], groups);^/
            //?} else {
            draws.put(LAYERS[l], list);
            //?}
        }
        ChunkSectionsToRender result = new ChunkSectionsToRender(
                //? >=1.21.11
                /^blocksView,^/
                draws, maxFallbackIndices, slices);
        if (regionalMask != 0) {
            ((RegionalPass) (Object) result).tessera$setPlan(new Plan(this, slices, nRegions, fallbackBase, mv, x, y, z,
                    //? >=26.1
                    /^dispatcher,^/
                    regionalMask));
        }
        return result;
    }

    public static void beginDraw(Plan plan, ChunkSectionLayer layer) { activePlan = plan; activeLayer = layer; }
    public static void endDraw() { activePlan = null; activeLayer = null; }

    // Runs inside GlCommandEncoder.executeDrawMultiple right after trySetup succeeds.
    public static boolean drawActive(Object pass, FallbackDrawer fallbackDrawer) {
        Plan plan = activePlan;
        ChunkSectionLayer layer = activeLayer;
        if (plan == null || layer == null) return true;
        SectionRegions view = plan.view;
        GlRenderPipeline pipeline = ((GlRenderPassAccessor) pass).tessera$pipeline();
        if (pipeline == null || pipeline.info().getVertexFormat() != DefaultVertexFormat.BLOCK
                || pipeline.info().getVertexFormatMode() != VertexFormat.Mode.QUADS
                || !(pipeline.program().getUniform(UBO_NAME) instanceof Uniform.Ubo(int uboBinding))) {
            RegionArena.disableShaders();
            plan.scheduleFallback(layer);
            return false;
        }
        try {
            boolean checked = view.arena.beginDraw();
            int layerIdx = layer.ordinal();
            if (layerIdx == TRANSLUCENT) {
                view.arena.drawTranslucent(plan.x, plan.y, plan.z,
                        (region, tag) -> bindUbo(uboBinding, plan.slices[tag < 0 ? view.regionUbo[region.slot] : plan.fadingUboBase + tag]),
                        SectionRegions::unbindVao,
                        fb -> {
                            bindUbo(uboBinding, plan.slices[plan.fallbackUboBase + fb.sectionIdx]);
                            //? <26.1 {
                            fallbackDrawer.draw(fb.buffers);
                            //?} else {
                            /^fallbackDrawer.draw(fb);^/
                            //?}
                        });
            } else {
                int indexType = view.quadIndices.type();
                view.arena.drawOpaque(layerIdx, indexType,
                        region -> bindUbo(uboBinding, plan.slices[view.regionUbo[region.slot]]));
                //? >=1.21.11 {
                /^RegionCommands<FadingKey> fading = view.fadingCommands != null ? view.fadingCommands[layerIdx] : null;
                if (fading != null) {
                    for (int i = 0; i < fading.size(); i++) {
                        RegionCommands.Group<FadingKey> group = fading.get(i);
                        bindUbo(uboBinding, plan.slices[plan.fadingUboBase + group.region.index]);
                        group.region.region.draw(group, indexType);
                        view.arena.drewAny = true;
                    }
                }^/
                //?}
                if (view.arena.drewAny) unbindVao();
            }
            view.arena.endDraw(checked);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            unbindVao();
            RegionArena.failed(failure);
            if (!view.arena.drewAny) plan.scheduleFallback(layer);
            return false;
        }
    }

    private static void unbindVao() {
        GL32C.glBindVertexArray(0);
        RepeatedBinds.invalidate();
    }

    private static void bindUbo(int binding, GpuBufferSlice slice) {
        GL32.glBindBufferRange(GL32.GL_UNIFORM_BUFFER, binding, ((GlBufferAccessor) slice.buffer()).tessera$handle(),
                slice.offset(), slice.length());
    }

    public static int groupMask(ChunkSectionLayerGroup group) {
        int mask = 0;
        for (ChunkSectionLayer layer : group.layers()) mask |= (1 << layer.ordinal());
        return mask;
    }

    // The encoder could already have drawn another layer of the same group.
    public static ChunkSectionsToRender buildVanilla(Plan plan, int layerMask) {
        ChunkSectionsToRender all = plan.vanilla();
        //? >=26.1 {
        /^var draws = new EnumMap<>(all.drawGroupsPerLayer());
        draws.replaceAll((layer, groups) -> (layerMask & (1 << layer.ordinal())) == 0 ? new Int2ObjectOpenHashMap<>() : groups);^/
        //?} else {
        var draws = new EnumMap<>(all.drawsPerLayer());
        draws.replaceAll((layer, list) -> (layerMask & (1 << layer.ordinal())) == 0 ? List.of() : list);
        //?}
        //? >=1.21.11 {
        /^return new ChunkSectionsToRender(all.textureView(), draws, all.maxIndicesRequired(), all.chunkSectionInfos());^/
        //?} else {
        return new ChunkSectionsToRender(draws, all.maxIndicesRequired(), all.dynamicTransforms());
        //?}
    }

    //? >=26.1 {
    /^private void restoreVisible(SectionRenderDispatcher dispatcher, ObjectArrayList<RenderSection> visible) {
        dispatcher.lock();
        try {
            // Finish all allocations before the game starts recording offsets. Growth can move earlier draws.
            for (RenderSection section : visible) {
                if (!(section.getSectionMesh() instanceof CompiledSectionMesh mesh)) continue;
                RegionalMesh rm = (RegionalMesh) mesh;
                for (int bits = rm.tessera$sliceMask(); bits != 0; bits &= bits - 1) {
                    int l = Integer.numberOfTrailingZeros(bits);
                    materializeToUber(section, mesh, LAYERS[l], rm.tessera$slice(l));
                }
            }
            dispatcher.uploadGlobalGeomBuffersToGPU();
        } finally {
            dispatcher.unlock();
        }
    }^/
    //?}
    *///?}
}
