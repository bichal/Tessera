package net.bichal.mods.tessera.compress;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The one background thread animations use, and what it has finished for the render thread: it precodes frames, encodes new
 * keyframes at the atlas's quality and patches the smallest mip levels. One thread, so that patches apply in order; started
 * when work arrives, and gone after some time without any.
 */
final class AnimationWorker {

    private static final int IDLE_SECONDS = 30;
    private static final ExecutorService THREAD = thread();

    /** In the order it was finished: a later patch may lie over an earlier one. */
    private static final ConcurrentLinkedQueue<Runnable> FINISHED = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger ENCODING = new AtomicInteger();

    private AnimationWorker() {
    }

    private static ExecutorService thread() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, IDLE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), work -> {
            Thread thread = new Thread(work, "Tessera animation worker");
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    static void run(Runnable work) {
        THREAD.execute(work);
    }

    /** {@link #run} of what encodes frames that are shown already, in better quality or before they are needed. */
    static void encode(Runnable work) {
        ENCODING.incrementAndGet();
        run(() -> {
            try {
                work.run();
            } finally {
                ENCODING.decrementAndGet();
            }
        });
    }

    /** How much of that is left (self-test). */
    static int encoding() {
        return ENCODING.get();
    }

    /** Queues work for the render thread, which does it before it draws the next frame of an animation. */
    static void handOff(Runnable work) {
        FINISHED.add(work);
    }

    /** Render thread: does what has been handed off. */
    static void applyFinished() {
        for (Runnable work; (work = FINISHED.poll()) != null; ) {
            work.run();
        }
    }
}
