package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver.CompressedAtlas;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver.CompressedLevel;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL;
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

/**
 * {@code asyncUpload}: brings an atlas to the GPU without stopping the game for it, as engines do. Handing the blocks to
 * OpenGL makes the render thread copy all of them at once: tens of megabytes for a high-resolution pack. Here they go
 * into a buffer of the GPU first, written by a background thread where the driver can keep it mapped (OpenGL 4.4), or a
 * piece per frame. The texture is then made from the buffer, which the GPU does by itself.
 */
final class StreamedUpload {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/StreamedUpload");

    /** Less than this is not worth a buffer. */
    private static final int MIN_BYTES = 1 << 20;
    /** What one frame copies when it has to. */
    private static final int PIECE = 2 << 20;
    private static final int TARGET = GL31.GL_COPY_WRITE_BUFFER; // nothing of the game's is bound there

    private final CompressedAtlas atlas;
    private final BooleanSupplier current;
    private final Consumer<CompressedAtlas> then;
    private final int bytes;
    private int buffer;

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
        GLCapabilities caps = GL.getCapabilities();
        buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(TARGET, buffer);
        ByteBuffer mapped = null;
        if (caps.OpenGL44 || caps.GL_ARB_buffer_storage) {
            int access = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
            GL44.glBufferStorage(TARGET, bytes, access);
            mapped = GL30.glMapBufferRange(TARGET, 0, bytes, access);
        }
        if (mapped == null) {
            GL15.glDeleteBuffers(buffer); // its storage may be immutable by now
            buffer = GL15.glGenBuffers();
            GL15.glBindBuffer(TARGET, buffer);
            GL15.glBufferData(TARGET, bytes, GL15.GL_STREAM_DRAW);
        }
        GL15.glBindBuffer(TARGET, 0);
        if (mapped == null) {
            piece(0);
            return;
        }
        long address = MemoryUtil.memAddress(mapped);
        CompletableFuture.runAsync(() -> copy(0, bytes, address), TesseraCompat.backgroundExecutor())
                .whenComplete((done, failure) -> Minecraft.getInstance().execute(() -> Health.guard(Module.COMPRESSION, () -> {
                    GL15.glBindBuffer(TARGET, buffer);
                    boolean kept = GL15.glUnmapBuffer(TARGET);
                    GL15.glBindBuffer(TARGET, 0);
                    if (failure != null || !kept) {
                        LOGGER.debug("Writing {} to a mapped buffer failed; it is uploaded at once", atlas.atlasLocation(), failure);
                        finish(false);
                    } else {
                        finish(true);
                    }
                })));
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

    private void piece(int done) {
        if (!current.getAsBoolean()) {
            release();
            return;
        }
        int to = Math.min(bytes, done + PIECE);
        ByteBuffer part = MemoryUtil.memAlloc(to - done);
        try {
            copy(done, to, MemoryUtil.memAddress(part));
            GL15.glBindBuffer(TARGET, buffer);
            GL15.glBufferSubData(TARGET, done, part);
            GL15.glBindBuffer(TARGET, 0);
        } finally {
            MemoryUtil.memFree(part);
        }
        if (to == bytes) {
            finish(true);
        } else {
            // Not at once: the game goes on with its queue until it is empty, within the same frame.
            CompletableFuture.delayedExecutor(8, TimeUnit.MILLISECONDS)
                    .execute(() -> Minecraft.getInstance().execute(() -> Health.guard(Module.COMPRESSION, () -> piece(to))));
        }
    }

    private void finish(boolean fromBuffer) {
        try {
            if (!current.getAsBoolean()) {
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
            then.accept(new CompressedAtlas(atlas.atlasLocation(), atlas.target(), levels, atlas.requestedMaxLevel(),
                    atlas.retainedRgba(), atlas.encoding()));
        } finally {
            release();
        }
    }

    private void release() {
        GL15.glDeleteBuffers(buffer);
        buffer = 0;
    }
}
