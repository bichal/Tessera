package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.backend.AtlasKernel;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the RGBA8 mip chain for an atlas with a 2x2 box filter, for when the game's own mip levels cannot be had
 * (see {@link AtlasCompressionDriver.AssembledAtlas}). Level 0 is the input buffer itself.
 * In a direct buffer with room for the whole chain (see {@link #chainBytes}) the native bridge writes
 * the deeper levels right after it; otherwise {@link BoxFilter#buildMipChain} makes them, as
 * new heap buffers with the same texels.
 */
public final class MipChainBuilder {

    private MipChainBuilder() {
    }

    public static List<MipLevel> build(ByteBuffer baseRgba8, int baseWidth, int baseHeight, int maxLevel) {
        if (maxLevel <= 0) {
            return List.of(new MipLevel(baseWidth, baseHeight, baseRgba8));
        }

        List<MipLevel> inPlace = buildInPlace(baseRgba8, baseWidth, baseHeight, maxLevel);
        if (inPlace != null) {
            return inPlace;
        }

        byte[] basePixels = toByteArray(baseRgba8, baseWidth, baseHeight);
        List<BoxFilter.DownsampleResult> chain =
                BoxFilter.buildMipChain(basePixels, baseWidth, baseHeight, maxLevel);

        List<MipLevel> levels = new ArrayList<>(chain.size());
        for (BoxFilter.DownsampleResult level : chain) {
            levels.add(new MipLevel(level.width(), level.height(), ByteBuffer.wrap(level.pixels())));
        }
        return levels;
    }

    /** Levels of a chain down to 1x1 or {@code maxLevel}, whichever comes first, the base included. */
    private static int levelCount(int width, int height, int maxLevel) {
        int levels = 1;
        for (int level = 0; level < maxLevel && (width > 1 || height > 1); level++) {
            width = Math.max(width / 2, 1);
            height = Math.max(height / 2, 1);
            levels++;
        }
        return levels;
    }

    /** Bytes of the RGBA8 chain of an image, level after level. */
    public static long chainBytes(int width, int height, int maxLevel) {
        long bytes = 0;
        for (int level = levelCount(width, height, maxLevel); level > 0; level--) {
            bytes += (long) width * height * 4;
            width = Math.max(width / 2, 1);
            height = Math.max(height / 2, 1);
        }
        return bytes;
    }

    /** The chain in the base's own buffer, or {@code null} when it has no room or there is no bridge. */
    private static List<MipLevel> buildInPlace(ByteBuffer base, int width, int height, int maxLevel) {
        int levels = levelCount(width, height, maxLevel);
        if (!base.isDirect() || base.capacity() < chainBytes(width, height, maxLevel)
                || !AtlasKernel.buildMipChain(base, width, height, levels)) {
            return null;
        }
        return levelsOf(base, width, height, levels);
    }

    /** The levels of a whole chain in one buffer, the base first. */
    static List<MipLevel> levelsOf(ByteBuffer base, int width, int height, int levels) {
        ByteBuffer all = base.duplicate().clear();
        List<MipLevel> chain = new ArrayList<>(levels);
        int offset = 0;
        for (int level = 0; level < levels; level++) {
            int bytes = width * height * 4;
            chain.add(new MipLevel(width, height, all.slice(offset, bytes)));
            offset += bytes;
            width = Math.max(width / 2, 1);
            height = Math.max(height / 2, 1);
        }
        return chain;
    }

    private static byte[] toByteArray(ByteBuffer buffer, int width, int height) {
        ByteBuffer all = buffer.duplicate().clear();
        byte[] array = new byte[(int) Math.min(all.remaining(), (long) width * height * 4)];
        all.get(array);
        return array;
    }

    public record MipLevel(int width, int height, ByteBuffer rgba8) {
    }
}
