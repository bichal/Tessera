package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.atlas.MipChainBuilder.MipLevel;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** CPU compression for atlases whose base image exceeds the capacity of one Java buffer. */
public final class TiledAtlasEncoder {
    private TiledAtlasEncoder() {}

    public static boolean required(int width, int height) {
        return (long) width * height * 4 > Integer.MAX_VALUE;
    }

    // Full-width strips end on a compression block boundary even at the deepest mip.
    static int stripHeight(int width, int blockHeight, int maxLevel) {
        int alignment = Math.multiplyExact(blockHeight, 1 << maxLevel);
        int rows = (64 * 1024 * 1024) / 4 / width;
        return Math.max(1, rows / alignment) * alignment;
    }

    /** Reads sprites synchronously while their images are open. Null leaves the original GL texture intact. */
    public static CompressedAtlas encode(String name, Target target, TextureAtlasSprite[] sprites,
                                         int width, int height, int maxLevel, int retainFrom) {
        return process(name, target, sprites, width, height, maxLevel, retainFrom, null);
    }

    private static CompressedAtlas process(String name, Target target, TextureAtlasSprite[] sprites,
                                           int width, int height, int maxLevel, int retainFrom,
                                           CompressedAtlas cached) {
        if (maxLevel < 0 || maxLevel > 15 || (Math.min(width, height) >> maxLevel) == 0
                || target.levelBytes(width, height) > Integer.MAX_VALUE
                || (height & ((1 << maxLevel) - 1)) != 0
                || (retainFrom <= maxLevel && required(width >> retainFrom, height >> retainFrom))) {
            return null;
        }
        int rows = stripHeight(width, target.blockHeight(), maxLevel);
        if (MipChainBuilder.chainBytes(width, rows, maxLevel) > Integer.MAX_VALUE) {
            return null;
        }
        boolean ownMips = true;
        List<CompressedLevel> levels = new ArrayList<>();
        Map<Integer, MipLevel> retained = new HashMap<>();
        for (int level = 0; level <= maxLevel; level++) {
            int w = width >> level;
            int h = height >> level;
            ownMips = ownMips && GameSprites.haveLevel(sprites, level);
            if (!ownMips && level == 0) {
                return null;
            }
            if (cached == null) {
                ByteBuffer output = ByteBuffer.allocateDirect(Math.toIntExact(target.levelBytes(w, h)));
                levels.add(new CompressedLevel(level, w, h, output));
            }
            if (level >= retainFrom) {
                ByteBuffer rgba = ByteBuffer.allocate(Math.toIntExact(4L * w * h)).order(ByteOrder.LITTLE_ENDIAN);
                retained.put(level, new MipLevel(w, h, rgba));
            }
        }
        Encoding encoding = Encoding.current(target);
        int quality = encoding.quality();
        boolean reusable = true;
        for (int top = 0; top < height; top += rows) {
            int count = Math.min(rows, height - top);
            int last = ownMips ? maxLevel : 0;
            byte[] pixels = new byte[Math.toIntExact(MipChainBuilder.chainBytes(width, count, last))];
            int offset = 0;
            for (int level = 0; level <= last; level++) {
                int w = width >> level;
                int h = count >> level;
                IntBuffer destination = ByteBuffer.wrap(pixels, offset, w * h * 4).slice()
                        .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
                copyRows(sprites, level, top >> level, w, h, destination);
                offset += w * h * 4;
            }
            try (AtlasPixels strip = new AtlasPixels(ByteBuffer.wrap(pixels), last + 1, 0L)) {
                List<MipLevel> images = strip.chain(width, count, maxLevel);
                for (int level = 0; level <= maxLevel; level++) {
                    MipLevel image = images.get(level);
                    if (level >= retainFrom) {
                        retained.get(level).rgba8().put(image.rgba8().duplicate());
                    }
                    if (cached != null) {
                        continue;
                    }
                    var encoded = CompressionPipeline.encode(name, image.rgba8(), image.width(), image.height(),
                            target, quality, false);
                    if (encoded == null || encoded.blocks().remaining()
                            != target.levelBytes(image.width(), image.height())) {
                        return null;
                    }
                    reusable &= encoding.takes(encoded.encoder());
                    levels.get(level).compressedBlocks().put(encoded.blocks().duplicate());
                }
            }
        }
        for (CompressedLevel level : levels) {
            if (level.compressedBlocks().hasRemaining()) {
                return null;
            }
            level.compressedBlocks().flip();
        }
        retained.values().forEach(image -> image.rgba8().flip());
        if (cached != null) {
            return cached.withRetained(Map.copyOf(retained));
        }
        return new CompressedAtlas(name, target, levels, maxLevel, Map.copyOf(retained), reusable ? encoding : null);
    }

    /** Recreate only the mutable deep levels. Never assemble the base image on a cache hit. */
    public static CompressedAtlas restore(CompressedAtlas stored, TextureAtlasSprite[] sprites, int from) {
        int last = stored.requestedMaxLevel();
        if (from > last) {
            return stored;
        }
        // Encoding uses a generated chain if even one original mip is unavailable.
        for (int level = 0; level <= last; level++) {
            if (!GameSprites.haveLevel(sprites, level)) {
                CompressedLevel base = stored.levels().get(0);
                return process(stored.atlasLocation(), stored.target(), sprites, base.width(), base.height(),
                        last, from, stored);
            }
        }
        Map<Integer, MipLevel> retained = new HashMap<>();
        for (int level = from; level <= last; level++) {
            CompressedLevel mip = stored.levels().get(level);
            int width = mip.width();
            int height = mip.height();
            if (required(width, height)) {
                return null;
            }
            ByteBuffer pixels = ByteBuffer.allocate(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            copyRows(sprites, level, 0, width, height, pixels.asIntBuffer());
            retained.put(level, new MipLevel(width, height, pixels));
        }
        return stored.withRetained(Map.copyOf(retained));
    }

    private static void copyRows(TextureAtlasSprite[] sprites, int level, int top, int width, int rows,
                                 IntBuffer destination) {
        int[] row = new int[width];
        for (TextureAtlasSprite sprite : sprites) {
            int y = (sprite.getY() >> level) - top;
            int padding = GameSprites.padding(sprite) >> level;
            int contentHeight = Math.max(1, sprite.contents().height() >> level);
            int end = Math.min(rows, y + contentHeight + 2 * padding);
            if (y >= rows || end <= 0) {
                continue;
            }
            int x = sprite.getX() >> level;
            int contentWidth = Math.max(1, sprite.contents().width() >> level);
            int length = contentWidth + 2 * padding;
            if (x < 0 || x + length > width) {
                throw new IllegalArgumentException("Sprite outside atlas");
            }
            for (int line = Math.max(0, y); line < end; line++) {
                int source = Math.max(0, Math.min(line - y - padding, contentHeight - 1));
                AtlasPixels.paddedRow(sprite, level, contentWidth, source, padding, row);
                destination.put(line * width + x, row, 0, length);
            }
        }
    }
}
