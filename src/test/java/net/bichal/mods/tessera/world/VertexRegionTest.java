package net.bichal.mods.tessera.world;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class VertexRegionTest {

    @Test
    void capsGrowthInBytesAndDeclinesOversizedRegions() {
        int limit = Integer.MAX_VALUE / 32;
        assertEquals(4096, VertexRegion.growth(0, 4, 32));
        assertEquals(6144, VertexRegion.growth(4096, 4100, 32));
        assertEquals(limit, VertexRegion.growth(limit - 7, limit - 3, 32));
        assertEquals(0, VertexRegion.growth(limit, limit + 1, 32));
    }

    @Test
    void repeatedEntriesStillHaveOneNullIndexOffsetPerDraw() {
        var offsets = VertexRegion.offsets(513);
        assertTrue(offsets.remaining() >= 513);
        for (int i = 0; i < 513; i++) {
            assertEquals(0L, offsets.get(i));
        }
    }

    @Test
    void negativeOriginsUseTheLowerRegionAndOnlyPositionsMove() {
        int x = -16, y = -128, z = 144;
        VertexRegion region = new VertexRegion(x, y, z, null);
        assertEquals(-128, region.x);
        assertEquals(-128, region.y);
        assertEquals(128, region.z);
        ByteBuffer mesh = ByteBuffer.allocateDirect(144).order(ByteOrder.nativeOrder());
        for (int i = 0; i < mesh.capacity(); i++) {
            mesh.put(i, (byte) (i * 37));
        }
        mesh.position(8).limit(136);
        for (int i = 8; i < 136; i += 32) {
            mesh.putFloat(i, 15.96875f).putFloat(i + 4, -0.5f).putFloat(i + 8, 16.0f);
        }
        ByteBuffer before = ByteBuffer.allocate(144).put(mesh.duplicate().clear()).flip();
        VertexRegion.translate(mesh, 32, x & VertexRegion.MASK, y & VertexRegion.MASK, z & VertexRegion.MASK);
        assertEquals(8, mesh.position());
        assertEquals(136, mesh.limit());
        for (int i = 8; i < 136; i += 32) {
            assertEquals(127.96875f, mesh.getFloat(i));
            assertEquals(-0.5f, mesh.getFloat(i + 4));
            assertEquals(32.0f, mesh.getFloat(i + 8));
        }
        VertexRegion.translate(mesh, 32, -112, 0, -16);
        assertEquals(before, mesh.clear());
    }
}
