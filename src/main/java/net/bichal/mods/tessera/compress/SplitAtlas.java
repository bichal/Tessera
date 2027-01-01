package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.CompressedLevel;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.DetailFile.Tile;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * An atlas split in two for {@link AtlasStreaming}: the levels the texture keeps, and the others in a file.
 *
 * @param whole  all of it, should streaming not start after all
 * @param rest   what the texture keeps
 * @param first  the mip level that begins with
 * @param detail the levels before that
 */
record SplitAtlas(CompressedAtlas whole, CompressedAtlas rest, int first, DetailFile detail) {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasStreaming");
    /** The atlas starts at the level where most of its sprites have this many texels across. */
    private static final int RESIDENT = 64;
    private static final int MAX_IDS = 65535;

    /** The first level the atlas needs to have: where most of its area is in sprites of {@link #RESIDENT} texels or a little more. */
    static int firstLevel(int[] sizes, int mipLevel) {
        long[] area = new long[31];
        for (int size : sizes) {
            area[31 - Integer.numberOfLeadingZeros(Math.max(1, size))] += (long) size * size;
        }
        int most = 0;
        for (int i = 0; i < area.length; i++) {
            most = area[i] > area[most] ? i : most;
        }
        return Math.max(0, Math.min(mipLevel, most - Integer.numberOfTrailingZeros(RESIDENT)));
    }

    /**
     * {@code first}, or a level before it, so that every still texture is whole blocks at each of the levels left out: one that
     * is not cannot be loaded, and a small one among large ones would be left with a texel or two.
     *
     * @param places x, y, width and height of each, or-ed together
     */
    static int wholeBlocks(int first, int[] places) {
        for (int place : places) {
            int most = Integer.numberOfTrailingZeros(place) - 1;
            if (most > 0) { // else it is no whole blocks at any level
                first = Math.min(first, most);
            }
        }
        return first;
    }

    private static int first(List<TextureAtlasSprite> still, int mipLevel) {
        return wholeBlocks(firstLevel(still.stream().mapToInt(sprite -> Math.max(sprite.contents().width(), sprite.contents().height())).toArray(),
                mipLevel), still.stream().mapToInt(SplitAtlas::place).toArray());
    }

    private static List<TextureAtlasSprite> still(Collection<TextureAtlasSprite> sprites) {
        return sprites.stream().filter(sprite -> !GameSprites.isAnimated(sprite.contents())
                && !DynamicSprites.procedural(sprite.contents())).toList();
    }

    /** Whether an atlas is likely to be split, before it is encoded: with a byte for each texel, the most that a compressed one takes. */
    static boolean likely(Collection<TextureAtlasSprite> sprites, int width, int height, int mipLevel) {
        int first = first(still(sprites), mipLevel);
        long left = 0;
        for (int level = 0; level < first; level++) {
            left += (long) (width >> level) * (height >> level);
        }
        return left > AtlasStreaming.poolBytes();
    }

    /** What {@link #wholeBlocks} needs to know about a sprite. */
    private static int place(TextureAtlasSprite sprite) {
        int padding = GameSprites.padding(sprite);
        return sprite.getX() + padding | sprite.getY() + padding | sprite.contents().width() | sprite.contents().height();
    }

    /**
     * Splits an encoded atlas, or null when all of it is to be uploaded. Writes a file the size of what is left out: not
     * on the render thread.
     */
    static SplitAtlas of(CompressedAtlas atlas, Collection<TextureAtlasSprite> sprites) {
        Target target = atlas.target();
        List<TextureAtlasSprite> still = still(sprites);
        int first = first(still, atlas.requestedMaxLevel());
        if (first == 0 || target.blockWidth() != 4 || atlas.levels().size() != atlas.requestedMaxLevel() + 1
                || atlas.levels().stream().anyMatch(level -> level.compressedBlocks() == null || !level.compressedBlocks().isDirect())) {
            TesseraLogs.detail(LOGGER, "{} is not streamed: its textures are not large enough, or it has no mipmaps.", atlas.atlasLocation());
            return null;
        }
        long left = atlas.levels().stream().filter(level -> level.level() < first).mapToLong(CompressedLevel::bytes).sum();
        if (left <= AtlasStreaming.poolBytes()) {
            TesseraLogs.detail(LOGGER, "{} is not streamed: all of its detail ({} MB) takes no more than the pool would ({} MB).", atlas.atlasLocation(),
                    left >> 20, AtlasStreaming.poolBytes() >> 20);
            return null;
        }
        List<Tile> tiles = new ArrayList<>();
        long offset = 0;
        for (TextureAtlasSprite sprite : still) {
            if (place(sprite) % 4 != 0 || tiles.size() == MAX_IDS) {
                continue;
            }
            int padding = GameSprites.padding(sprite), x = sprite.getX() + padding, y = sprite.getY() + padding;
            int width = sprite.contents().width(), height = sprite.contents().height();
            long bytes = 0;
            for (int level = 0; level < first; level++) {
                bytes += target.levelBytes(width >> level, height >> level);
            }
            int size = Math.max(AtlasStreaming.UNIT, Integer.highestOneBit(2 * Math.max(width, height) - 1));
            tiles.add(new Tile(tiles.size() + 1, x, y, width, height, size, offset, (int) bytes));
            offset += bytes;
        }
        if (tiles.isEmpty()) {
            TesseraLogs.detail(LOGGER, "{} is not streamed: none of its textures is made of whole blocks.", atlas.atlasLocation());
            return null;
        }
        DetailFile detail;
        try {
            long start = System.nanoTime();
            detail = DetailFile.write(tiles, atlas, first);
            TesseraLogs.detail(LOGGER, "{}: the first {} mip levels of {} textures wait in a file ({} MB, written in {} ms).", atlas.atlasLocation(), first,
                    tiles.size(), offset >> 20, (System.nanoTime() - start) / 1_000_000);
        } catch (IOException e) {
            LOGGER.warn("{} is not streamed: its detail could not be written to a file", atlas.atlasLocation(), e);
            return null;
        }
        List<CompressedLevel> rest = atlas.levels().stream().filter(level -> level.level() >= first).toList();
        return new SplitAtlas(atlas, atlas.withLevels(rest), first, detail);
    }
}
