package net.bichal.mods.tessera.world;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.gpu.GlState;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.util.Mth;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;

/**
 * Version-independent core shared by {@link TerrainRegions} (1.20–1.21.4) and {@link SectionRegions} (1.21.6–1.21.11, 26.1):
 * capability and shader gating, the map of 8x8x8 {@link VertexRegion}s and their dense slots, staging buffer uploads and
 * idle trimming, draw-error checking, and the per-layer command buffers. Render thread.
 */
final class RegionArena<F> {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/TerrainRegions");
    /** Mods that keep more than one world, or draw this one's sections from elsewhere. */
    private static final List<String> OTHER_WORLDS = List.of("immersive_portals", "immersive_portals_core", "imm_ptl_core");
    /** How long a region must stay unchanged before giving back spare capacity. */
    private static final long IDLE = 5_000_000_000L;

    private static Boolean possible, shaders;
    private static boolean wanted, tried;

    final Object[] sections;
    final RegionCommands<VertexRegion>[] commands;
    final TranslucentCommands<VertexRegion, F> translucent = new TranslucentCommands<>();
    final BitSet visible = new BitSet();
    final int staging;
    volatile boolean closed;

    private final Long2ObjectOpenHashMap<VertexRegion> regions = new Long2ObjectOpenHashMap<>();
    private final IntArrayList freeSlots = new IntArrayList();
    private final VertexRegion.Quads quads;
    private int nextSlot;
    private int draws, frames;
    /** The block the world is seen from, and whether that says nothing of what can be seen. */
    private int eyeX, eyeY, eyeZ;
    private boolean wholeMeshes = true;
    boolean drewAny;

    @SuppressWarnings("unchecked")
    RegionArena(Object[] sections, int layerCount, int translucentLayer, VertexRegion.Quads quads) {
        this.sections = sections;
        this.quads = quads;
        this.commands = new RegionCommands[layerCount];
        for (int i = 0; i < layerCount; i++) {
            if (i != translucentLayer) {
                this.commands[i] = new RegionCommands<>();
            }
        }
        this.staging = GL15C.glGenBuffers();
        if (this.staging == 0) {
            throw new IllegalStateException("No terrain staging buffer available");
        }
    }

    static void reloaded() {
        shaders = null;
    }

    static void disableShaders() {
        TesseraLogs.detail(LOGGER, "Another mod draws the terrain with a shader of its own: its sections are drawn one by one");
        shaders = false;
    }

    static boolean shadersDisabled() {
        return Boolean.FALSE.equals(shaders);
    }

    static void failed(Throwable cause) {
        Health.report(Module.WORLD, "Could not draw terrain in regions", cause);
    }

    static boolean wanted() {
        return wanted;
    }

    static void clearWanted() {
        wanted = false;
    }

    static boolean allowed(BooleanSupplier deviceOk, BooleanSupplier stockShaders) {
        if (possible == null) {
            possible = OTHER_WORLDS.stream().noneMatch(ModCompat::isLoaded);
        }
        if (!possible || !WorldDrawing.wanted() || !deviceOk.getAsBoolean()) {
            return false;
        }
        if (shaders == null) {
            shaders = stockShaders.getAsBoolean();
        }
        return shaders;
    }

    /** Runs the one-time OpenGL capability and off-screen draw check when a new view is created. */
    static boolean checkAndWant(boolean hasWorld, BooleanSupplier deviceOk, BooleanSupplier stockShaders) {
        wanted = hasWorld && allowed(deviceOk, stockShaders) && (tried || GlState.canDraw());
        if (!wanted) {
            return false;
        }
        try {
            if (!tried) {
                String wrong = !GL.getCapabilities().OpenGL32 ? "the graphics driver has no OpenGL 3.2"
                        : Health.trusts(Module.WORLD) ? null : RegionCheck.run();
                tried = true;
                TesseraLogs.detail(LOGGER, wrong == null ? "Drawing terrain in regions of 8x8x8 sections" : "Drawing terrain section by section: {}", wrong);
                possible = wrong == null;
            }
            if (!possible) {
                wanted = false;
                return false;
            }
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failed(failure);
            wanted = false;
            return false;
        }
    }

