package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.MovingSprites.Places;
import net.bichal.mods.tessera.compress.ShaderAnimations.Placed;
import net.bichal.mods.tessera.compress.ShaderAnimations.Strip;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovingSpritesTest {

    private static Strip strip(int width, int height) {
        return new Strip(new Placed(null, 0, 0, 0), width, height, 1, new int[0], new int[0]);
    }

    @Test
    void everySpriteHasPlacesOfItsOwnOnTheGridOfTheLastMipLevel() {
        for (int seed = 0; seed < 200; seed++) {
            Random random = new Random(seed);
            int mipLevel = random.nextInt(5), grid = 1 << mipLevel;
            List<Strip> strips = new ArrayList<>();
            for (int i = 1 + random.nextInt(60); i > 0; i--) {
                strips.add(strip(random.nextInt(4) == 0 ? 8 + random.nextInt(60) : 16 << random.nextInt(3), 16 << random.nextInt(4)));
            }
            boolean[] blended = new boolean[strips.size()];
            for (int i = 0; i < blended.length; i++) {
                blended[i] = random.nextInt(3) == 0;
            }
            Places places = MovingSprites.arrange(strips, blended, mipLevel);
            assertEquals(0, places.width() % grid, "whole texels at every level");
            assertEquals(places.width(), places.height(), "what the game's RGSS needs");
            boolean[] taken = new boolean[places.width() * places.height()];
            for (int i = 0; i < strips.size(); i++) {
                assertEquals(blended[i], places.second()[i * 2] >= 0);
                for (int[] at : blended[i] ? new int[][]{places.first(), places.second()} : new int[][]{places.first()}) {
                    int x = at[i * 2], y = at[i * 2 + 1];
                    assertEquals(0, x % grid + y % grid);
                    assertTrue(x + strips.get(i).width() <= places.width() && y + strips.get(i).height() <= places.height());
                    for (int row = y; row < y + strips.get(i).height(); row++) {
                        for (int column = x; column < x + strips.get(i).width(); column++) {
                            assertFalse(taken[row * places.width() + column], "two sprites in one place, seed " + seed);
                            taken[row * places.width() + column] = true;
                        }
                    }
                }
            }
        }
    }

    /** Vanilla's: some fifty of 16x16. It is this small that makes it worth it. */
    @Test
    void theSpritesOfTheGameTakeSomeKilobytes() {
        Strip[] strips = new Strip[50];
        Arrays.fill(strips, strip(16, 16));
        Places places = MovingSprites.arrange(List.of(strips), new boolean[50], 4);
        assertTrue(places.width() * places.height() * 4 <= 72 << 10, places.width() + "x" + places.height());
    }

    /** Up to 1.21.10 NeoForge keeps every level of the atlas, whatever the size of its sprites. */
    @Test
    void aSpriteTooSmallForALevelIsTakenFromTheLastOneItHas() {
        assertEquals(3, MovingSprites.source(4, 8, 8));
        assertEquals(3, MovingSprites.source(4, 32, 8));
        assertEquals(0, MovingSprites.source(4, 1, 16));
        for (int level = 0; level <= 4; level++) {
            assertEquals(level, MovingSprites.source(level, 16, 16));
        }
    }
}
