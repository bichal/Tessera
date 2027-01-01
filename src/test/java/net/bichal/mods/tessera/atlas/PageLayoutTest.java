//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class PageLayoutTest {
    private static void verify(List<PageLayout.Image> images, int side, int mip) {
        var result = PageLayout.pack(images, side, mip);
        var reversed = new ArrayList<>(images);
        Collections.reverse(reversed);
        assertEquals(result, PageLayout.pack(reversed, side, mip));
        assertEquals(images.size(), result.places().size());
        int step = 1 << mip;
        var occupied = new BitSet();
        for (var place : result.places()) {
            var sprite = place.image();
            assertEquals(sprite.live(), place.page() == 0);
            assertTrue(place.x() + sprite.width() <= side);
            assertTrue(place.y() + sprite.height() <= (sprite.live() ? side - 16 : side));
            assertEquals(0, (place.x() | place.y()) & (step - 1));
            int stride = side / step;
            for (int y = 0; y < sprite.height(); y += step) {
                int start = (place.page() * stride + (place.y() + y) / step) * stride + place.x() / step;
                int end = start + (sprite.width() + step - 1) / step;
                int next = occupied.nextSetBit(start);
                assertTrue(next < 0 || next >= end);
                occupied.set(start, end);
            }
        }
        System.out.printf("%d sprites on %d static layers plus live page%n", images.size(), result.layers());
    }

    @Test
    void pagesNeverSplitSprites() {
        var images = new ArrayList<PageLayout.Image>();
        for (int i = 0; i < 200; i++) {
            images.add(new PageLayout.Image("sprite" + i, 128, 128, false));
        }
        images.add(new PageLayout.Image("water", 70, 88, true));
        verify(images, 512, 1);
    }

    @Test
    void pageExhaustionFailsInsteadOfShrinking() {
        var image = new PageLayout.Image("live", 512, 512, true);
        assertThrows(IllegalStateException.class, () -> PageLayout.pack(List.of(image), 512, 4));
    }

    @Test
    void rewritesOnce() {
        String input = "#version 150\nuniform sampler2D Sampler0; void main(){vec4 t=texture(Sampler0,uv);}";
        String output = PageShader.rewrite(input);
        assertTrue(output.contains("tp_texture(Sampler0,uv)"));
        assertEquals(output, PageShader.rewrite(output));
    }

    // Pass the Holder lines from one failed fit, one per sprite.
    @Test
    @EnabledIfEnvironmentVariable(named = "TESSERA_HOLDERS", matches = ".+")
    void replay() throws Exception {
        var pattern = Pattern.compile("name=(.*?), frameCount=(\\d+), height=(\\d+), width=(\\d+)");
        var images = new ArrayList<PageLayout.Image>();
        for (var line : Files.readAllLines(Path.of(System.getenv("TESSERA_HOLDERS")))) {
            var match = pattern.matcher(line);
            assertTrue(match.find());
            images.add(new PageLayout.Image(match.group(1), Integer.parseInt(match.group(4)),
                    Integer.parseInt(match.group(3)), Integer.parseInt(match.group(2)) > 1));
        }
        verify(images, 8192, 1);
    }
}
//?}
