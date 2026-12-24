package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

/**
 * BC7 on the GPU with a compute shader ({@code bc7_encode.comp}, next to this class), around the encoder of
 * {@link GpuPipeline}, {@code bc7.glsl}. On the vanilla atlases it is about as close as the CPU encoder at the same
 * preset, never moves a texel across the cutout threshold and keeps opaque texels at alpha 255. The texels go in
 * and the blocks come back through shader storage buffers, so the only GL state touched is the current
 * program and the shader storage buffer bindings, all restored before returning; no texture unit,
 * image unit or framebuffer that Minecraft tracks is used.
 *
 * <p>Large images are split into several dispatches so no single one runs long enough to trip a driver
 * watchdog (Windows resets the GPU after two seconds). {@link #begin} goes further for compression threads:
 * the texels go up band by band, at most {@link #SLICES_IN_FLIGHT} dispatches are queued, each behind a
 * fence, and the blocks of a dispatch are read back only once its fence has signalled, so the render thread
 * never blocks on the GPU and keeps drawing frames between slices.
 */
public final class ComputeBc7Encoder implements GpuBc7Encoder {

    private static final String SHADER = "bc7_encode.comp";
    private static final int LOCAL_SIZE = 64;
    /** Blocks per dispatch: a 1024x1024 region. */
    private static final int BLOCKS_PER_DISPATCH = 65536;
    /** Dispatches of one job queued on the GPU at once: one running, one ready behind it. */
    private static final int SLICES_IN_FLIGHT = 2;
    /** Of an encode that the render thread waits for: how long for a slice at a time, and for all of it. */
    private static final long STEP_WAIT_NANOS = TimeUnit.MILLISECONDS.toNanos(10), GIVE_UP_NANOS = TimeUnit.SECONDS.toNanos(30);

    private int program;
    private int uWidth, uHeight, uBlocksX, uBlockCount, uBlockOffset, uEffort;

    @Override
    public String name() {
        return "compute shader (BC7 modes 0 to 3, 5, 6, 7)";
    }

    @Override
    public ByteBuffer encode(ByteBuffer rgba8, int width, int height, int qualityPreset) {
        SlicedJob job = begin(rgba8, width, height, qualityPreset);
        if (job == null) {
            return null;
        }
        try {
            long start = System.nanoTime();
            while (!job.step(STEP_WAIT_NANOS)) {
                if (System.nanoTime() - start > GIVE_UP_NANOS) {
                    throw new IllegalStateException("the GPU did not encode an image within " + TimeUnit.NANOSECONDS.toSeconds(GIVE_UP_NANOS) + " s");
                }
            }
            return job.blocks();
        } finally {
            job.release();
        }
    }

    @Override
    public SlicedJob begin(ByteBuffer rgba8, int width, int height, int qualityPreset) {
        if (width <= 0 || height <= 0 || rgba8.remaining() < width * height * 4) {
            return null;
        }
        ensureProgram();
        return new SlicedJob(rgba8.slice(rgba8.position(), width * height * 4), width, height,
                GpuBlocks.effort(Target.BC7, qualityPreset));
    }

    /** An image encoded in slices; those the GPU has done are read back as it does the next ones. */
    final class SlicedJob implements Job {

        private final ByteBuffer texels;
        private final int width, height, blocksX, blockCount, effort;
        private final ByteBuffer out;
        /** Dispatched and not read back yet, oldest first: {fence, first block, block count}. */
        private final ArrayDeque<long[]> inFlight = new ArrayDeque<>();
        private int source, blocks;
        /** First block not dispatched yet, and texel rows already uploaded. */
        private int next, uploadedRows, back;

