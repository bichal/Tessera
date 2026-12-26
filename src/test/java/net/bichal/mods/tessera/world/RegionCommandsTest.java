package net.bichal.mods.tessera.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegionCommandsTest {

    @Test
    void interleavedSectionsKeepTheirOrderAcrossGrowthAndRebuild() {
        Object a = new Object(), b = new Object();
        RegionCommands<Object> commands = new RegionCommands<>();
        for (int i = 0; i < 512; i++) {
            commands.add(a, 4 * i, 6 * (i + 1));
            if (i == 0) {
                commands.add(b, 200, 120000);
            }
        }
        assertEquals(2, commands.size());
        assertSame(a, commands.get(0).region);
        assertSame(b, commands.get(1).region);
        assertEquals(120000, commands.get(1).counts.get(0));
        for (int pass = 0; pass < 2; pass++) {
            var group = commands.get(0);
            assertTrue(group.counts.isDirect() && group.bases.isDirect());
            assertEquals(512, group.counts.remaining());
            assertEquals(512, group.bases.remaining());
            for (int i = 0; i < 512; i++) {
                assertEquals(4 * i, group.bases.get(i));
                assertEquals(6 * (i + 1), group.counts.get(i));
            }
        }
        var reused = commands.get(0).bases;
        commands.clear();
        assertEquals(0, commands.size());
        commands.add(b, 80, 12);
        assertSame(b, commands.get(0).region);
        assertSame(reused, commands.get(0).bases);
        assertEquals(1, reused.remaining());
        assertEquals(80, reused.get(0));
    }

    @Test
    void slottedRegionsGrowAndReuseAcrossClears() {
        Object a = new Object(), b = new Object();
        RegionCommands<Object> commands = new RegionCommands<>();
        for (int i = 0; i < 64; i++) {
            commands.add(a, 40, i * 4, i * 6 + 6);
            commands.add(b, 2, i * 8, 12);
        }
        assertEquals(2, commands.size());
        assertSame(a, commands.get(0).region);
        assertSame(b, commands.get(1).region);
        assertEquals(64, commands.get(0).counts.remaining());
        assertEquals(64, commands.get(1).bases.remaining());
        for (int i = 0; i < 64; i++) {
            assertEquals(i * 4, commands.get(0).bases.get(i));
            assertEquals(i * 6 + 6, commands.get(0).counts.get(i));
            assertEquals(i * 8, commands.get(1).bases.get(i));
            assertEquals(12, commands.get(1).counts.get(i));
        }
        commands.clear();
        assertEquals(0, commands.size());
        // Reuse slot 40 for a different region after clear.
        commands.add(b, 40, 100, 18);
        assertEquals(1, commands.size());
        assertSame(b, commands.get(0).region);
        assertEquals(1, commands.get(0).counts.remaining());
        assertEquals(18, commands.get(0).counts.get(0));
        assertEquals(100, commands.get(0).bases.get(0));
    }
}
