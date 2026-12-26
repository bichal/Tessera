package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UploadRelayTest {

    @Test
    void theTextureGrowsToAPowerOfTwoAndNeverShrinks() {
        assertEquals(256, UploadRelay.size(4, 0));
        assertEquals(256, UploadRelay.size(256, 256));
        assertEquals(512, UploadRelay.size(260, 256));
        assertEquals(1024, UploadRelay.size(16, 1024));
    }
}
