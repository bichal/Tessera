package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.atlas.AtlasFit.Plan;
import net.bichal.mods.tessera.atlas.AtlasFit.Sprite;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasFitTest {

    private static final int NO_LIMIT = Integer.MAX_VALUE;

    private static List<Sprite> of(int count, int size) {
        List<Sprite> sprites = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            sprites.add(sprite(size));
        }
        return sprites;
    }

    private static Sprite sprite(int size) {
        return new Sprite(size, size, (long) size * size, true);
    }

    /** Without gaps; {@code largest} is what the GPU takes. */
    private static Plan plan(List<Sprite> sprites, int limit, long most, long largest) {
        return AtlasFit.plan(sprites, 4, true, limit, most, 1, (widths, heights, level) -> {
            long texels = 0;
            for (int i = 0; i < widths.length; i++) {
                assertTrue(((widths[i] | heights[i]) & (1 << level) - 1) == 0, "costs the atlas a mip level");
                texels += (long) widths[i] * heights[i];
            }
            return texels > largest ? -1 : texels;
        });
    }

    @Test
    void anOddSizeGrowsByWhatTheMipLevelsNeed() {
        List<Sprite> sprites = of(100, 16);
        sprites.add(sprite(17));
        sprites.add(sprite(24));
        Plan plan = plan(sprites, NO_LIMIT, Long.MAX_VALUE, Long.MAX_VALUE);
        assertEquals(4, plan.mipLevel());
        assertEquals(0, plan.change()[0]);
        assertEquals(16, plan.change()[100]);
        assertEquals(2, plan.change()[101]);
    }

    /** One that is too large to grow: the others would only take room. */
    @Test
    void allOrNone() {
        List<Sprite> sprites = of(100, 16);
        sprites.add(sprite(17));
        sprites.add(sprite(1025));
        Plan plan = plan(sprites, NO_LIMIT, Long.MAX_VALUE, Long.MAX_VALUE);
        assertEquals(0, plan.mipLevel());
        assertEquals(0, plan.change()[100]);
    }

    /** A pack of nothing but odd sizes would become a hundred times as large: it gets fewer levels, or none. */
    @Test
    void growthIsBounded() {
        Plan plan = plan(of(2000, 17), NO_LIMIT, Long.MAX_VALUE, Long.MAX_VALUE);
        assertEquals(0, plan.mipLevel());
        assertEquals(0, plan.change()[0]);
        assertEquals(1, plan(of(1100, 17), NO_LIMIT, Long.MAX_VALUE, Long.MAX_VALUE).mipLevel());
    }

    @Test
    void theLimitCostsNoMipLevels() {
        List<Sprite> sprites = of(10, 512);
        sprites.add(sprite(48)); // an odd multiple of 16
        sprites.add(new Sprite(512, 512, 512 * 512, false));
        Plan plan = plan(sprites, 16, Long.MAX_VALUE, Long.MAX_VALUE);
        assertEquals(4, plan.mipLevel());
        assertEquals(-5, plan.change()[0]);
        assertEquals(0, plan.change()[10]);
        assertEquals(0, plan.change()[11], "not a block or an item");
    }

    @Test
    void theLimitFallsUntilTheAtlasFits() {
        // 1000 of 512x512 take 262 million texels, and a third more with their mip levels.
        assertEquals(NO_LIMIT, plan(of(1000, 512), NO_LIMIT, 350L << 20, Long.MAX_VALUE).limit());
        assertEquals(256, plan(of(1000, 512), NO_LIMIT, 300L << 20, Long.MAX_VALUE).limit());
        assertEquals(128, plan(of(1000, 512), NO_LIMIT, 64L << 20, Long.MAX_VALUE).limit());
        assertEquals(256, plan(of(1000, 512), NO_LIMIT, Long.MAX_VALUE, 200_000_000).limit(), "for the GPU");
        Plan never = plan(of(1000, 512), NO_LIMIT, 1, Long.MAX_VALUE);
        assertEquals(16, never.limit());
        assertFalse(never.fits());
    }

    /** Where there is only room without them, the mip levels are not worth a crash. */
    @Test
    void enlargingNeverMakesAnAtlasTooLarge() {
        List<Sprite> sprites = of(100, 16);
        sprites.add(sprite(17));
        Plan plan = plan(sprites, NO_LIMIT, Long.MAX_VALUE, 30_000);
        assertTrue(plan.fits());
        assertEquals(0, plan.mipLevel());
    }
}
