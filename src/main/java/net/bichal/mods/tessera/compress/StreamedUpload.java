package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.CompressedLevel;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@code asyncUpload}: brings an atlas to the GPU without stopping the game for it, as engines do. Handing the blocks to
 * OpenGL makes the render thread copy all of them at once: tens of megabytes for a high-resolution pack. Here they go
 * into a buffer of the GPU a piece per frame — directly into a persistently mapped buffer (OpenGL 4.4, zero temporary
 * allocation and zero GL call per slice) or via {@code glBufferSubData}. Everything runs on the render thread so GL
 * context teardown on shutdown can never invalidate a mapping under a worker thread. The texture is then made from the
 * buffer, which the GPU does by itself.
 */
final class StreamedUpload {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/StreamedUpload");

    /** Less than this is not worth a buffer. */
    private static final int MIN_BYTES = 1 << 20;
    /** What one frame copies via glBufferSubData. */
    private static final int PIECE = 2 << 20;
    /** What one frame memcpys directly into a persistently mapped buffer (~0.15 ms on CPU). */
    private static final int MAPPED_PIECE = 4 << 20;
    private static final int TARGET = GL31.GL_COPY_WRITE_BUFFER; // for no more than the copy

    private final CompressedAtlas atlas;
    private final BooleanSupplier current;
    private final Consumer<CompressedAtlas> then;
    private final int bytes;
    private int buffer;
    private long mappedAddress;

    private StreamedUpload(CompressedAtlas atlas, int bytes, BooleanSupplier current, Consumer<CompressedAtlas> then) {
        this.atlas = atlas;
        this.bytes = bytes;
        this.current = current;
        this.then = then;
    }

    /**
     * Has {@code then} make a texture of {@code atlas}, now or some frames later, on the render thread. Render thread.
     *
     * @param current false once the atlas is not wanted any more: {@code then} is not called
     */
    static void start(CompressedAtlas atlas, boolean stream, BooleanSupplier current, Consumer<CompressedAtlas> then) {
        long bytes = 0;
        boolean inMemory = true;
        for (CompressedLevel level : atlas.levels()) {
            bytes += level.bytes();
            inMemory &= level.compressedBlocks() != null && level.compressedBlocks().isDirect();
        }
        if (!current.getAsBoolean()) {
            return;
        }
        if (!stream || !inMemory || bytes < MIN_BYTES || bytes > Integer.MAX_VALUE) {
            then.accept(atlas);
            return;
        }
        new StreamedUpload(atlas, (int) bytes, current, then).begin();
    }

