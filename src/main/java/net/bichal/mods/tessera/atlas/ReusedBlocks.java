package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.util.ParallelWork;
import net.bichal.mods.tessera.util.TesseraLogs;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * What an atlas has in common with those encoded before, as the derived data cache of an engine keeps every asset by itself: a
 * new mod or another resource pack changes some sprites, and moves the rest. A block is encoded on its own, so that the
 * blocks of a sprite whose texels are the same are copied from wherever an earlier atlas had it. The cache keeps no more for
 * it than a list of the sprites after each atlas.
 *
 * <p>For the formats of 4x4 texels, from the encoders of the native library, and as far down the mip levels as a sprite is made
 * of whole blocks. One atlas at a time, any thread.
 */
public final class ReusedBlocks {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ReusedBlocks");

    /** Ints of a sprite in the list: a digest, its corner and size in texels, and its mip levels. */
    private static final int INTS = 7;
    /** Not worth reading another atlas for less than one in this many texels. */
    private static final int WORTH = 32;
    private static final int MAX_OTHERS = 4, MAX_LISTS = 24;

    /**
     * A sprite with its padding: where it is in the atlas, how many levels of it are whole blocks, and a digest of their texels.
     */
    record Part(long high, long low, int x, int y, int width, int height, int levels) {

        private boolean same(Part other) {
            return high == other.high && low == other.low && width == other.width && height == other.height && levels == other.levels;
        }

        private long area() {
            return (long) width * height;
        }
    }

    private record Copy(Part from, Part to) {
    }

    private record Other(List<AtlasCache.ChainLevel> levels, List<Copy> copies) {
    }

    private final int[] places;
    private List<Part> parts = List.of();
    private List<Other> others = List.of();
    private int blockBytes;
    private long reused, encoded;

    private ReusedBlocks(int[] places) {
        this.places = places;
    }

    /** @param sprites with their places in the atlas; null for an atlas that takes no part in this */
    public static ReusedBlocks of(AtlasKernel.Sprites sprites) {
        return sprites == null ? null : new ReusedBlocks(sprites.places());
    }

    /**
     * Looks for the sprites in the cache.
     *
     * @param levels the atlas's texels
     * @param like   what the names of atlases encoded the same way have in them
     */
    void find(AtlasCache cache, CompressionPipeline.Target target, String like, List<MipChainBuilder.MipLevel> levels) {
        others = List.of();
        blockBytes = target.bytesPerBlock();
        boolean direct = levels.stream().allMatch(level -> level.rgba8().isDirect());
        if (target.blockWidth() != 4 || target.blockHeight() != 4 || target == CompressionPipeline.Target.BC1_ALPHA
                || !direct || !AtlasKernel.available()) {
            parts = List.of();
            return;
        }
        parts = parts(levels);
        try {
            others = others(cache, target, like);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Nothing taken from other atlases", e);
        }
    }

    private List<Part> parts(List<MipChainBuilder.MipLevel> levels) {
        int count = places.length / AtlasKernel.PLACE_INTS;
        Part[] found = new Part[count];
        int chunk = 32;
        ParallelWork.forEach((count + chunk - 1) / chunk, group -> {
            for (int i = group * chunk; i < Math.min(count, (group + 1) * chunk); i++) {
                int at = i * AtlasKernel.PLACE_INTS, padding = places[at + 4];
                found[i] = part(levels, places[at], places[at + 1], places[at + 2] + 2 * padding, places[at + 3] + 2 * padding);
            }
        });
        return Arrays.stream(found).filter(Objects::nonNull).toList();
    }

    /** Null for one that has not even its first level in whole blocks. */
    private static Part part(List<MipChainBuilder.MipLevel> levels, int x, int y, int width, int height) {
        int whole = 0;
        for (int unit = 4; whole < levels.size() && (x | y | width | height) % unit == 0; unit *= 2) {
            whole++;
        }
        MipChainBuilder.MipLevel base = levels.get(0);
        if (whole == 0 || x < 0 || y < 0 || x + width > base.width() || y + height > base.height()) {
            return null;
        }
        AtlasKernel.Sprites texels = new AtlasKernel.Sprites(whole);
        for (int level = 0; level < whole; level++) {
            MipChainBuilder.MipLevel from = levels.get(level);
            texels.set(level, MemoryUtil.memAddress(from.rgba8()) + 4L * ((long) (y >> level) * from.width() + (x >> level)), from.width(),
                    0, 0, width >> level, height >> level, 0);
        }
        AtlasKernel.Digest digest = AtlasKernel.digest(texels);
        return digest == null ? null : new Part(HexFormat.fromHexDigitsToLong(digest.hex(), 0, 16), HexFormat.fromHexDigitsToLong(digest.hex(), 16, 32),
                x, y, width, height, whole);
    }

