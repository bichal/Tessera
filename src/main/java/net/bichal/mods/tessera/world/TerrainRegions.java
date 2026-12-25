package net.bichal.mods.tessera.world;

//? >=1.21 && <1.21.10 {
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.gpu.GlState;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.CompiledSection;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
//?}

/** The game's side of region drawing. One instance per view area, owned by the render thread. */
public final class TerrainRegions {

    //? >=1.21 && <1.21.10 {
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/TerrainRegions");
    private static final List<RenderType> OPAQUE = List.of(RenderType.solid(), RenderType.cutoutMipped(), RenderType.cutout());
    private static volatile TerrainRegions current;
    /** Those that keep more than one world, or draw the sections of this one from elsewhere. */
    private static final List<String> OTHER_WORLDS = List.of("immersive_portals", "immersive_portals_core", "imm_ptl_core");
    private static final Set<String> VERSIONS = Set.of("1.21", "1.21.1");
    /** How long a region has to stay as it is before it gives back what it does not use. */
    private static final long IDLE = 5_000_000_000L;
    private static Boolean possible, shaders;
    private static boolean wanted, tried;

    private final Long2ObjectOpenHashMap<VertexRegion> regions = new Long2ObjectOpenHashMap<>();
    private final IdentityHashMap<VertexBuffer, Slice> meshes = new IdentityHashMap<>();
    private final List<RegionCommands<VertexRegion>> commands = List.of(new RegionCommands<>(), new RegionCommands<>(), new RegionCommands<>());
    private final BitSet visible = new BitSet();
    private final ConcurrentLinkedQueue<RenderSection> published = new ConcurrentLinkedQueue<>();
    private final RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
    private final VertexRegion.Quads quads = new VertexRegion.Quads() {
        @Override public int stride() { return DefaultVertexFormat.BLOCK.getVertexSize(); }
        @Override public void attributes() { DefaultVertexFormat.BLOCK.setupBufferState(); }
        @Override public boolean hasIndices(int count) { return indices.hasStorage(count); }
        @Override public void bindIndices(int count) { indices.bind(count); }
    };
    private final int staging = GL15C.glGenBuffers();
    private int draws, frames;

    private record Slice(RegionUpload build, VertexRegion region, int first, MeshData.DrawState state) {
    }