    private void begin() {
        buffer = GL15.glGenBuffers();
        ByteBuffer mapped = bound(this::map);
        if (mapped == null) {
            GL15.glDeleteBuffers(buffer); // its storage may be immutable by now
            buffer = GL15.glGenBuffers();
            GpuCapabilities.clearGlErrors();
            bound(() -> {
                GL15.glBufferData(TARGET, bytes, GL15.GL_STREAM_DRAW);
                return null;
            });
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                release();
                then.accept(atlas);
                return;
            }
            piece(0);
            return;
        }
        mappedAddress = MemoryUtil.memAddress(mapped);
        mappedPiece(0);
    }

    /** Its memory, to be written while the GPU has it; null where the driver cannot. */
    private ByteBuffer map() {
        if (GpuCapabilities.softwareRenderer()) {
            return null;
        }
        GLCapabilities caps = GL.getCapabilities();
        if (!caps.OpenGL44 && !caps.GL_ARB_buffer_storage) {
            return null;
        }
        GpuCapabilities.clearGlErrors();
        int access = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        GL44.glBufferStorage(TARGET, bytes, access);
        if (GL11.glGetError() != GL11.GL_NO_ERROR) {
            return null;
        }
        ByteBuffer mapped = GL30.glMapBufferRange(TARGET, 0, bytes, access);
        if (mapped == null || GL11.glGetError() != GL11.GL_NO_ERROR) {
            return null;
        }
        return mapped;
    }

    /** Runs what works on the buffer that is bound, and binds the one that was before: it may be another mod's. */
    private <T> T bound(Supplier<T> work) {
        int before = GL11.glGetInteger(GL31.GL_COPY_WRITE_BUFFER); // the binding's own name has the same number
        GL15.glBindBuffer(TARGET, buffer);
        try {
            return work.get();
        } finally {
            GL15.glBindBuffer(TARGET, before);
        }
    }

    /** Copies the bytes from {@code from} to {@code to} of the chain to {@code address}. */
    private void copy(int from, int to, long address) {
        int start = 0;
        for (CompressedLevel level : atlas.levels()) {
            int first = Math.max(from, start), last = Math.min(to, start + level.bytes());
            if (first < last) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(level.compressedBlocks()) + first - start, address + first - from, last - first);
            }
            start += level.bytes();
        }
    }

    /** Render-thread slice copy directly into the persistently mapped buffer (immune to shutdown UAF). */
    private void mappedPiece(int done) {
        if (!wanted()) {
            unmapAndRelease();
            return;
        }
        int to = Math.min(bytes, done + MAPPED_PIECE);
        try {
            copy(done, to, mappedAddress + done);
        } catch (Throwable e) {
            unmapAndRelease();
            throw e;
        }
        if (to == bytes) {
            boolean kept = bound(() -> GL15.glUnmapBuffer(TARGET));
            mappedAddress = 0L;
            if (!kept) {
                LOGGER.debug("Writing {} to a mapped buffer failed; it is uploaded at once", atlas.atlasLocation());
            }
            finish(kept);
        } else {
            CompletableFuture.delayedExecutor(8, TimeUnit.MILLISECONDS)
                    .execute(() -> Minecraft.getInstance().execute(() -> Health.always(Module.COMPRESSION, () -> mappedPiece(to))));
        }
    }

    private void piece(int done) {
        if (!wanted()) {
            release();
            return;
        }
        int to = Math.min(bytes, done + PIECE);
        ByteBuffer part = MemoryUtil.memAlloc(to - done);
        boolean taken;
        try {
            copy(done, to, MemoryUtil.memAddress(part));
            taken = bound(() -> {
                GpuCapabilities.clearGlErrors();
                GL15.glBufferSubData(TARGET, done, part);
                return GL11.glGetError() == GL11.GL_NO_ERROR;
            });
        } catch (Throwable e) {
            release();
            throw e;
        } finally {
            MemoryUtil.memFree(part);
        }
        if (to == bytes || !taken) {
            finish(taken); // the driver may only find now that it has no memory: then without the buffer
        } else {
            // Not at once: the game goes on with its queue until it is empty, within the same frame.
            CompletableFuture.delayedExecutor(8, TimeUnit.MILLISECONDS)
                    .execute(() -> Minecraft.getInstance().execute(() -> Health.always(Module.COMPRESSION, () -> piece(to))));
        }
    }

    /** Whether the atlas is still to be uploaded: it may have been loaded again, or compression turned off, since. */
    private boolean wanted() {
        return current.getAsBoolean() && Health.ok(Module.COMPRESSION);
    }

    private void finish(boolean fromBuffer) {
        try {
            if (!wanted()) {
                return;
            }
            if (!fromBuffer) {
                then.accept(atlas);
                return;
            }
            List<CompressedLevel> levels = new ArrayList<>();
            long offset = 0;
            for (CompressedLevel level : atlas.levels()) {
                levels.add(new CompressedLevel(level.level(), level.width(), level.height(), null, buffer, offset, level.bytes()));
                offset += level.bytes();
            }
            then.accept(atlas.withLevels(levels));
        } finally {
            release();
        }
    }

    private void unmapAndRelease() {
        if (buffer != 0 && mappedAddress != 0L) {
            bound(() -> GL15.glUnmapBuffer(TARGET));
            mappedAddress = 0L;
        }
        release();
    }

    private void release() {
        if (buffer != 0) {
            GL15.glDeleteBuffers(buffer);
            buffer = 0;
        }
        mappedAddress = 0L;
    }
}