    /** The atlases to copy from, the last used first, until they have nothing new that is worth it. */
    private List<Other> others(AtlasCache cache, CompressionPipeline.Target target, String like) throws IOException {
        List<Other> chosen = new ArrayList<>();
        List<Part> missing = new ArrayList<>(parts);
        long all = parts.stream().mapToLong(Part::area).sum();
        for (Path file : cache.chains(target.cacheFormat(), like, MAX_LISTS)) {
            if (missing.isEmpty() || chosen.size() == MAX_OTHERS) {
                break;
            }
            ByteBuffer list = cache.readNotes(file);
            if (list == null) {
                continue;
            }
            Map<Long, Part> theirs = new HashMap<>();
            read(list).forEach(part -> theirs.put(part.low, part));
            List<Copy> copies = new ArrayList<>();
            for (Part part : missing) {
                Part other = theirs.get(part.low);
                if (other != null && other.same(part)) {
                    copies.add(new Copy(other, part));
                }
            }
            if (copies.stream().mapToLong(copy -> copy.to.area()).sum() * WORTH < all) {
                continue;
            }
            List<AtlasCache.ChainLevel> levels = cache.readChain(file, target.cacheFormat()).orElse(null);
            if (levels == null || !fits(levels, copies.stream().map(Copy::from).toList(), target)) {
                continue;
            }
            chosen.add(new Other(levels, copies));
            Set<Part> done = new HashSet<>();
            copies.forEach(copy -> done.add(copy.to));
            missing.removeIf(done::contains);
        }
        return chosen;
    }

    /** Whether everything that is to be copied is there: it goes from one address to another, and the file may be damaged. */
    static boolean fits(List<AtlasCache.ChainLevel> levels, List<Part> parts, CompressionPipeline.Target target) {
        AtlasCache.ChainLevel base = levels.get(0);
        return AtlasChains.areMipLevels(levels, base.width(), base.height(), target)
                && parts.stream().allMatch(part -> part.levels > 0 && part.levels <= levels.size()
                && part.x >= 0 && part.y >= 0 && part.width > 0 && part.height > 0
                && (long) part.x + part.width <= base.width() && (long) part.y + part.height <= base.height()
                && (part.x | part.y | part.width | part.height) % (4L << part.levels - 1) == 0);
    }

    /**
     * A level's blocks: those of known sprites copied, the others encoded.
     *
     * @param encoder makes the blocks of an image, {@code null} if it cannot
     * @return null when nothing of this level is known, or the encoder could not
     */
    ByteBuffer level(int level, MipChainBuilder.MipLevel texels, Function<MipChainBuilder.MipLevel, ByteBuffer> encoder) {
        int columns = (texels.width() + 3) / 4, rows = (texels.height() + 3) / 4;
        if (others.isEmpty() || texels.width() % 4 != 0 || texels.height() % 4 != 0) {
            return null;
        }
        ByteBuffer blocks = ByteBuffer.allocateDirect(columns * rows * blockBytes).order(ByteOrder.LITTLE_ENDIAN);
        BitSet known = new BitSet(columns * rows);
        for (Other other : others) {
            long from = MemoryUtil.memAddress(other.levels.get(level < other.levels.size() ? level : 0).blocks());
            for (Copy copy : other.copies) {
                if (copy.to.levels <= level) {
                    continue;
                }
                int theirColumns = (other.levels.get(level).width() + 3) / 4, shift = level + 2;
                int wide = copy.to.width >> shift, high = copy.to.height >> shift;
                for (int row = 0; row < high; row++) {
                    int to = ((copy.to.y >> shift) + row) * columns + (copy.to.x >> shift);
                    long source = from + (((long) (copy.from.y >> shift) + row) * theirColumns + (copy.from.x >> shift)) * blockBytes;
                    MemoryUtil.memCopy(source, MemoryUtil.memAddress(blocks) + (long) to * blockBytes, (long) wide * blockBytes);
                    known.set(to, to + wide);
                }
            }
        }
        int missing = columns * rows - known.cardinality();
        if (missing == columns * rows) {
            return null;
        }
        if (missing > 0 && !encodeRest(texels, columns, rows, known, missing, blocks, encoder)) {
            return null;
        }
        reused += known.cardinality();
        encoded += missing;
        return blocks;
    }