    VertexRegion region(int x, int y, int z) {
        long key = TranslucentCommands.key(x & ~VertexRegion.MASK, y & ~VertexRegion.MASK, z & ~VertexRegion.MASK);
        VertexRegion region = regions.get(key);
        if (region == null) {
            int slot = freeSlots.isEmpty() ? nextSlot++ : freeSlots.popInt();
            region = new VertexRegion(x, y, z, slot, quads);
            regions.put(key, region);
        }
        return region;
    }

    /** Where the world is seen from. True if other quads may be in view than from the last place. */
    boolean eye(double x, double y, double z) {
        int blockX = Mth.floor(x), blockY = Mth.floor(y), blockZ = Mth.floor(z);
        boolean everything = WorldDrawing.flat;
        if (blockX == eyeX && blockY == eyeY && blockZ == eyeZ && everything == wholeMeshes) {
            return false;
        }
        eyeX = blockX;
        eyeY = blockY;
        eyeZ = blockZ;
        wholeMeshes = everything;
        return true;
    }

    /** Has a mesh drawn, or what can be seen of it. */
    void draw(int layer, VertexRegion region, int first, int vertices, QuadFaces faces) {
        if (faces == null || wholeMeshes) {
            commands[layer].add(region, region.slot, first, vertices / 4 * 6);
        } else {
            faces.add(commands[layer], region, first, eyeX - region.x, eyeY - region.y, eyeZ - region.z);
        }
    }

    int upload(VertexRegion region, ByteBuffer vertices) {
        return region.upload(staging, vertices);
    }

    long uploadSorted(VertexRegion region, ByteBuffer vertices, ByteBuffer indices) {
        return region.uploadSorted(staging, vertices, indices);
    }

    void updateIndices(VertexRegion region, int indexFirst, ByteBuffer indices) {
        region.updateIndices(staging, indexFirst, indices);
    }

    void release(VertexRegion region, int first, int vertices, int indexFirst, int indexWords) {
        if (region.release(first, vertices, indexFirst, indexWords)) {
            regions.remove(TranslucentCommands.key(region.x, region.y, region.z));
            freeSlots.push(region.slot);
            region.close();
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

    /** Gives back spare space from at most one idle region every 32 frames. */
    void tickTrim(Runnable afterTrim) {
        if (++frames % 32 != 0) {
            return;
        }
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
            afterTrim.run();
        }
    }

    /** Checks the test fault hook and clears GL errors on sampled draws; returns whether {@link #endDraw} must check errors. */
    boolean beginDraw() {
        drewAny = false;
        if (Health.breaks("WORLD") && draws == 20) {
            throw new IllegalStateException("Told to break world drawing");
        }
        boolean checked = draws < 64 || draws % 4096 == 0;
        draws++;
        if (checked) {
            GlState.clearErrors();
        }
        return checked;
    }

    void endDraw(boolean checked) {
        if (checked) {
            VertexRegion.check();
        }
    }

    /** Draws all whole-visibility groups of one non-translucent layer. Returns true if any draw ran. */
    boolean drawOpaque(int layer, int indexType, Consumer<VertexRegion> bindRegion) {
        RegionCommands<VertexRegion> list = commands[layer];
        for (int i = 0; i < list.size(); i++) {
            RegionCommands.Group<VertexRegion> group = list.get(i);
            bindRegion.accept(group.region);
            group.region.draw(group, indexType);
            drewAny = true;
        }
        return list.size() > 0;
    }

    /**
     * Draws all translucent region buckets in descending L1 distance order, interleaving fallback sections when present.
     * {@code beforeFallback} runs once when switching from regional VAO draws to a fallback draw.
     */
    boolean drawTranslucent(double x, double y, double z, ObjIntConsumer<VertexRegion> bindRegion,
                            Runnable beforeFallback, Consumer<F> drawFallback) {
        translucent.order(x, y, z);
        VertexRegion boundRegion = null;
        int boundTag = Integer.MIN_VALUE;
        boolean regionalBound = false;
        for (int i = 0; i < translucent.bucketCount(); i++) {
            TranslucentCommands.Bucket<VertexRegion, F> bucket = translucent.bucket(i);
            for (int j = 0; j < bucket.stepCount(); j++) {
                TranslucentCommands.Step<F> step = bucket.step(j);
                if (step.fallback != null) {
                    if (regionalBound) {
                        beforeFallback.run();
                        regionalBound = false;
                        boundRegion = null;
                        boundTag = Integer.MIN_VALUE;
                    }
                    drawFallback.accept(step.fallback);
                    drewAny = true;
                } else {
                    VertexRegion region = bucket.region;
                    if (region != boundRegion || step.tag != boundTag) {
                        bindRegion.accept(region, step.tag);
                        boundRegion = region;
                        boundTag = step.tag;
                    }
                    region.drawSorted(step.counts, step.offsets, step.bases, step.indexType);
                    regionalBound = true;
                    drewAny = true;
                }
            }
        }
        if (regionalBound) {
            beforeFallback.run();
        }
        return drewAny;
    }

    void close() {
        closed = true;
        regions.values().forEach(VertexRegion::close);
        regions.clear();
        freeSlots.clear();
        clearCommands();
        GL15C.glDeleteBuffers(staging);
    }

    // On GL without direct state access the game creates index buffers through GL_ELEMENT_ARRAY_BUFFER.
    // A scratch array protects both the caller's element binding and the core profile's VAO zero.
    static void withUploadArray(Runnable upload) {
        int array = GL32C.glGetInteger(GL32C.GL_VERTEX_ARRAY_BINDING);
        int vertices = GL32C.glGetInteger(GL32C.GL_ARRAY_BUFFER_BINDING);
        int temp = GL32C.glGenVertexArrays();
        if (temp == 0) throw new IllegalStateException("No vertex array for section readback");
        try {
            GL32C.glBindVertexArray(temp);
            upload.run();
        } finally {
            GL32C.glBindVertexArray(array);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, vertices);
            GL32C.glDeleteVertexArrays(temp);
            RepeatedBinds.invalidate();
        }
    }

