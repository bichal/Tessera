package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AnimationWorkerTest {

    /** A later patch may lie over an earlier one, however many there are and whenever they are asked for. */
    @Test
    void whatIsFinishedFirstIsAppliedFirst() throws InterruptedException {
        int count = 300_000;
        int[] next = {0}, wrong = {0};
        Thread worker = new Thread(() -> {
            for (int i = 0; i < count; i++) {
                int number = i;
                AnimationWorker.handOff(() -> wrong[0] += number == next[0]++ ? 0 : 1);
            }
        });
        worker.start();
        while (worker.isAlive()) {
            AnimationWorker.applyFinished();
        }
        worker.join();
        AnimationWorker.applyFinished();
        assertEquals(count, next[0]);
        assertEquals(0, wrong[0]);
    }
}
