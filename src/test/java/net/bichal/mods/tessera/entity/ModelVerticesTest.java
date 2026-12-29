//? >=1.21 {
package net.bichal.mods.tessera.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ModelVerticesTest {

    /** Any number there is, in steps: also those larger than one, the infinite ones and those that are none. */
    @Test
    void aNormalIsTheOneOfTheGame() {
        long bits = Integer.MIN_VALUE;
        for (; bits <= Integer.MAX_VALUE; bits += 251) {
            float n = Float.intBitsToFloat((int) bits);
            int game = (int) ((n < -1.0F ? -1.0F : Math.min(n, 1.0F)) * 127.0F) & 255; // Mth.clamp, which 26.4 does not have
            if (game != ModelVertices.pack(n)) {
                assertEquals(game, ModelVertices.pack(n), () -> "of " + n);
            }
        }
    }
}
//?}
