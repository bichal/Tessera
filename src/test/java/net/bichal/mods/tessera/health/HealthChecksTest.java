package net.bichal.mods.tessera.health;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;

class HealthChecksTest {

    /** With the native library as in Java, whichever the tests run with: a check that fails turns off all compression. */
    @Test
    void theEncoderInUsePassesItsCheck() {
        assertNull(HealthChecks.run(Module.COMPRESSION));
    }
}
