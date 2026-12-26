//? <1.21.10 {
package net.bichal.mods.tessera.world;

import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RegionSectionTest {

    private static final class Section implements RegionSection {
        private final int index;
        private BlockPos origin = BlockPos.ZERO;
        private Object mesh = new Object();

        Section(int index) { this.index = index; }
        @Override public int tessera$index() { return index; }
        @Override public BlockPos tessera$origin() { return origin; }
        @Override public VertexBuffer tessera$buffer(RenderType layer) { throw new AssertionError(); }
        @Override public Object tessera$compiledMesh() { return mesh; }
        @Override public boolean tessera$isEmpty(RenderType layer) { throw new AssertionError(); }
    }

    @Test
    void lateResortsCloseOnceWithoutTouchingTheBuffer() {
        Section section = new Section(0);
        RegionUpload build = new RegionUpload(null, section);
        RegionUpload.Resort first = new RegionUpload.Resort(build, section.mesh);
        assertFalse(first.stale());
        first.cancel();
        discarded(first);

        RegionUpload.Resort second = new RegionUpload.Resort(build, section.mesh);
        section.origin = new BlockPos(-128, 0, 16);
        discarded(second);
        section.origin = BlockPos.ZERO;

        RegionUpload next = new RegionUpload(null, section);
        next.replacing(section.mesh);
        // New vertices, but the other layers have not all finished uploading yet.
        RegionUpload.Resort between = new RegionUpload.Resort(next, section.mesh);
        discarded(between);
        section.mesh = new Object();
        discarded(second);
        discarded(between);
        assertFalse(new RegionUpload.Resort(next, section.mesh).stale());
    }

    private static void discarded(RegionUpload.Resort sort) {
        AtomicInteger closes = new AtomicInteger();
        sort.upload(() -> fail("sent stale indices to the game"), null, 0, closes::incrementAndGet, null);
        assertEquals(1, closes.get());
    }

    @Test
    void onlyTheCurrentViewOwnsItsSlots() {
        Section old = new Section(0), current = new Section(0), portal = new Section(0);
        Section[] view = {current};
        assertEquals(0, current.tessera$indexIn(view));
        assertEquals(-1, old.tessera$indexIn(view));
        assertEquals(-1, portal.tessera$indexIn(view));
        assertEquals(-1, new Section(-1).tessera$indexIn(view));
        assertEquals(-1, new Section(Integer.MAX_VALUE).tessera$indexIn(view));
        assertEquals(-1, current.tessera$indexIn(new Section[0]));
    }
}
//?}
