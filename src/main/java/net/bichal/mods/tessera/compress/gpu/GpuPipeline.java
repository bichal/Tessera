package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;

/**
 * {@code everythingOnGpu}: textures are compressed where they already are. The game has uploaded an atlas; the
 * GPU encodes it, mip levels and all, checks the result and makes the compressed texture out of it, and encodes
 * and blends the frames of its animations. The CPU only issues the calls, and looks for the result in the disk cache
 * before and puts it there afterwards: it assembles and encodes nothing.
 *
 * <p>It asks for as little as it can, so that it runs wherever the game does: plain vertex and fragment shaders
 * in GLSL 1.50, integer render targets, pixel buffers and fences, all of them part of OpenGL 3.2. No compute
 * shaders, no image copies.
 *
 * <p>Work is done in slices, between frames: a slice starts once the one before the last is through, and is as
 * large as the GPU does in a few milliseconds. When anything goes wrong the pipeline turns itself off until the
 * game is restarted, and the CPU does the work as usual.
 */
public final class GpuPipeline {

    /** Something to be done in slices. Render thread, with a {@link GlState} open. */
    public interface Task {
        /**
         * Does a slice.
         *
         * @param budget how many blocks to encode at most, or work that takes as long
         * @return whether it is finished
         */
        boolean advance(int budget);

        /** It threw, or the pipeline was turned off: the work has to be done in another way. No GlState is open. */
        void failed(String why);

        /** Its last slice is done and it has been released. No GlState is open: the game's own calls work as usual. */
        void finished();

        /** Frees what it still has. */
        void release();
    }