    /**
     * One persistent sequential quad index buffer grown in place so every existing region VAO keeps pointing at the same
     * OpenGL buffer handle (from 1.21.6 on, the game's {@code AutoStorageIndexBuffer} deletes and replaces its handle on growth).
     */
    static final class QuadIndices implements AutoCloseable {
        private final int buffer;
        private int capacity;
        private int type = GL32C.GL_UNSIGNED_SHORT;

        QuadIndices() {
            buffer = GL15C.glGenBuffers();
            if (buffer == 0) {
                throw new IllegalStateException("No terrain sequential index buffer available");
            }
        }

        boolean hasStorage(int count) {
            return count <= capacity;
        }

        int type() {
            return type;
        }

        void bind(int needed) {
            GL32C.glBindBuffer(GL32C.GL_ELEMENT_ARRAY_BUFFER, buffer);
            if (needed <= capacity) {
                return;
            }
            int limit = Integer.MAX_VALUE / Integer.BYTES / 6 * 6;
            if (needed > limit) throw new IllegalArgumentException("Too many sequential indices");
            int next = Math.min(limit, (Math.max(needed, Math.max(4096 * 6, capacity * 2)) + 5) / 6 * 6);
            int quadCount = next / 6;
            boolean ints = quadCount * 4 > 65536;
            ByteBuffer data = MemoryUtil.memAlloc(next * (ints ? Integer.BYTES : Short.BYTES));
            try {
                for (int q = 0; q < quadCount; q++) {
                    int v = q * 4;
                    if (ints) {
                        data.putInt(v).putInt(v + 1).putInt(v + 2).putInt(v + 2).putInt(v + 3).putInt(v);
                    } else {
                        data.putShort((short) v).putShort((short) (v + 1)).putShort((short) (v + 2))
                                .putShort((short) (v + 2)).putShort((short) (v + 3)).putShort((short) v);
                    }
                }
                // All existing VAOs share this handle. Only publish its new type once the store exists.
                VertexRegion.check();
                GL32C.glBufferData(GL32C.GL_ELEMENT_ARRAY_BUFFER, data.flip(), GL32C.GL_STATIC_DRAW);
                VertexRegion.check();
                capacity = next;
                type = ints ? GL32C.GL_UNSIGNED_INT : GL32C.GL_UNSIGNED_SHORT;
            } finally {
                MemoryUtil.memFree(data);
            }
        }

        @Override
        public void close() {
            GL15C.glDeleteBuffers(buffer);
        }
    }
}
