//? if >=1.21.10 {
/*package net.bichal.mods.tessera.atlas;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
//? if >=1.21.11 {
/^import net.bichal.mods.tessera.mixin.TextureAtlasSpriteAccessor;
import net.minecraft.resources.Identifier;
^///?} else {
import net.minecraft.resources.ResourceLocation;
//?}
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/^* An atlas put together without the native library: its mip levels are the sprites' own, not made again from the base. ^/
class AtlasPixelsTest {

    private static final int WIDTH = 64, HEIGHT = 32, LEVELS = 2;

    private final Random random = new Random(3);
    private final List<SpriteContents> open = new ArrayList<>();

    @AfterEach
    void close() {
        open.forEach(SpriteContents::close);
    }

    /^* Noise at every level, so that no level can be told from another. ^/
    private TextureAtlasSprite sprite(int x, int y, int width, int height, int padding, int levels) {
        NativeImage[] images = new NativeImage[levels + 1];
        for (int level = 0; level <= levels; level++) {
            images[level] = new NativeImage(width >> level, height >> level, false);
            long texels = GameSprites.texels(images[level]);
            for (int i = 0; i < (width >> level) * (height >> level); i++) {
                MemoryUtil.memPutInt(texels + i * 4L, random.nextInt());
            }
        }
        SpriteContents contents = new SpriteContents(/^? if >=1.21.11 {^//^Identifier^//^?} else {^/ ResourceLocation /^?}^/.withDefaultNamespace("noise"),
                new FrameSize(width, height), images[0]);
        contents.byMipLevel = images;
        open.add(contents);
        return new Placed(contents, x, y, padding);
    }

    /^* In the game the mixin does what the interface says. ^/
    private static final class Placed extends TextureAtlasSprite /^? if >=1.21.11 {^//^implements TextureAtlasSpriteAccessor ^//^?}^/{

        private final int padding;

        Placed(SpriteContents contents, int x, int y, int padding) {
            super(contents.name(), contents, WIDTH, HEIGHT, x, y/^? if >=1.21.11 {^//^, padding^//^?}^/);
            this.padding = padding;
        }

        public int tessera$padding() {
            return padding;
        }
    }

    private TextureAtlasSprite[] sprites(int levels) {
        return new TextureAtlasSprite[]{sprite(0, 0, 16, 16, 4, LEVELS), sprite(32, 0, 8, 16, 0, levels), sprite(40, 16, 16, 8, 4, LEVELS)};
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        return bytes;
    }

    @Test
    void theLevelsAreTheSpritesOwn() {
        TextureAtlasSprite[] sprites = sprites(LEVELS);
        AtlasPixels atlas = AtlasPixels.assembleInJava(sprites, WIDTH, HEIGHT, LEVELS);
        assertEquals(LEVELS + 1, atlas.levels());
        List<MipChainBuilder.MipLevel> chain = atlas.chain(WIDTH, HEIGHT, LEVELS);
        for (int level = 0; level <= LEVELS; level++) {
            ByteBuffer pixels = chain.get(level).rgba8();
            for (TextureAtlasSprite sprite : sprites) {
                NativeImage image = sprite.contents().byMipLevel[level];
                int padding = GameSprites.padding(sprite) >> level;
                // The middle of it and every corner of the ring around it.
                for (int y : new int[]{0, padding, padding + image.getHeight() / 2, 2 * padding + image.getHeight() - 1}) {
                    for (int x : new int[]{0, padding, padding + image.getWidth() / 2, 2 * padding + image.getWidth() - 1}) {
                        int expected = GameSprites.abgr(image, Math.clamp(x - padding, 0, image.getWidth() - 1), Math.clamp(y - padding, 0, image.getHeight() - 1));
                        int at = ((sprite.getY() >> level) + y) * (WIDTH >> level) + (sprite.getX() >> level) + x;
                        assertEquals(Integer.toHexString(expected), Integer.toHexString(Integer.reverseBytes(pixels.getInt(at * 4))),
                                "level " + level + " at " + x + ", " + y);
                    }
                }
            }
        }
    }

    @Test
    void theNativeLibraryPutsTheSameTogether() {
        assumeTrue(AtlasKernel.available());
        TextureAtlasSprite[] sprites = sprites(LEVELS);
        List<MipChainBuilder.MipLevel> chain = AtlasPixels.assembleInJava(sprites, WIDTH, HEIGHT, LEVELS).chain(WIDTH, HEIGHT, LEVELS);
        for (int level = 0; level <= LEVELS; level++) {
            ByteBuffer pixels = ByteBuffer.allocateDirect((WIDTH >> level) * (HEIGHT >> level) * 4);
            assertTrue(AtlasKernel.assemble(GameSprites.nativeSprites(sprites, null, level), pixels, WIDTH >> level, HEIGHT >> level));
            assertArrayEquals(bytes(pixels), bytes(chain.get(level).rgba8()), "level " + level);
        }
    }

    /^* As with the native library: then all are made from the base. ^/
    @Test
    void aSpriteWithoutALevelLeavesTheBaseAlone() {
        assertEquals(1, AtlasPixels.assembleInJava(sprites(LEVELS - 1), WIDTH, HEIGHT, LEVELS).levels());
    }

    /^* The name of a cached atlas: a filter for the mip levels changes nothing in the base. ^/
    @Test
    void theDigestFollowsTheLevels() {
        TextureAtlasSprite[] sprites = sprites(LEVELS);
        String before = Fingerprint.inJava(sprites, WIDTH, HEIGHT, LEVELS).digest();
        assertEquals(before, Fingerprint.inJava(sprites, WIDTH, HEIGHT, LEVELS).digest());
        long texels = GameSprites.texels(sprites[1].contents().byMipLevel[LEVELS]);
        MemoryUtil.memPutInt(texels, ~MemoryUtil.memGetInt(texels));
        assertNotEquals(before, Fingerprint.inJava(sprites, WIDTH, HEIGHT, LEVELS).digest());
    }
}
*///?}