    /** Thrown by a task that is not for the GPU, too large for one: the CPU does that one, and the pipeline goes on. */
    public static final class Unsuitable extends RuntimeException {
        public Unsuitable(String why) {
            super(why);
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/GpuPipeline");

    private static final int MIN_BUDGET = 1024, MAX_BUDGET = 1 << 20;
    /** A slice the GPU is through with this soon can be twice as large; one that takes that long, half. */
    private static final long SHORT_NANOS = 6_000_000L, LONG_NANOS = 24_000_000L;
    /** Between two looks at how the GPU is doing. */
    private static final long PAUSE_NANOS = 1_500_000L;
    /** Without the GPU finishing anything for this long, it is given up. */
    private static final long STUCK_NANOS = 60_000_000_000L;

    private static final ArrayDeque<Task> TASKS = new ArrayDeque<>();
    /** The slices the GPU has not finished: fence, and when it was issued. */
    private static final ArrayDeque<long[]> SLICES = new ArrayDeque<>();
    private static int budget = 8192;
    private static boolean pumping;
    private static int encoded, refused;

    private GpuPipeline() {
    }

    /** Whether atlases go through the pipeline. Any thread. */
    public static boolean enabled() {
        return Config.get(Config.EVERYTHING_ON_GPU) && !Config.get(Config.DISABLE_NATIVE_COMPRESSION) && !Vulkan.active();
    }

    /** Why the GPU does nothing although the settings say so, or null. */
    public static String failure() {
        Health.Failure failure = Health.failure(Config.EVERYTHING_ON_GPU);
        return failure == null || failure.module() != Module.GPU ? null : failure.why();
    }

    /** The CPU does it from now on, what is waiting included. Render thread. */
    public static void disable(String why) {
        Health.report(Module.GPU, why, null);
        while (!TASKS.isEmpty()) {
            fail(TASKS.poll(), why);
        }
    }

    private static void fail(Task task, String why) {
        try (GlState state = new GlState()) {
            task.release();
        } catch (Throwable e) {
            LOGGER.debug("releasing a failed task", e);
        }
        tell(task, why);
    }

    private static void tell(Task task, String why) {
        try {
            task.failed(why);
        } catch (Throwable e) {
            LOGGER.warn("What the GPU could not do is not done", e); // the others still have to be told
        }
    }

    /** Textures compressed by the pipeline so far, and those left alone because they came out too poor. */
    public static int encoded() {
        return encoded;
    }

    public static int refused() {
        return refused;
    }

    public static void countEncoded() {
        encoded++;
    }

    public static void countRefused() {
        refused++;
    }

    /** Whether there is nothing left to do. Render thread. */
    public static boolean idle() {
        return TASKS.isEmpty();
    }

    /** Render thread. */
    public static void submit(Task task) {
        TASKS.add(task);
        if (!pumping) {
            pumping = true;
            Thread pump = new Thread(GpuPipeline::pump, "Tessera GPU pipeline");
            pump.setDaemon(true);
            pump.start();
        }
    }

    /**
     * Has the render thread do a slice whenever it gets to its queue, which it does every frame, loading screen
     * included. All this thread does is wait.
     */
    private static void pump() {
        Minecraft game = Minecraft.getInstance();
        while (true) {
            CompletableFuture<Boolean> step = new CompletableFuture<>();
            try {
                game.execute(() -> {
                    try {
                        step.complete(step());
                    } catch (Throwable e) {
                        // Not from a task, whose errors step() deals with. Whatever it is, the pump has to hear of it.
                        LOGGER.warn("GPU pipeline", e);
                        pumping = false;
                        step.complete(false);
                        disable(String.valueOf(e.getMessage()));
                    }
                });
                if (!step.join()) {
                    return;
                }
            } catch (RuntimeException e) { // the game is closing
                return;
            }
            LockSupport.parkNanos(PAUSE_NANOS);
        }
    }

    /** One slice, if the GPU is ready for it; false when there is nothing left. */
    private static boolean step() {
        long now = System.nanoTime();
        while (!SLICES.isEmpty()) {
            long[] slice = SLICES.peek();
            int state = GL32.glClientWaitSync(slice[0], GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0L);
            if (state == GL32.GL_TIMEOUT_EXPIRED) {
                if (now - slice[1] > STUCK_NANOS) {
                    GL32.glDeleteSync(slice[0]);
                    SLICES.poll();
                    disable("the GPU did not finish a slice within a minute");
                    break;
                }
                if (SLICES.size() > 1) {
                    return true;
                }
                break;
            }
            GL32.glDeleteSync(slice[0]);
            SLICES.poll();
            long took = now - slice[1];
            if (took < SHORT_NANOS) {
                budget = Math.min(MAX_BUDGET, budget * 2);
            } else if (took > LONG_NANOS) {
                budget = Math.max(MIN_BUDGET, budget / 2);
            }
        }
        Task task = TASKS.peek();
        if (task != null && !GlState.canDraw()) {
            return true;
        }
        if (task != null) {
            String wrong = null;
            boolean finished = false, unsuitable = false;
            GlState.clearErrors();
            try (GlState state = new GlState()) {
                finished = task.advance(budget);
                int error = GL11.glGetError();
                if (error != GL11.GL_NO_ERROR) {
                    wrong = "OpenGL error 0x" + Integer.toHexString(error);
                }
                if (finished && wrong == null) {
                    task.release();
                }
            } catch (Unsuitable e) {
                unsuitable = true;
                wrong = e.getMessage();
            } catch (Throwable e) { // no memory is one of them, and must not end the game
                LOGGER.debug("GPU pipeline", e);
                wrong = String.valueOf(e.getMessage() != null ? e.getMessage() : e);
            }
            SLICES.add(new long[]{GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0), now});
            GL11.glFlush();
            if (unsuitable) {
                LOGGER.info("{}: the CPU does it.", wrong);
                fail(TASKS.poll(), wrong);
            } else if (wrong != null) {
                disable(wrong);
            } else if (finished) {
                TASKS.poll();
                try {
                    task.finished();
                } catch (Throwable e) {
                    LOGGER.warn("Using what the GPU has compressed failed", e);
                    disable(String.valueOf(e.getMessage()));
                    tell(task, String.valueOf(e.getMessage())); // it has been released
                }
            }
        }
        if (!TASKS.isEmpty()) {
            return true;
        }
        for (long[] slice : SLICES) {
            GL32.glDeleteSync(slice[0]);
        }
        SLICES.clear();
        pumping = false;
        return false;
    }
}
