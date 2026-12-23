package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.gpu.GpuBlocks;
import net.bichal.mods.tessera.compress.gpu.GpuEncodeJob;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.compress.software.ExactTransparency;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * {@code compressLooseTextures}: compresses the textures that are not in any atlas, such as those of entities
 * and the title screen's panorama, some seconds after the game loads them.
 *
 * <p>Only textures nothing writes to are taken: the game's own classes for an image read from a resource pack
 * ({@link #isStatic}), never one a mod or the game draws into (skins, maps, fonts, dynamic textures), and not
 * those whose exact values matter ({@link #isWanted}). Their pixels are read back from OpenGL, not from the
 * pack, so what a mod changed while loading is kept. The read back goes through a pixel buffer and a fence:
 * the render thread never waits for it. Encoding runs in the background, or comes from the disk cache.
 *
 * <p>These textures are drawn in every way there is, some adding their colour whatever the alpha. So every
 * channel of every texel counts here: nothing is bled, texels that are exactly 0 stay exactly 0, and a texture
 * that would come out worse than {@link #MIN_PSNR} stays as it is. Those with mip levels ({@link EntityMipmaps}) keep them.
 *
 * <p>Render thread only, but for the encodes.
 */
public final class LooseTextures {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/LooseTextures");
    /** What the F3 overlay and the VRAM budget file these under. */
    private static final String STATS_KEY = "textures outside atlases";

    /** Textures smaller than this are not worth it: 64 KB, that would take 16. */
    private static final int MIN_TEXELS = 128 * 128;
    /** Ticks a texture has to have been around, untouched by a reload, before it is taken. */
    private static final int SETTLE_TICKS = 100;
    private static final int SWEEP_TICKS = 20;
    /** Longest wait for the atlas upload that ends a reload: a mod may lay out an atlas and never upload it. */
    private static final int RELOAD_TICKS = 1200;
    /** Textures being read back or encoded at once. */
    private static final int MAX_JOBS = 2;
    /** Over every channel of every texel that is not empty. */
    private static final double MIN_PSNR = 38.0;
    /** For the mip levels after the first, which have more detail per block and are seen from afar; see {@link #closeAsSeen}. */
    private static final double MIN_MIP_PSNR = 28.0;

    /** A texture {@link #sweep} found: its GL name, since when it has that one, and what became of it. */
    private static final class Seen {
        final boolean wanted;
        int glId, since, lastSweep;
        boolean handled;
        long savedBytes, residentBytes;

        Seen(boolean wanted) {
            this.wanted = wanted;
        }

        void loadedAs(int newGlId) {
            glId = newGlId;
            since = tick;
            handled = false;
            savedBytes = residentBytes = 0;
        }
    }

    private static final Map<AbstractTexture, Seen> SEEN = new IdentityHashMap<>();
    private static final ArrayDeque<Candidate> QUEUE = new ArrayDeque<>();
    private static final List<Job> JOBS = new ArrayList<>();
    /** Textures the GPU has been given (everythingOnGpu). */
    private static int onGpu;
    private static int tick;
    private static int generation;
    private static int refused;
    /** Set while the game prepares new atlases, that is, since a reload began (any thread). */
    private static volatile boolean reloading;
    /** The tick that was noticed, or -1. */
    private static int reloadingSince = -1;

    private LooseTextures() {
    }

    /** @param key what the game knows the texture by */
    private record Candidate(Object key, AbstractTexture texture, Seen seen) {

        /** Its GL name, or 0 once the game has released it or loaded another in its place. */
        int glId() {
            boolean loaded = TesseraCompat.loadedTextures(Minecraft.getInstance().getTextureManager()).get(key) == texture;
            return loaded ? glIdOf(texture) : 0; // asking a released one for its name would create a new one
        }
    }

    /**
     * An atlas is being laid out, on some background thread: a reload has begun. The game loads its other
     * textures again before it uploads that atlas, some into the same GL texture, so what was read back until
     * now must not be uploaded any more.
     */
    public static void reloadStarted() {
        reloading = true;
    }

    /** An atlas is about to be uploaded: every other texture has been loaded again. */
    public static void invalidate() {
        reloading = false;
        reloadingSince = -1;
        generation++;
        SEEN.clear();
        QUEUE.clear();
        refused = 0;
        updateStats();
    }

    private static void updateStats() {
        long saved = 0, resident = 0;
        for (Seen seen : SEEN.values()) {
            saved += seen.savedBytes;
            resident += seen.residentBytes;
        }
        if (resident == 0) {
            DebugOverlay.resetAtlas(STATS_KEY);
            VramBudgetEngine.recordResident(STATS_KEY, -1);
        } else {
            DebugOverlay.recordCompression(STATS_KEY, saved, resident);
            VramBudgetEngine.recordResident(STATS_KEY, resident);
        }
    }

    /** Once per client tick. */
    public static void tick() {
        tick++;
        if (Vulkan.active() || JOBS.isEmpty() && !Config.get(Config.COMPRESS_LOOSE_TEXTURES)) {
            return;
        }
        if (reloading) {
            if (reloadingSince < 0) {
                reloadingSince = tick;
                generation++;
            } else if (tick - reloadingSince > RELOAD_TICKS) {
                reloading = false;
                reloadingSince = -1;
            }
        }
        for (Iterator<Job> jobs = JOBS.iterator(); jobs.hasNext(); ) {
            Job job = jobs.next();
            boolean done;
            try {
                done = job.advance();
            } catch (RuntimeException e) {
                Health.fail(Module.LOOSE_TEXTURES, "a texture could not be compressed", e);
                done = true;
            }
            if (done) {
                job.release();
                jobs.remove();
            }
        }
        if (reloading || !Config.get(Config.COMPRESS_LOOSE_TEXTURES)
                || !TesseraRuntime.isNativeActive() && !GpuPipeline.enabled()) {
            return;
        }
        if (tick % SWEEP_TICKS == 0) {
            sweep();
        }
        if (JOBS.size() < MAX_JOBS && onGpu < MAX_JOBS && !QUEUE.isEmpty()) {
            start(QUEUE.poll());
        }
    }

    /** Whether every texture known so far has been dealt with (self-test). */
    public static boolean idle() {
        return JOBS.isEmpty() && onGpu == 0 && QUEUE.isEmpty() && !SEEN.isEmpty()
                && SEEN.values().stream().allMatch(seen -> seen.handled || !seen.wanted);
    }

    /** Textures compressed now (self-test). */
    public static int compressed() {
        return (int) SEEN.values().stream().filter(seen -> seen.residentBytes > 0).count();
    }

    /** Textures left as they were because they would not have looked the same (self-test). */
    public static int refused() {
        return refused;
    }

    /** Looks for textures loaded since the last time, and queues those that have been around long enough. */
    private static void sweep() {
        for (Map.Entry<?, AbstractTexture> entry
                : TesseraCompat.loadedTextures(Minecraft.getInstance().getTextureManager()).entrySet()) {
            AbstractTexture texture = entry.getValue();
            if (texture == null || !isStatic(texture)) {
                continue;
            }
            String name = String.valueOf(entry.getKey());
            Seen seen = SEEN.computeIfAbsent(texture, key -> new Seen(isWanted(name)));
            seen.lastSweep = tick;
            if (!seen.wanted) {
                continue;
            }
            int glId = glIdOf(texture);
            if (glId == 0 || glId != seen.glId) {
                seen.loadedAs(glId);
            } else if (!seen.handled && tick - seen.since >= SETTLE_TICKS) {
                seen.handled = true;
                QUEUE.add(new Candidate(entry.getKey(), texture, seen));
            }
        }
        // The game releases textures it no longer needs.
        if (SEEN.values().removeIf(seen -> seen.lastSweep != tick)) {
            updateStats();
        }
    }

    /** 0 while the game has not loaded it (or it is not an OpenGL texture). */
    private static int glIdOf(AbstractTexture texture) {
        try {
            return Math.max(0, TesseraCompat.glId(texture));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---- which textures ----

    /** The game's classes for one image of a resource pack, uploaded once. Not their subclasses: mods' own. */
    private static final List<Class<?>> STATIC_CLASSES = java.util.stream.Stream.<Supplier<Class<?>>>of(
            () -> SimpleTexture.class,
            //? <1.21.10 {
            () -> net.minecraft.client.renderer.texture.PreloadedTexture.class // up to 1.21.3
            //?} else
            /*() -> net.minecraft.client.renderer.texture.CubeMapTexture.class // from 1.21.6*/
    ).<Class<?>>mapMulti((type, out) -> {
        try {
            out.accept(type.get());
        } catch (LinkageError absent) {
            // not in the version running: each build serves several
        }
    }).toList();

    static boolean isStatic(AbstractTexture texture) {
        return STATIC_CLASSES.contains(texture.getClass());
    }

    /** The panorama from 1.21.6 on: its six sides in one texture. */
    private static boolean isCubeMap(AbstractTexture texture) {
        //? >=1.21.10 {
        /*return texture.getClass() != SimpleTexture.class; // the other static class
        *///?} else
        return false;
    }

    /**
     * Whether a texture's use can take the small differences of a compressed one. Not the GUI (flat colours and
     * one-texel lines), the sky and overlays (drawn by adding or multiplying, where a near-black shows), nor
     * the normal and specular maps shader packs read values from. The panorama is a picture.
     */
    static boolean isWanted(String location) {
        String path = location.substring(location.indexOf(':') + 1);
        if (path.startsWith("textures/gui/title/background/panorama")) {
            return !path.contains("overlay");
        }
        if (!path.startsWith("textures/entity/") && !path.startsWith("textures/models/")) {
            return false;
        }
        String file = path.endsWith(".png") ? path.substring(0, path.length() - 4) : path;
        return !file.endsWith("_n") && !file.endsWith("_s") && !file.endsWith("_e");
    }

    /** The format for these textures here: with alpha, 4x4 blocks and 8 bits per texel. */
    private static Target target() {
        return Target.BC7.gpuSupported() ? Target.BC7 : Target.ASTC_4X4.gpuSupported() ? Target.ASTC_4X4 : null;
    }

    // ---- one texture ----

    private static void start(Candidate candidate) {
        Target target = target();
        int glId = candidate.glId();
        if (target == null || glId == 0 || glId != candidate.seen().glId) {
            return;
        }
        boolean cube = isCubeMap(candidate.texture());
        Binding binding = new Binding(glId, cube);
        try {
            int width = binding.level(0, GL11.GL_TEXTURE_WIDTH), height = binding.level(0, GL11.GL_TEXTURE_HEIGHT);
            if (width <= 0 || height <= 0 || (long) width * height < MIN_TEXELS) {
                return;
            }
            int levels = binding.levels();
            if (levels > 1 && !EntityMipmaps.has(candidate.texture(), glId)) {
                return; // of another mod, which may use them in any way
            }
            if (binding.level(0, GL11.GL_TEXTURE_INTERNAL_FORMAT) == target.glFormat()) {
                recordCompressed(candidate.seen(), target, width, height, cube ? 6 : 1, levels); // before an atlas changed alone
            } else if (binding.isPlainRgba() && GpuPipeline.enabled()) {
                onGpu++;
                GpuPipeline.submit(new GpuTask(candidate, glId, cube, width, height, levels, target));
            } else if (binding.isPlainRgba()) {
                JOBS.add(new Job(candidate, glId, cube, width, height, levels, target));
            }
        } finally {
            binding.restore();
        }
    }

    private static void recordCompressed(Seen seen, Target target, int width, int height, int faces, int levels) {
        long plain = 0;
        seen.residentBytes = 0;
        for (int level = 0; level < levels; level++) {
            seen.residentBytes += target.levelBytes(size(width, level), size(height, level)) * faces;
            plain += 4L * size(width, level) * size(height, level) * faces;
        }
        seen.savedBytes = plain - seen.residentBytes;
        updateStats();
    }

    /** A texture bound to be looked at or written, and what was bound before. */
    private static final class Binding {
        private final int glId;
        private final boolean cube;
        private final int previousCube;

        Binding(int glId, boolean cube) {
            this.glId = glId;
            this.cube = cube;
            this.previousCube = cube ? GL11.glGetInteger(GL13.GL_TEXTURE_BINDING_CUBE_MAP) : 0;
            if (cube) {
                GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, glId);
            } else {
                TesseraCompat.bindTexture(glId);
            }
        }

        int face(int face) {
            return cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : GL11.GL_TEXTURE_2D;
        }

        int level(int level, int what) {
            return GL11.glGetTexLevelParameteri(face(0), level, what);
        }

        /** How many mip levels it has, the first included; 0 when they are not each half of the one before, or a cube map's. */
        int levels() {
            int levels = 1;
            for (int width; (width = level(levels, GL11.GL_TEXTURE_WIDTH)) != 0; levels++) {
                if (cube || width != size(level(0, GL11.GL_TEXTURE_WIDTH), levels)
                        || level(levels, GL11.GL_TEXTURE_HEIGHT) != size(level(0, GL11.GL_TEXTURE_HEIGHT), levels)) {
                    return 0;
                }
            }
            return levels;
        }

        /** 8 bits per channel, mip levels that can be compressed as well, and storage that can be specified again. */
        boolean isPlainRgba() {
            int format = level(0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            var caps = GL.getCapabilities();
            boolean immutable = (caps.OpenGL42 || caps.GL_ARB_texture_storage) && GL11.glGetTexParameteri(
                    cube ? GL13.GL_TEXTURE_CUBE_MAP : GL11.GL_TEXTURE_2D, GL42.GL_TEXTURE_IMMUTABLE_FORMAT) != 0;
            return (format == GL11.GL_RGBA8 || format == GL11.GL_RGBA) && !immutable
                    && levels() > 0;
        }

        void restore() {
            if (cube) {
                GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, previousCube);
            }
        }
    }

    /** One texture on its way: read back, encoded in the background, uploaded. */
    private static final class Job {
        final String name;
        private final Candidate candidate;
        private final int glId, faces, width, height, levels;
        private final boolean cube;
        private final Target target;
        private final int startedIn = generation;
        private int buffer;
        private long fence;
        private CompletableFuture<List<ByteBuffer>> encoded;

        /** Asks for the pixels; the texture is bound. */
        Job(Candidate candidate, int glId, boolean cube, int width, int height, int levels, Target target) {
            this.name = String.valueOf(candidate.key());
            this.candidate = candidate;
            this.glId = glId;
            this.cube = cube;
            this.faces = cube ? 6 : 1;
            this.width = width;
            this.height = height;
            this.levels = levels;
            this.target = target;

            int[] pack = {GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_ALIGNMENT};
            int[] before = new int[pack.length];
            for (int i = 0; i < pack.length; i++) {
                before[i] = GL11.glGetInteger(pack[i]);
                GL11.glPixelStorei(pack[i], pack[i] == GL11.GL_PACK_ALIGNMENT ? 4 : 0);
            }
            int previous = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
            buffer = GL15.glGenBuffers();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, texels(width, height, levels) * 4 * faces, GL15.GL_STREAM_READ);
            for (int level = 1; level < levels; level++) { // of the one face there is then
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels(width, height, level) * 4);
            }
            for (int face = 0; face < faces; face++) {
                GL11.glGetTexImage(cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : GL11.GL_TEXTURE_2D, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) faceBytes() * face);
            }
            fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, previous);
            for (int i = 0; i < pack.length; i++) {
                GL11.glPixelStorei(pack[i], before[i]);
            }
        }

        private int faceBytes() {
            return width * height * 4;
        }

        /** Takes the next step if it is ready; true when there is nothing left to do. */
        boolean advance() {
            if (startedIn != generation) {
                candidate.seen().handled = false; // looked at again, should the reload not touch it
                return true;
            }
            if (encoded == null) {
                int state = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0L);
                if (state == GL32.GL_TIMEOUT_EXPIRED) {
                    return false;
                }
                ByteBuffer pixels = state == GL32.GL_WAIT_FAILED ? null : read();
                if (pixels == null) {
                    return true;
                }
                release();
                encoded = CompletableFuture.supplyAsync(() -> encode(name, pixels, width, height, faces, levels, target),
                        TesseraCompat.backgroundExecutor());
                return false;
            }
            if (!encoded.isDone()) {
                return false;
            }
            List<ByteBuffer> blocks;
            try {
                blocks = encoded.join();
            } catch (RuntimeException e) {
                Health.fail(Module.LOOSE_TEXTURES, "a texture could not be encoded", e);
                return true;
            }
            if (blocks == null) {
                refused++;
            } else {
                upload(blocks);
            }
            return true;
        }

        /**
         * The pixels, which the GPU has finished writing: about a millisecond for 1024x1024. Copied here and not
         * in the background, where the game closing could take the mapping away under the copy.
         */
        private ByteBuffer read() {
            int previous = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            ByteBuffer mapped = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, texels(width, height, levels) * 4 * faces,
                    GL30.GL_MAP_READ_BIT);
            ByteBuffer pixels = null;
            if (mapped != null) {
                pixels = ByteBuffer.allocateDirect(mapped.remaining()).order(ByteOrder.LITTLE_ENDIAN);
                pixels.put(mapped).flip();
                if (!GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER)) {
                    pixels = null; // the driver lost its contents meanwhile
                }
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, previous);
            return pixels;
        }

        private void upload(List<ByteBuffer> blocks) {
            LooseTextures.replace(candidate, glId, cube, width, height, levels, target, name, (face, level) ->
                    GL13.glCompressedTexImage2D(face(cube, face), level, target.glFormat(), size(width, level), size(height, level), 0,
                            blocks.get(face + level)));
        }

        /** Deletes the buffer and the fence, if it still has them. */
        void release() {
            if (buffer != 0) {
                GL15.glDeleteBuffers(buffer);
                buffer = 0;
            }
            if (fence != 0L) {
                GL32.glDeleteSync(fence);
                fence = 0L;
            }
        }
    }

    private static int face(boolean cube, int face) {
        return cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : GL11.GL_TEXTURE_2D;
    }

    private static int size(int size, int level) {
        return Math.max(1, size >> level);
    }

    /** Texels in the first {@code levels} levels. */
    private static long texels(int width, int height, int levels) {
        long texels = 0;
        for (int level = 0; level < levels; level++) {
            texels += (long) size(width, level) * size(height, level);
        }
        return texels;
    }

    private interface Specify {
        void accept(int face, int level);
    }

    /** Makes the texture a compressed one, if it is still the one that was read. {@code specify} gives each image its blocks. */
    private static void replace(Candidate candidate, int glId, boolean cube, int width, int height, int levels, Target target, String name,
                                Specify specify) {
        if (candidate.glId() != glId) {
            return; // released or loaded again meanwhile
        }
        Binding binding = new Binding(glId, cube);
        try {
            if (binding.level(0, GL11.GL_TEXTURE_WIDTH) != width || binding.level(0, GL11.GL_TEXTURE_HEIGHT) != height
                    || !binding.isPlainRgba() || binding.levels() != levels) {
                return;
            }
            TesseraCompat.resetUnpackState();
            for (int face = 0; face < (cube ? 6 : 1); face++) {
                for (int level = 0; level < levels; level++) {
                    specify.accept(face, level);
                }
            }
            if (binding.level(0, GL13.GL_TEXTURE_COMPRESSED) == GL11.GL_FALSE) {
                LOGGER.warn("The driver did not take {} for {}", target, name);
                return;
            }
        } finally {
            binding.restore();
        }
        recordCompressed(candidate.seen(), target, width, height, cube ? 6 : 1, levels);
        LOGGER.debug("Compressed {} ({}x{}{}) to {}", name, width, height, cube ? ", 6 faces" : "", target);
    }

    /** everythingOnGpu: one texture, encoded and checked by the GPU from the texture itself. */
    private static final class GpuTask implements GpuPipeline.Task {
        private final Candidate candidate;
        private final String name;
        private final int glId, faces, width, height, levels;
        private final boolean cube;
        private final Target target;
        private final int startedIn = generation;
        /** A face of a cube map cannot be read like a texture: each has a copy of its own meanwhile. */
        private final int[] copies = new int[6];
        private final GpuEncodeJob[] jobs;
        private boolean good;
        private boolean counted = true;

        GpuTask(Candidate candidate, int glId, boolean cube, int width, int height, int levels, Target target) {
            this.candidate = candidate;
            this.name = String.valueOf(candidate.key());
            this.glId = glId;
            this.cube = cube;
            this.faces = cube ? 6 : 1;
            this.width = width;
            this.height = height;
            this.levels = levels;
            this.target = target;
            this.jobs = new GpuEncodeJob[faces];
        }

        private boolean current() {
            if (startedIn != generation) {
                candidate.seen().handled = false; // looked at again, should the reload not touch it
                return false;
            }
            return candidate.glId() == glId;
        }

        @Override
        public boolean advance(int budget) {
            if (!current()) {
                return true;
            }
            for (int face = 0; face < faces; face++) {
                if (jobs[face] == null) {
                    int source = cube ? copies[face] = GpuBlocks.copyOfFace(glId, face, width, height) : glId;
                    jobs[face] = new GpuEncodeJob(source, width, height, levels, target, true,
                            GpuBlocks.effort(target, Config.get(Config.COMPRESSION_QUALITY)), MIN_PSNR, MIN_MIP_PSNR);
                }
                if (!jobs[face].drawn()) {
                    jobs[face].draw(budget);
                    return false;
                }
            }
            for (GpuEncodeJob job : jobs) {
                switch (job.verdict()) {
                    case RUNNING -> {
                        return false;
                    }
                    case POOR -> {
                        refused++;
                        return true;
                    }
                    case BROKEN -> throw new IllegalStateException("this GPU does not encode " + target + " right (" + name + ": "
                            + job.detail() + ")");
                    case GOOD -> {
                    }
                }
            }
            good = true;
            return true;
        }

        @Override
        public void finished() {
            if (good && current()) {
                LooseTextures.replace(candidate, glId, cube, width, height, levels, target, name, (face, level) -> {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffers[face]);
                    GL13.glCompressedTexImage2D(face(cube, face), level, target.glFormat(), size(width, level), size(height, level), 0,
                            jobs[face].bytes(level), jobs[face].offset(level));
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                });
                GpuPipeline.countEncoded();
            }
            GL15.glDeleteBuffers(buffers);
            done();
        }

        private final int[] buffers = new int[6];

        @Override
        public void failed(String why) {
            candidate.seen().handled = false; // the CPU takes it the next time
            GL15.glDeleteBuffers(buffers);
            done();
        }

        private void done() {
            if (counted) {
                counted = false;
                onGpu--;
            }
        }

        @Override
        public void release() {
            for (int face = 0; face < faces; face++) {
                if (jobs[face] != null) {
                    if (good) {
                        buffers[face] = jobs[face].takeBuffer();
                    }
                    jobs[face].release();
                }
            }
            if (cube) {
                GL11.glDeleteTextures(copies);
            }
        }
    }

    // ---- encoding (any thread) ----

    /** The blocks of every face, or of every level of a texture that has some, or {@code null} when one of them would not look right. */
    private static List<ByteBuffer> encode(String name, ByteBuffer pixels, int width, int height, int faces, int levels, Target target) {
        int quality = Config.get(Config.COMPRESSION_QUALITY);
        String key = AtlasKernel.digest(List.of(pixels)) + "-" + width + "x" + height + (levels > 1 ? "x" + levels : "") + "-loose" + AtlasCache.CHAIN_KEY
                + "q" + quality + CACHE_VERSION;
        AtlasCache cache = AtlasCompressionDriver.cache();
        List<ByteBuffer> blocks = read(cache, key, width, height, faces, levels, target, quality);
        if (blocks != null) {
            return blocks;
        }
        int images = faces + levels - 1; // one or the other is 1
        blocks = new ArrayList<>(images);
        for (int image = 0, at = 0; image < images; image++) {
            int level = levels > 1 ? image : 0, w = size(width, level), h = size(height, level), bytes = w * h * 4;
            ByteBuffer rgba = pixels.slice(at, bytes).order(ByteOrder.LITTLE_ENDIAN);
            at += bytes;
            ByteBuffer encoded = level == 0 ? encodeFace(rgba, w, h, target, quality) : encodeMip(rgba, w, h, target, quality);
            if (encoded == null) {
                LOGGER.debug("{} stays as it is: {} would not keep it close enough (mip level {})", name, target, level);
                return null;
            }
            blocks.add(encoded);
        }
        try {
            List<AtlasCache.ChainLevel> chain = new ArrayList<>(images);
            for (int image = 0; image < images; image++) {
                int level = levels > 1 ? image : 0;
                chain.add(new AtlasCache.ChainLevel(size(width, level), size(height, level), blocks.get(image).duplicate()));
            }
            cache.writeChain(key, target.cacheFormat(), quality, chain);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("{} not kept in the disk cache", name, e);
        }
        return blocks;
    }

    /** Bump whenever the same pixels would give other blocks. */
    private static final String CACHE_VERSION = "v1";

    private static List<ByteBuffer> read(AtlasCache cache, String key, int width, int height, int faces, int levels, Target target,
                                         int quality) {
        try {
            List<AtlasCache.ChainLevel> chain = cache.readChain(key, target.cacheFormat(), quality).orElse(null);
            if (chain == null || chain.size() != faces + levels - 1) {
                return null;
            }
            List<ByteBuffer> blocks = new ArrayList<>(chain.size());
            for (AtlasCache.ChainLevel image : chain) {
                int level = levels > 1 ? blocks.size() : 0, w = size(width, level), h = size(height, level);
                if (image.width() != w || image.height() != h || image.blocks().remaining() != target.levelBytes(w, h)) {
                    return null;
                }
                blocks.add(image.blocks());
            }
            return blocks;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** One image encoded as it is, or {@code null} when it does not decode close enough (see the class). */
    static ByteBuffer encodeFace(ByteBuffer rgba, int width, int height, Target target, int quality) {
        ByteBuffer blocks = blocks(rgba, width, height, target, quality);
        if (blocks == null) {
            return null;
        }
        if (target == Target.BC7) {
            ExactTransparency.fixBc7(blocks, rgba, width, height);
        }
        ByteBuffer decoded = decode(blocks, width, height, target);
        return decoded != null && closeEnough(rgba, decoded, width * height) ? blocks : null;
    }

    /** A mip level after the first: only the shaders of {@link EntityMipmaps} read those, and they weigh a colour by its alpha. */
    static ByteBuffer encodeMip(ByteBuffer rgba, int width, int height, Target target, int quality) {
        ByteBuffer blocks = blocks(rgba, width, height, target, quality);
        ByteBuffer decoded = blocks == null ? null : decode(blocks, width, height, target);
        return decoded != null && closeAsSeen(rgba, decoded, width * height) ? blocks : null;
    }

    private static ByteBuffer blocks(ByteBuffer rgba, int width, int height, Target target, int quality) {
        return target == Target.BC7
                ? TesseraRuntime.backend().compressBc7(rgba, width, height, quality)
                : TesseraRuntime.backend().compressAstc(rgba, width, height, target.blockWidth(), target.blockHeight(), quality, true);
    }

    private static ByteBuffer decode(ByteBuffer blocks, int width, int height, Target target) {
        return target == Target.BC7 ? TesseraRuntime.decodeBc7(blocks, width, height)
                : TesseraRuntime.decodeAstc(blocks, width, height, target.blockWidth(), target.blockHeight());
    }

    /** Whether alpha, and colours as far as they can be seen, reach {@link #MIN_MIP_PSNR}. */
    static boolean closeAsSeen(ByteBuffer rgba, ByteBuffer decoded, int texels) {
        double squared = 0;
        int seen = 0;
        for (int i = 0; i < texels; i++) {
            int a = rgba.getInt(i * 4), b = decoded.getInt(i * 4), alpha = a >>> 24, off = alpha - (b >>> 24);
            if (alpha == 0 && off == 0) {
                continue;
            }
            seen++;
            squared += off * off;
            for (int shift = 0; shift < 24; shift += 8) {
                double d = ((a >>> shift & 0xFF) - (b >>> shift & 0xFF)) * alpha / 255.0;
                squared += d * d;
            }
        }
        return squared == 0 || 10 * Math.log10(255.0 * 255.0 * seen * 4 / squared) >= MIN_MIP_PSNR;
    }

    /**
     * Empty texels (0) decode as 0, and the others together reach {@link #MIN_PSNR}. The empty ones do not
     * count there: most of an entity's texture may be empty, which would hide how the rest came out.
     */
    static boolean closeEnough(ByteBuffer rgba, ByteBuffer decoded, int texels) {
        long squared = 0;
        int filled = 0;
        for (int i = 0; i < texels; i++) {
            int a = rgba.getInt(i * 4), b = decoded.getInt(i * 4);
            if (a == 0) {
                if (b != 0) {
                    return false;
                }
                continue;
            }
            filled++;
            for (int shift = 0; shift < 32; shift += 8) {
                int d = (a >>> shift & 0xFF) - (b >>> shift & 0xFF);
                squared += d * d;
            }
        }
        return squared == 0 || 10 * Math.log10(255.0 * 255.0 * filled * 4 / squared) >= MIN_PSNR;
    }
}
