package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.software.ExactTransparency;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Which textures outside atlases are compressed, and what has to come back from their blocks. */
class LooseTexturesTest {

    private static final int SIZE = 128;

    @Test
    void takesEntitiesAndThePanoramaOnly() {
        assertTrue(LooseTextures.isWanted("minecraft:textures/entity/zombie/zombie.png"));
        assertTrue(LooseTextures.isWanted("somemod:textures/entity/dragon.png"));
        assertTrue(LooseTextures.isWanted("minecraft:textures/models/armor/iron_layer_1.png"));
        assertTrue(LooseTextures.isWanted("minecraft:textures/gui/title/background/panorama_3.png"));
        assertTrue(LooseTextures.isWanted("minecraft:textures/gui/title/background/panorama")); // from 1.21.6 on

        assertFalse(LooseTextures.isWanted("minecraft:textures/gui/title/background/panorama_overlay.png"));
        assertFalse(LooseTextures.isWanted("minecraft:textures/gui/container/inventory.png"));
        assertFalse(LooseTextures.isWanted("minecraft:textures/environment/sun.png"));
        assertFalse(LooseTextures.isWanted("minecraft:textures/misc/vignette.png"));
        assertFalse(LooseTextures.isWanted("minecraft:textures/font/ascii.png"));
        // Normal, specular and emissive maps of shader packs.
        assertFalse(LooseTextures.isWanted("minecraft:textures/entity/zombie/zombie_n.png"));
        assertFalse(LooseTextures.isWanted("minecraft:textures/entity/zombie/zombie_s.png"));
        assertFalse(LooseTextures.isWanted("minecraft:textures/entity/zombie/zombie_e.png"));
    }

    @Test
    void emptyTexelsStayEmptyAndTheOthersKeepTheirColour() {
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform; run the native build first");
        ByteBuffer image = entityLike(5);
        ByteBuffer blocks = LooseTextures.encodeFace(image, SIZE, SIZE, Target.BC7, 4);
        assertNotNull(blocks, "an ordinary entity texture is compressed");
        ByteBuffer decoded = TesseraRuntime.decodeBc7(blocks, SIZE, SIZE).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < SIZE * SIZE; i++) {
            if (image.getInt(i * 4) == 0) {
                assertEquals(0, decoded.getInt(i * 4), "texel " + i);
            }
        }
        assertTrue(LooseTextures.closeEnough(image, decoded, SIZE * SIZE));
    }

    @Test
    void aTextureThatWouldNotLookTheSameIsLeftAlone() {
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform; run the native build first");
        ByteBuffer image = image();
        Random random = new Random(3);
        for (int i = 0; i < SIZE * SIZE; i++) {
            image.putInt(i * 4, random.nextInt() | 0xFF000000);
        }
        assertNull(LooseTextures.encodeFace(image, SIZE, SIZE, Target.BC7, 4));
    }

    @Test
    void emptyTexelsDoNotHideAPoorResult() {
        ByteBuffer image = image(), decoded = image();
        for (int i = 0; i < SIZE * SIZE; i++) {
            image.putInt(i * 4, i < SIZE ? 0xFF808080 : 0);
            decoded.putInt(i * 4, i < SIZE ? 0xFF888888 : 0); // 8 off in three channels: 31 dB
        }
        assertFalse(LooseTextures.closeEnough(image, decoded, SIZE * SIZE));
        for (int i = 0; i < SIZE; i++) {
            decoded.putInt(i * 4, 0xFF828282); // 2 off: 43 dB
        }
        assertTrue(LooseTextures.closeEnough(image, decoded, SIZE * SIZE));
        decoded.putInt((SIZE * SIZE - 1) * 4, 0x00000001);
        assertFalse(LooseTextures.closeEnough(image, decoded, SIZE * SIZE), "an empty texel that is not");
    }

    @Test
    void mipLevelsAreJudgedAsTheyAreSeen() {
        ByteBuffer image = image(), decoded = image();
        for (int i = 0; i < SIZE * SIZE; i++) {
            image.putInt(i * 4, i % 2 == 0 ? 0xFF808080 : 0x00FFFFFF);
            decoded.putInt(i * 4, i % 2 == 0 ? 0xFF848484 : 0x00000000);
        }
        assertTrue(LooseTextures.closeAsSeen(image, decoded, SIZE * SIZE), "the colour of what cannot be seen does not matter");
        for (int i = 1; i < SIZE * SIZE; i += 2) {
            decoded.putInt(i * 4, 0x40FFFFFF);
        }
        assertFalse(LooseTextures.closeAsSeen(image, decoded, SIZE * SIZE), "that it can now be seen does");
    }

    @Test
    void invisibleColourIsNotTakenForEmpty() {
        ByteBuffer image = ByteBuffer.allocateDirect(64).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 16; i++) {
            image.putInt(i * 4, i < 8 ? 0x00FF8040 : i == 8 ? 0 : 0xFF204060); // eight invisible but coloured texels
        }
        ByteBuffer blocks = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN);
        blocks.putLong(0, 0x40L).putLong(8, -1L); // mode 6, endpoints 0 and weights at the end: nothing exact in it
        assertEquals(0, ExactTransparency.fixBc7(blocks, image, 4, 4));
        assertEquals(0x40L, blocks.getLong(0));
        assertEquals(-1L, blocks.getLong(8));
    }

    private static ByteBuffer image() {
        return ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Boxes shaded in a few tones of one colour each, on an empty background. */
    private static ByteBuffer entityLike(int seed) {
        ByteBuffer image = image();
        Random random = new Random(seed);
        for (int box = 0; box < 12; box++) {
            int x0 = random.nextInt(SIZE - 30), y0 = random.nextInt(SIZE - 30);
            int width = 5 + random.nextInt(24), height = 5 + random.nextInt(24);
            int r = 40 + random.nextInt(180), g = 40 + random.nextInt(180), b = 40 + random.nextInt(180);
            for (int y = y0; y < y0 + height; y++) {
                for (int x = x0; x < x0 + width; x++) {
                    int shade = random.nextInt(4) * 6;
                    image.putInt((y * SIZE + x) * 4, 0xFF000000 | b + shade << 16 | g + shade << 8 | r + shade);
                }
            }
        }
        return image;
    }
}
