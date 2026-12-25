package net.bichal.mods.tessera.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DebugOverlayTest {
    @Test
    void poolOverheadDoesNotTurnCompressionOff() {
        int mb = 1 << 20;
        try {
            DebugOverlay.recordCompression("blocks", 3L * mb, mb);
            DebugOverlay.recordCompression("pool", -4L * mb, 4L * mb);
            assertTrue(DebugOverlay.summaryLines().stream().anyMatch(line -> line.contains("ENABLED")));
            assertTrue(DebugOverlay.breakdownLines().stream().anyMatch(line -> line.contains("pool")));
            DebugOverlay.resetAtlas("pool");
            assertFalse(DebugOverlay.breakdownLines().stream().anyMatch(line -> line.contains("pool")));
            assertEquals(3L * mb, DebugOverlay.bytesSavedByBC7);
        } finally {
            DebugOverlay.resetAtlas("pool");
            DebugOverlay.resetAtlas("blocks");
        }
    }
}
