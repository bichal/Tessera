package net.bichal.mods.tessera.cache;

import net.bichal.mods.tessera.cache.AtlasCache.ChainLevel;
import net.bichal.mods.tessera.cache.AtlasCache.CompressedFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasCacheTest {

    private static final int QUALITY = 3;

    @TempDir
    Path dir;
    private AtlasCache cache;

    @Test
    void stripAllowanceOnlyCountsActualBytesWithinTheLimit() {
        assertEquals(0, AtlasCache.stripAllowance(100, -1));
        assertEquals(0, AtlasCache.stripAllowance(100, 0));
        assertEquals(100, AtlasCache.stripAllowance(100, 1));
        assertEquals(1L << 20, AtlasCache.stripAllowance(2L << 20, 1));
        assertEquals(1536L << 20, AtlasCache.stripAllowance(Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @BeforeEach
    void open() {
        cache = new AtlasCache(dir);
    }

    /** As an atlas is: most blocks empty, and the others all different. */
    private static ByteBuffer mostlyEmpty(int length, int seed) {
        ByteBuffer blocks = ByteBuffer.allocateDirect(length).order(ByteOrder.LITTLE_ENDIAN);
        Random random = new Random(seed);
        while (blocks.hasRemaining()) {
            boolean empty = random.nextInt(10) < 8;
            for (int i = 0; i < 16 && blocks.hasRemaining(); i++) {
                blocks.put(empty ? 0 : (byte) random.nextInt());
            }
        }
        return blocks.flip();
    }

    private static ByteBuffer noise(int length, int seed) {
        byte[] noise = new byte[length];
        new Random(seed).nextBytes(noise);
        return ByteBuffer.allocateDirect(length).put(noise).flip();
    }

    private void store(String key, ByteBuffer blocks) throws IOException {
        cache.writeChain(key, CompressedFormat.BC7, QUALITY, List.of(new ChainLevel(64, 64, blocks)));
    }

    private void assertReadsBack(String key, List<ChainLevel> levels) throws IOException {
        assertEquals(levels, cache.readChain(key, CompressedFormat.BC7, QUALITY).orElseThrow());
    }

    @Test
    void aWholeChainReadsBackLevelForLevelFromLessThanHalfTheBytes() throws IOException {
        List<ChainLevel> levels = List.of(
                new ChainLevel(1024, 1024, mostlyEmpty(1024 * 1024, 1)),
                new ChainLevel(512, 512, mostlyEmpty(512 * 512, 2)),
                new ChainLevel(256, 256, mostlyEmpty(256 * 256, 3)));
        cache.writeChain("a", CompressedFormat.BC7, QUALITY, levels);
        long blocks = levels.stream().mapToLong(level -> level.blocks().remaining()).sum(), onDisk = Files.size(dir.resolve("a.bc7"));
        System.out.printf("[consumption] cache entry: %d KiB of blocks stored in %d KiB (%.0f%%)%n", blocks / 1024, onDisk / 1024, 100.0 * onDisk / blocks);
        assertTrue(onDisk < blocks / 2, "stored " + onDisk);
        assertReadsBack("a", levels);
    }

    @Test
    void aChainThatDoesNotShrinkIsStoredAsItIs() throws IOException {
        List<ChainLevel> levels = new ArrayList<>();
        for (int size = 128; size >= 32; size /= 2) {
            levels.add(new ChainLevel(size, size, noise(size * size, size)));
        }
        cache.writeChain("b", CompressedFormat.BC7, QUALITY, levels);
        assertTrue(Files.size(dir.resolve("b.bc7")) > 128 * 128 + 64 * 64 + 32 * 32);
        assertReadsBack("b", levels);
    }

    @Test
    void anotherFormatOrQualityIsAMiss() throws IOException {
        store("c", mostlyEmpty(4096, 4));
        assertTrue(cache.readChain("c", CompressedFormat.BC7, QUALITY + 1).isEmpty());
        assertTrue(cache.readChain("c", CompressedFormat.BC1, QUALITY).isEmpty());
    }

    @Test
    void aFileCutShortIsAMissWhereverItEnds() throws IOException {
        store("d", noise(256, 5));
        Path file = dir.resolve("d.bc7");
        byte[] bytes = Files.readAllBytes(file);
        for (int length = 0; length < bytes.length; length++) {
            Files.write(file, Arrays.copyOf(bytes, length));
            assertTrue(cache.readChain("d", CompressedFormat.BC7, QUALITY).isEmpty(), length + " of " + bytes.length + " bytes");
        }
    }

    @Test
    void lengthsThatDoNotFitAreAMiss() throws IOException {
        store("e", noise(256, 6));
        Path file = dir.resolve("e.bc7");
        byte[] bytes = Files.readAllBytes(file);
        for (int at = 12; at < 40; at += Integer.BYTES) { // after the format and the quality: every number up to the blocks
            for (int wrong : new int[]{-1, 0, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
                byte[] damaged = bytes.clone();
                ByteBuffer numbers = ByteBuffer.wrap(damaged).order(ByteOrder.LITTLE_ENDIAN);
                if (numbers.getInt(at) == wrong) {
                    continue;
                }
                numbers.putInt(at, wrong);
                Files.write(file, damaged);
                var read = cache.readChain("e", CompressedFormat.BC7, QUALITY);
                // A size can be any: whoever asked for the chain knows which it has to be.
                boolean isSize = at == 28 || at == 32;
                assertEquals(!isSize || wrong <= 0, read.isEmpty(), wrong + " at " + at);
            }
        }
    }

    @Test
    void whatWasStoredAfterAChainComesBackWithoutIt() throws IOException {
        ByteBuffer notes = noise(100, 7);
        cache.writeChain("f", CompressedFormat.BC7, QUALITY, List.of(new ChainLevel(64, 64, noise(4096, 8))), notes);
        store("g", noise(4096, 8));
        assertEquals(notes, cache.readNotes(dir.resolve("f.bc7")));
        assertNull(cache.readNotes(dir.resolve("g.bc7")));
        assertEquals(cache.readChain("g", CompressedFormat.BC7, QUALITY), cache.readChain("f", CompressedFormat.BC7, QUALITY));
    }

    @Test
    void checkSaysWhetherItWorksAndLeavesNothing() throws IOException {
        assertNull(cache.check());
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count());
        }
        Path file = Files.createFile(dir.resolve("a file"));
        assertTrue(new AtlasCache(file).check().contains("cannot be written"));
    }

    private static final String DIGEST = "0123456789abcdef0123456789abcdef";

    /** The folder is the player's to choose. */
    @Test
    void filesOfOthersAreNeitherCountedNorDeleted() throws IOException {
        List<Path> others = List.of(dir.resolve("render.tmp"), dir.resolve("texture.bc7"), dir.resolve(DIGEST + ".bc7"),
                dir.resolve(DIGEST + "-quarterly.tmp"), dir.resolve("notes.txt"));
        for (Path file : others) {
            Files.write(file, new byte[1000]);
            Files.setLastModifiedTime(file, FileTime.fromMillis(0));
        }
        assertEquals(0, cache.sizeBytes());
        cache.prune(0);
        others.forEach(file -> assertTrue(Files.exists(file), file + " is not the cache's"));
    }

    @Test
    void theOldestEntriesGoFirstAndSoDoLeftoversOfAnInterruptedWrite() throws IOException {
        List<Path> entries = new ArrayList<>();
        for (String kind : List.of("-1024x512-m4-chain-q3nv6", "-1024x512-m4-chain-gui-q3nv6", "-64x32-loose-chain-q3v2", "-frames-chain-q3n")) {
            store(DIGEST + kind, noise(1000, 9));
            Path entry = dir.resolve(DIGEST + kind + ".bc7");
            Files.setLastModifiedTime(entry, FileTime.fromMillis(1_000_000L * (entries.size() + 1)));
            entries.add(entry);
        }
        Path leftover = Files.write(dir.resolve(DIGEST + "-frames-chain-q3n8127391.tmp"), new byte[10]);
        Path inUse = Files.write(dir.resolve(DIGEST + "-frames-chain-q3n8127392.tmp"), new byte[10]);
        Files.setLastModifiedTime(leftover, FileTime.fromMillis(0));

        long each = Files.size(entries.get(0));
        assertEquals(4 * each + 20, cache.sizeBytes());
        cache.prune(2 * each);
        assertEquals(List.of(false, false, true, true), entries.stream().map(Files::exists).toList());
        assertFalse(Files.exists(leftover));
        assertTrue(Files.exists(inUse), "another game may be writing it");
    }
}
