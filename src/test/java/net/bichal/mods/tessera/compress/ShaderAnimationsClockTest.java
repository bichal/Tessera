package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.AnimationReader.Timeline;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** smoothAnimations: the game says when a frame changes, the clock what is in between. */
class ShaderAnimationsClockTest {

    @Test
    void blendsTowardsTheNextFrame() {
        ShaderAnimations.Clock clock = new ShaderAnimations.Clock(new Timeline(new int[]{0, 1, 2, 1}, new int[]{4, 4, 4, 4}, 1, false));
        clock.show(0);
        for (int tick = 0; tick < 4; tick++) {
            clock.tick();
            assertEquals(0, clock.frame());
            assertEquals(1, clock.next());
            assertEquals(tick / 4.0F, clock.progress());
        }
        clock.show(1);
        clock.tick();
        assertEquals(1, clock.frame());
        assertEquals(2, clock.next());
        assertEquals(0, clock.progress());
        clock.show(2);
        clock.show(1); // the second time it is on the way back
        clock.tick();
        assertEquals(1, clock.frame());
        assertEquals(0, clock.next());
    }

    /** A picture that comes twice in a row: the game sends nothing in between, and the blend into itself is invisible. */
    @Test
    void goesOnByItself() {
        ShaderAnimations.Clock clock = new ShaderAnimations.Clock(new Timeline(new int[]{0, 0, 3}, new int[]{2, 2, 5}, 1, false));
        clock.show(0);
        int[] next = new int[4];
        for (int tick = 0; tick < 4; tick++) {
            clock.tick();
            next[tick] = clock.next();
        }
        assertEquals(List.of(0, 0, 3, 3), Arrays.stream(next).boxed().toList());
        assertEquals(0.5F, clock.progress());
    }

    /** The game stops an animation nobody sees, and goes on later: the clock is ahead, and comes back. */
    @Test
    void followsTheGame() {
        ShaderAnimations.Clock clock = new ShaderAnimations.Clock(new Timeline(new int[]{0, 1, 2}, new int[]{2, 2, 2}, 1, false));
        clock.show(0);
        for (int tick = 0; tick < 5; tick++) {
            clock.tick();
        }
        assertEquals(2, clock.frame());
        clock.show(1);
        clock.tick();
        assertEquals(1, clock.frame());
        assertEquals(0, clock.progress());
    }
}
