//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.mixin.NativeImageAccessor;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.Stitcher;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class SpriteDeduplicationTest {
    private final List<SpriteContents> sprites = new ArrayList<>();

    @AfterEach
    void release() {
        sprites.forEach(SpriteContents::close);
    }

    private SpriteContents sprite(String name, int color) {
        NativeImage image = new NativeImage(16, 16, true);
        image.setPixelRGBA(0, 0, color);
        SpriteContents sprite = new SpriteContents(ResourceLocation.parse(name), new FrameSize(16, 16),
                image, ResourceMetadata.EMPTY);
        sprites.add(sprite);
        return sprite;
    }

    // A plain JUnit runtime has no Mixin accessor.
    private static ByteBuffer read(NativeImage image) {
        if ((Object) image instanceof NativeImageAccessor) {
            return CompactStitcher.pixels(image);
        }
        ByteBuffer data = ByteBuffer.allocate(image.getWidth() * image.getHeight() * 4);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                data.putInt(image.getPixelRGBA(x, y));
            }
        }
        return data.flip();
    }

    private Stitcher<SpriteContents> pack(int minimum, Predicate<ResourceLocation> material) {
        var original = new Stitcher<SpriteContents>(512, 512, 2);
        sprites.forEach(original::registerSprite);
        original.stitch();
        return CompactStitcher.pack("test", original, sprites, 2, 512, minimum, minimum,
                SpriteDeduplicationTest::read, material);
    }

    @Test
    void differentNamesShareOnePositionAndSurviveRepeatedGathering() {
        var first = sprite("one:block/copper", -1);
        var second = sprite("two:item/ingot", -1);
        var third = sprite("three:other", -1);
        var packed = assertInstanceOf(CompactStitcher.class, pack(0, id -> false));
        assertEquals(2, packed.layout().aliases().size());
        assertEquals(16, packed.getWidth());
        assertEquals(16, packed.getHeight());
        for (int pass = 0; pass < 2; pass++) {
            var positions = new IdentityHashMap<SpriteContents, String>();
            packed.gatherSprites((sprite, x, y) -> assertNull(positions.put(sprite, x + "," + y)));
            assertEquals(Set.of(first, second, third), positions.keySet());
            assertEquals(1, positions.values().stream().distinct().count());
        }
        second.byMipLevel[0].setPixelRGBA(1, 1, -1);
        assertFalse(CompactStitcher.identical(first, second, 2, SpriteDeduplicationTest::read));
    }

    @Test
    void differingMipsAndTransparentColoursStaySeparate() {
        var first = sprite("a:first", 1);
        var second = sprite("b:second", 1);
        first.increaseMipLevel(2);
        second.increaseMipLevel(2);
        second.byMipLevel[2].setPixelRGBA(1, 1, -1);
        assertFalse(pack(0, id -> false) instanceof CompactStitcher);
        second.byMipLevel[2].setPixelRGBA(1, 1, first.byMipLevel[2].getPixelRGBA(1, 1));
        second.byMipLevel[0].setPixelRGBA(0, 0, 2);
        assertFalse(pack(0, id -> false) instanceof CompactStitcher);
    }

    @Test
    void skipsMaterialsCustomContentsAndNoSavings() {
        sprite("a:first", -1);
        sprite("b:second", -1);
        assertFalse(pack(0, id -> id.getNamespace().equals("b")) instanceof CompactStitcher);
        assertFalse(pack(0, id -> id.getNamespace().equals("a")) instanceof CompactStitcher);
        assertFalse(pack(64, id -> false) instanceof CompactStitcher);
        sprites.remove(1).close();
        var custom = new SpriteContents(ResourceLocation.parse("b:ticking"), new FrameSize(16, 16),
                new NativeImage(16, 16, true), ResourceMetadata.EMPTY) {};
        custom.byMipLevel[0].setPixelRGBA(0, 0, -1);
        sprites.add(custom);
        assertFalse(pack(0, id -> false) instanceof CompactStitcher);
    }

    @Test
    void countsOnlyResidentMipLevelsAndRoundsPartialBlocks() {
        var layout = new SpriteDeduplication(32768, 32768, 32768, 16384, Set.of());
        assertEquals(2147483648L, layout.saved(null, 0, 0));
        assertEquals(715128832L, layout.saved(Target.BC7, 0, 4));
        assertEquals(134217728L, layout.saved(Target.BC7, 1, 1));
        var edge = new SpriteDeduplication(9, 7, 8, 7, Set.of());
        assertEquals(16, edge.saved(Target.BC1, 0, 0));
        assertEquals(0, edge.saved(Target.ASTC_6X6, 0, 0));
    }
}
//?}
