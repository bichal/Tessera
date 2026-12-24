package net.bichal.mods.tessera.compress.gpu;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the render thread makes for an encode that nobody waits for any more. */
class GpuDispatchWaitTest {

    private final List<Runnable> renderThread = new ArrayList<>();
    private final List<String> released = new ArrayList<>();

    @Test
    void whatComesInTimeIsForWhoWaits() {
        assertEquals("job", GpuDispatch.waitFor(CompletableFuture.completedFuture("job"), renderThread::add, released::add));
        assertTrue(renderThread.isEmpty());
    }

    @Test
    void whatComesTooLateIsReleasedOnTheRenderThread() {
        CompletableFuture<String> job = new CompletableFuture<>();
        Thread.currentThread().interrupt();
        assertNull(GpuDispatch.waitFor(job, renderThread::add, released::add));
        assertTrue(Thread.interrupted(), "whoever interrupted it still has to find out");

        job.complete("job");
        assertTrue(released.isEmpty());
        renderThread.forEach(Runnable::run);
        assertEquals(List.of("job"), released);
    }

    @Test
    void aStepThatFailedHasNothingToRelease() {
        assertNull(GpuDispatch.waitFor(CompletableFuture.<String>failedFuture(new IllegalStateException()), renderThread::add, released::add));
        renderThread.forEach(Runnable::run);
        assertTrue(released.isEmpty());
    }
}
