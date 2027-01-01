package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.atlas.MipChainBuilder.MipLevel;
import net.bichal.mods.tessera.cache.AtlasCache.ChainLevel;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.util.TesseraHasher;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** CPU compression for atlases whose base image exceeds the capacity of one Java buffer. */
public final class TiledAtlasEncoder {
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Strips");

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
        return encode(name, target, sprites, width, height, maxLevel, retainFrom, AtlasChains.cache());
    }

    static CompressedAtlas encode(String name, Target target, TextureAtlasSprite[] sprites, int width, int height,
                                  int maxLevel, int retainFrom, AtlasCache cache) {
        return encode(name, target, sprites, width, height, maxLevel, retainFrom, cache, null);
    }

    static final class Summary {
        int reused;
        int encoded;
        int failures;
    }

    static CompressedAtlas encode(String name, Target target, TextureAtlasSprite[] sprites, int width, int height,
                                  int maxLevel, int retainFrom, AtlasCache cache, Summary summary) {
        long start = System.nanoTime();
        int reused = 0;
        int localHits = 0;
        var written = new HashSet<String>();
        int encodedCount = 0;
        int failures = 0;
        int deepHits = 0;
        int deepMisses = 0;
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
            ByteBuffer output = ByteBuffer.allocateDirect(Math.toIntExact(target.levelBytes(w, h)));
            levels.add(new CompressedLevel(level, w, h, output));
            if (level >= retainFrom) {
                ByteBuffer rgba = ByteBuffer.allocate(Math.toIntExact(4L * w * h)).order(ByteOrder.LITTLE_ENDIAN);
                retained.put(level, new MipLevel(w, h, rgba));
            }
        }
        StripOrder order = StripOrder.of(sprites, target, maxLevel, retainFrom, ownMips);
        int split = order == null ? maxLevel + 1 : order.last + 1;
        Encoding encoding = Encoding.current(target);
        int quality = encoding.quality();
        String suffix = AtlasChains.encodedLike(name, encoding, target);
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
                copyRows(sprites, level < split ? order : null, level, top >> level, w, h, destination);
                offset += w * h * 4;
            }
            try (AtlasPixels strip = new AtlasPixels(ByteBuffer.wrap(pixels), last + 1, 0L)) {
                List<MipLevel> images = strip.chain(width, count, maxLevel);
                // Keep live deep pixels even on a hit. Some encoders mutate transparent input pixels.
                for (int level = retainFrom; level <= maxLevel; level++) {
                    retained.get(level).rgba8().put(images.get(level).rgba8().duplicate());
                }
                int parts = split <= maxLevel ? 2 : 1;
                for (int index = 0; index < parts; index++) {
                    int first = index == 0 ? 0 : split;
                    int end = first == 0 ? split : maxLevel + 1;
                    List<MipLevel> part = images.subList(first, end);
                    String key = stripKey(part) + suffix;
                    List<ChainLevel> hit = null;
                    try {
                        hit = cache.readChain(key, target.cacheFormat(), quality).orElse(null);
                    } catch (IOException | RuntimeException error) {
                        if (failures++ == 0) {
                            LOGGER.warn("Strip cache read failed for {}", key, error);
                        }
                    }
                    if (hit != null && hit.size() == part.size()
                            && AtlasChains.areMipLevels(hit, width >> first, count >> first, target)) {
                        for (int level = first; level < end; level++) {
                            levels.get(level).compressedBlocks().put(hit.get(level - first).blocks().duplicate());
                        }
                        if (first == 0) {
                            reused++;
                        } else {
                            deepHits++;
                        }
                        if (first == 0 && written.contains(key)) {
                            localHits++;
                        }
                        continue;
                    }
                    boolean reusable = true;
                    List<ChainLevel> fresh = new ArrayList<>(part.size());
                    for (int level = first; level < end; level++) {
                        MipLevel image = images.get(level);
                        var encoded = CompressionPipeline.encode(name, image.rgba8(), image.width(), image.height(),
                                target, quality, false);
                        if (encoded == null || encoded.blocks().remaining()
                                != target.levelBytes(image.width(), image.height())) {
                            return null;
                        }
                        reusable &= encoding.takes(encoded.encoder());
                        ByteBuffer output = levels.get(level).compressedBlocks();
                        int at = output.position();
                        output.put(encoded.blocks().duplicate());
                        ByteBuffer blocks = output.slice(at, output.position() - at);
                        fresh.add(new ChainLevel(image.width(), image.height(), blocks));
                    }
                    if (first == 0) {
                        encodedCount++;
                    } else {
                        deepMisses++;
                    }
                    if (reusable) {
                        try {
                            cache.writeChain(key, target.cacheFormat(), quality, fresh);
                            written.add(key);
                        } catch (IOException | RuntimeException error) {
                            if (failures++ == 0) {
                                LOGGER.warn("Strip cache write failed for {}", key, error);
                            }
                        }
                    }
                }
            }
        }
        for (CompressedLevel level : levels) {
            if (level.compressedBlocks().hasRemaining()) {
                return null;
            }
            level.compressedBlocks().flip();
            if (order != null && level.level() < split) {
                order.restore(level.compressedBlocks(), width, level.level(), target.bytesPerBlock());
            }
        }
        retained.values().forEach(image -> image.rgba8().flip());
        long millis = (System.nanoTime() - start) / 1_000_000L;
        if (summary != null) {
            summary.reused += reused + deepHits;
            summary.encoded += encodedCount + deepMisses;
            summary.failures += failures;
        } else {
            LOGGER.info("Atlas {}: " + reused + "/" + (reused + encodedCount) + " strips reused, "
                    + encodedCount + " encoded, " + failures + " cache errors in " + millis + " ms. "
                    + localHits + " hits used strips written during this pass.", name);
            if (split <= maxLevel) {
                LOGGER.info("Atlas {}: separately cached levels {}..{}, {} hits and {} encodes.",
                        name, split, maxLevel, deepHits, deepMisses);
            }
        }
        // The strip entries are the cache. Never also store a second, atlas-sized chain.
        return new CompressedAtlas(name, target, levels, maxLevel, Map.copyOf(retained), null);
    }

    /** Identical strips can share an entry even at different offsets. Include every mip and its dimensions. */
    static String stripKey(List<MipLevel> images) {
        var digest = TesseraHasher.newDigest();
        ByteBuffer size = ByteBuffer.allocate(8);
        for (MipLevel image : images) {
            size.clear().putInt(image.width()).putInt(image.height());
            digest.update(size.array());
            digest.update(image.rgba8().duplicate());
        }
        return TesseraHasher.hex(digest) + "-strip3";
    }

    private static void copyRows(TextureAtlasSprite[] sprites, StripOrder order, int level, int top,
                                 int width, int rows, IntBuffer destination) {
        int[] row = new int[width];
        for (int i = 0; i < sprites.length; i++) {
            TextureAtlasSprite place = sprites[i];
            TextureAtlasSprite sprite = sprites[order == null ? i : order.owner(i)];
            int y = (place.getY() >> level) - top;
            int padding = GameSprites.padding(sprite) >> level;
            int contentHeight = Math.max(1, sprite.contents().height() >> level);
            int end = Math.min(rows, y + contentHeight + 2 * padding);
            if (y >= rows || end <= 0) {
                continue;
            }
            int x = place.getX() >> level;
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