    /** Puts the blocks that are not known in an image of their own, one after the other, and what the encoder makes of them where they belong. */
    private boolean encodeRest(MipChainBuilder.MipLevel texels, int columns, int rows, BitSet known, int missing,
                               ByteBuffer blocks, Function<MipChainBuilder.MipLevel, ByteBuffer> encoder) {
        int wide = Math.min(missing, 1024), high = (missing + wide - 1) / wide;
        ByteBuffer rest = MemoryUtil.memCalloc(wide * high, 64).order(ByteOrder.LITTLE_ENDIAN);
        try {
            long from = MemoryUtil.memAddress(texels.rgba8()), to = MemoryUtil.memAddress(rest);
            each(known, columns, rows, wide, (block, count, at) -> {
                for (int row = 0; row < 4; row++) {
                    MemoryUtil.memCopy(from + 16L * (((long) (block / columns) * 4 + row) * columns + block % columns),
                            to + 16L * (((long) (at / wide) * 4 + row) * wide + at % wide), 16L * count);
                }
            });
            ByteBuffer made = encoder.apply(new MipChainBuilder.MipLevel(wide * 4, high * 4, rest));
            if (made == null || !made.isDirect() || made.remaining() != wide * high * blockBytes) {
                return false;
            }
            long source = MemoryUtil.memAddress(made), target = MemoryUtil.memAddress(blocks);
            each(known, columns, rows, wide, (block, count, at) ->
                    MemoryUtil.memCopy(source + (long) at * blockBytes, target + (long) block * blockBytes, (long) count * blockBytes));
            return true;
        } finally {
            MemoryUtil.memFree(rest);
        }
    }

    private interface Run {
        /** {@code count} blocks from {@code block} on are the ones from {@code at} on in the image of the rest. */
        void take(int block, int count, int at);
    }

    /** Every stretch of unknown blocks within a row of either image. */
    private static void each(BitSet known, int columns, int rows, int wide, Run run) {
        int at = 0;
        for (int block = known.nextClearBit(0); block < columns * rows; ) {
            int end = known.nextSetBit(block), row = (block / columns + 1) * columns;
            int count = Math.min(Math.min(end < 0 ? row : end, row) - block, wide - at % wide);
            run.take(block, count, at);
            at += count;
            block = known.nextClearBit(block + count);
        }
    }

    /** What came of it, once every level is done. */
    void report(String atlas) {
        if (reused > 0) {
            TesseraLogs.detail(LOGGER, "Atlas {}: {}% of its blocks taken from atlases encoded before, {} encoded.", atlas,
                    Math.round(100.0 * reused / (reused + encoded)), encoded);
        }
        reused = encoded = 0;
        others = List.of();
    }

    // ---- the list after an atlas in the cache ----

    /** For the cache to keep with the atlas, or null. */
    ByteBuffer list() {
        if (parts.isEmpty()) {
            return null;
        }
        ByteBuffer list = ByteBuffer.allocate(parts.size() * INTS * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (Part part : parts) {
            list.putLong(part.high).putLong(part.low).putInt(part.x | part.levels << 24).putInt(part.y)
                    .putInt(part.width | part.height << 16);
        }
        return list.flip();
    }

    static List<Part> read(ByteBuffer list) {
        List<Part> parts = new ArrayList<>(list.remaining() / (INTS * Integer.BYTES));
        while (list.remaining() >= INTS * Integer.BYTES) {
            long high = list.getLong(), low = list.getLong();
            int x = list.getInt(), y = list.getInt(), size = list.getInt();
            parts.add(new Part(high, low, x & 0xFFFFFF, y, size & 0xFFFF, size >>> 16, x >>> 24));
        }
        return parts;
    }
}