    private TerrainRegions() {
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
            possible = VERSIONS.contains(GameVersions.current()) && OTHER_WORLDS.stream().noneMatch(ModCompat::isLoaded);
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
        for (String file : List.of("core/rendertype_solid.vsh", "core/rendertype_cutout.vsh", "core/rendertype_cutout_mipped.vsh",
                "core/rendertype_solid.json", "core/rendertype_cutout.json", "core/rendertype_cutout_mipped.json",
                "include/fog.glsl", "include/light.glsl")) {
            String pack = resources.getResource(ResourceLocation.withDefaultNamespace("shaders/" + file))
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
    private static boolean main(LevelRenderer renderer) {
        return renderer == Minecraft.getInstance().levelRenderer;
    }

    /** One region at a time gives back what it grew too much. */
    private void trim() {
        long now = System.nanoTime();
        try {
            for (VertexRegion region : regions.values()) {
                if (region.trim(now, IDLE)) {
                    BufferUploader.invalidate();
                    return;
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
        }
    }

    public static void newView(LevelRenderer renderer) {
        if (!main(renderer)) {
            return;
        }
        wanted = Minecraft.getInstance().level != null && allowed();
        if (wanted) {
            try {
                if (!tried) {
                    tried = true;
                    String wrong = !GL.getCapabilities().OpenGL32 ? "the graphics driver has no OpenGL 3.2" : Health.trusts(Module.WORLD) ? null : RegionCheck.run();
                    BufferUploader.invalidate();
                    LOGGER.info(wrong == null ? "Drawing opaque terrain in regions of 8x8x8 sections" : "Drawing terrain section by section: {}", wrong);
                    possible = wrong == null;
                }
                if (possible) {
                    current = new TerrainRegions();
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

    boolean upload(RegionUpload build, VertexBuffer buffer, MeshData data) {
        if (Health.failed(Module.WORLD)) {
            return false;
        }
        long key = key(build.x, build.y, build.z);
        try {
            VertexRegion region = regions.get(key);
            if (region == null) {
                region = new VertexRegion(build.x, build.y, build.z, quads);
                regions.put(key, region);
            }
            int first = region.upload(staging, data.vertexBuffer());
            BufferUploader.invalidate(); // no vertex array is bound, whatever it remembers
            Slice old = meshes.put(buffer, new Slice(build, region, first, data.drawState()));
            ((SectionBuffer) buffer).tessera$regional(true);
            release(old);
            changed(build.section);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
            return false;
        }
    }

    /** The old range can be reused immediately. The next write is an ordered GPU copy. */
    private void release(Slice slice) {
        if (slice != null) {
            VertexRegion region = slice.region;
            if (region.release(slice.first, slice.state.vertexCount())) {
                regions.remove(key(region.x, region.y, region.z));
                region.close();
            }
            changed(slice.build.section);
        }
    }

    private void changed(RenderSection section) {
        if (visible.get(section.index)) {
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

    public static void reset(RenderSection section) {
        TerrainRegions view = current;
        if (view != null) {
            view.changed(section);
            for (RenderType layer : OPAQUE) {
                discard(section.getBuffer(layer));
            }
        }
    }

    /** Empty builds can publish on a worker. Only the render thread may release a range or change a draw list. */
    public static void published(RenderSection section) {
        TerrainRegions view = current;
        if (view != null) {
            view.published.add(section);
        }
    }

    static void update() {
        TerrainRegions view = current;
        if (view != null) {
            RenderSection section;
            while ((section = view.published.poll()) != null) {
                view.changed(section);
                CompiledSection compiled = section.getCompiled();
                for (RenderType type : OPAQUE) {
                    if (compiled.isEmpty(type)) {
                        VertexBuffer buffer = section.getBuffer(type);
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
        int bytes = slice.state.vertexCount() * slice.state.format().getVertexSize();
        try (ByteBufferBuilder builder = new ByteBufferBuilder(bytes)) {
            builder.reserve(bytes);
            MeshData data = new MeshData(builder.build(), slice.state);
            slice.region.read(slice.first, data.vertexBuffer());
            slice.build.translate(data.vertexBuffer(), -1);
            int previous = GL15C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING);
            try {
                buffer.upload(data); // also retires the slice
            } finally {
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, previous);
            }
        }
    }

    void clearCommands() {
        visible.clear();
        commands.forEach(RegionCommands::clear);
    }

    void include(RenderSection section) {
        visible.set(section.index);
    }

    boolean add(RenderSection section, RenderType layer) {
        int index = OPAQUE.indexOf(layer);
        if (index < 0) {
            return false;
        }
        Slice slice = meshes.get(section.getBuffer(layer));
        if (slice == null) {
            return false;
        }
        commands.get(index).add(slice.region, slice.first, slice.state.indexCount());
        return true;
    }

    /** The game asks for the iterator before applying the shader. Draw on its first test, after apply.
     * Keeping both decisions here makes it impossible to filter out meshes without also drawing them. */
    public static <S> ObjectListIterator<S> iterator(ObjectArrayList<S> visible, ObjectListIterator<S> rest, RenderType type,
                                                      double x, double y, double z) {
        TerrainRegions view = current;
        int index = view == null || !WorldDrawing.on() ? -1 : OPAQUE.indexOf(type);
        if (index < 0 || view.commands.get(index).size() == 0) {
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

    private boolean draw(int index, double x, double y, double z) {
        try {
            if (Health.breaks("WORLD") && draws == 20) {
                throw new IllegalStateException("Told to break world drawing");
            }
            var expected = switch (index) {
                case 0 -> GameRenderer.getRendertypeSolidShader();
                case 1 -> GameRenderer.getRendertypeCutoutMippedShader();
                default -> GameRenderer.getRendertypeCutoutShader();
            };
            Uniform offset = expected == null || expected != RenderSystem.getShader() ? null : expected.CHUNK_OFFSET;
            if (offset == null) {
                LOGGER.info("Another mod draws the terrain with a shader of its own: its sections are drawn one by one");
                shaders = false;
                return false;
            }
            RegionCommands<VertexRegion> layer = commands.get(index);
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
        } catch (RuntimeException | LinkageError failure) {
            // Only opaque layers use this path. The original iterator and on-demand buffers cover this frame.
            VertexBuffer.unbind();
            failed(failure);
            return false;
        }
    }
    //?}
}