        SlicedJob(ByteBuffer texels, int width, int height, int effort) {
            this.texels = texels;
            this.width = width;
            this.height = height;
            this.blocksX = (width + 3) / 4;
            this.blockCount = blocksX * ((height + 3) / 4);
            this.effort = effort;
            this.out = ByteBuffer.allocateDirect(blockCount * 16).order(ByteOrder.LITTLE_ENDIAN);
            int previousGeneric = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
            source = GL15.glGenBuffers();
            blocks = GL15.glGenBuffers();
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, source);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long) width * height * 4, GL15.GL_STREAM_DRAW);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, blocks);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long) blockCount * 16, GL15.GL_STREAM_READ);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previousGeneric);
        }

        @Override
        public boolean advance() {
            return GlState.canDraw() && step(0);
        }

        /**
         * Reads back what is done and gives the GPU more; whether that was all.
         *
         * @param waitNanos how long to wait for the oldest slice
         */
        private boolean step(long waitNanos) {
            if (source == 0) {
                throw new IllegalStateException("the GPU encode was released");
            }
            GlState.clearErrors();
            Bindings before = Bindings.save();
            try {
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, blocks);
                while (!inFlight.isEmpty()) {
                    long[] slice = inFlight.peekFirst();
                    int state = GL32.glClientWaitSync(slice[0], waitNanos > 0 ? GL32.GL_SYNC_FLUSH_COMMANDS_BIT : 0, back == slice[1] ? waitNanos : 0);
                    if (state == GL32.GL_TIMEOUT_EXPIRED) {
                        break;
                    }
                    if (state == GL32.GL_WAIT_FAILED) {
                        throw new IllegalStateException("waiting on a GPU encode fence failed");
                    }
                    inFlight.removeFirst();
                    GL32.glDeleteSync(slice[0]);
                    GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, slice[1] * 16,
                            out.slice((int) slice[1] * 16, (int) slice[2] * 16));
                    back += (int) slice[2];
                }
                if (next < blockCount && inFlight.size() < SLICES_IN_FLIGHT) {
                    bindPass(width, height, blocksX, blockCount, effort, source, blocks);
                    while (next < blockCount && inFlight.size() < SLICES_IN_FLIGHT) {
                        int count = Math.min(BLOCKS_PER_DISPATCH, blockCount - next);
                        // The texel rows this slice reads that are not up yet (bands never overlap).
                        int rows = Math.min(height, ((next + count - 1) / blocksX + 1) * 4);
                        if (rows > uploadedRows) {
                            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, source);
                            GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, (long) uploadedRows * width * 4,
                                    texels.slice(uploadedRows * width * 4, (rows - uploadedRows) * width * 4));
                            uploadedRows = rows;
                        }
                        GL30.glUniform1ui(uBlockOffset, next);
                        GL43.glDispatchCompute((count + LOCAL_SIZE - 1) / LOCAL_SIZE, 1, 1);
                        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                        inFlight.addLast(new long[]{GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0), next, count});
                        next += count;
                    }
                    GL11.glFlush();
                }
                if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                    throw new IllegalStateException("GL reported an error during a GPU encode");
                }
                return next >= blockCount && inFlight.isEmpty();
            } finally {
                before.restore();
            }
        }

        @Override
        public int blocksBack() {
            return back;
        }

        @Override
        public ByteBuffer blocks() {
            return out;
        }

        @Override
        public void release() {
            for (long[] slice : inFlight) {
                GL32.glDeleteSync(slice[0]);
            }
            inFlight.clear();
            if (source != 0) {
                GL15.glDeleteBuffers(source);
                GL15.glDeleteBuffers(blocks);
                source = 0;
                blocks = 0;
            }
        }
    }

    /** The program and the storage buffers in use, each whole or a range of one, as other renderers have them. */
    private record Bindings(int program, int generic, int[] buffers, long[] starts, long[] sizes) {

        static Bindings save() {
            Bindings now = new Bindings(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING),
                    new int[2], new long[2], new long[2]);
            for (int i = 0; i < 2; i++) {
                now.buffers[i] = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, i);
                now.starts[i] = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, i);
                now.sizes[i] = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, i);
            }
            return now;
        }

        void restore() {
            for (int i = 0; i < 2; i++) {
                if (buffers[i] != 0 && sizes[i] > 0) {
                    GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, i, buffers[i], starts[i], sizes[i]);
                } else {
                    GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, i, buffers[i]);
                }
            }
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, generic);
            GL20.glUseProgram(program);
        }
    }

    /** Binds the program, its uniforms and both buffers for a run of dispatches. */
    private void bindPass(int width, int height, int blocksX, int blockCount, int effort, int source, int blocks) {
        GL20.glUseProgram(program);
        GL30.glUniform1ui(uWidth, width);
        GL30.glUniform1ui(uHeight, height);
        GL30.glUniform1ui(uBlocksX, blocksX);
        GL30.glUniform1ui(uBlockCount, blockCount);
        GL30.glUniform1ui(uEffort, effort);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, source);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, blocks);
    }

    /** Releases the program; the next encode compiles it again. Render thread. */
    public void close() {
        if (program != 0) {
            GL20.glDeleteProgram(program);
            program = 0;
        }
    }

    private void ensureProgram() {
        if (program != 0) {
            return;
        }
        String source = GpuProgram.source(SHADER)
                .replace("//#include bc7.glsl", GpuProgram.source("block.glsl") + GpuProgram.source("bc7.glsl"));
        int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException("the BC7 compute shader does not compile: " + log.strip());
        }
        int linked = GL20.glCreateProgram();
        GL20.glAttachShader(linked, shader);
        GL20.glLinkProgram(linked);
        GL20.glDeleteShader(shader);
        if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(linked);
            GL20.glDeleteProgram(linked);
            throw new IllegalStateException("the BC7 compute shader does not link: " + log.strip());
        }
        program = linked;
        uWidth = GL20.glGetUniformLocation(program, "uWidth");
        uHeight = GL20.glGetUniformLocation(program, "uHeight");
        uBlocksX = GL20.glGetUniformLocation(program, "uBlocksX");
        uBlockCount = GL20.glGetUniformLocation(program, "uBlockCount");
        uBlockOffset = GL20.glGetUniformLocation(program, "uBlockOffset");
        uEffort = GL20.glGetUniformLocation(program, "uEffort");
    }
}
