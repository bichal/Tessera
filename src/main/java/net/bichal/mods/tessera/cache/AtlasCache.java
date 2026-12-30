package net.bichal.mods.tessera.cache;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.core.memory.BufferCodec;
import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.celeris.util.AtomicFiles;
import net.bichal.mods.tessera.config.Config;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What has been encoded, on disk: one file for each image with its mip levels, or for whatever else comes in levels, under
 * a key that says what it was made of and how. The file name ends with the format. Any thread.
 */
public final class AtlasCache {

    /** Part of every key, after a digest of what was encoded and before a {@code q} and the quality. */
    public static final String CHAIN_KEY = "-chain-";

    private static final byte[] CHAIN_MAGIC = {'T', 'S', 'C', '1'};
    private static final byte[] NOTES_MAGIC = {'T', 'S', 'N', '1'};
    private static final int HEADER_BYTES = CHAIN_MAGIC.length + Integer.BYTES * 6, LEVEL_BYTES = Integer.BYTES * 3;
    private static final int PAYLOAD_RAW = 0;
    private static final int PAYLOAD_CELERIS = 1;
    private static final int ANY_QUALITY = -1;
    /**
     * An entry is written once, off the render thread, and read on every later launch, whose cost
     * does not depend on the level: a higher level than zstd's default (3) gives smaller entries
     * for a few more milliseconds per atlas on the first launch.
     */
    private static final int LEVEL = 9;
    /** Names of entries, of files on their way to be one, and of the entries of single mip levels of old versions: nobody else's. */
    private static final Pattern OURS = Pattern.compile("[0-9a-f]{32,}.*-(gui-)?q\\d.*(" + Arrays.stream(CompressedFormat.values())
            .map(format -> Pattern.quote(format.extension)).collect(Collectors.joining("|")) + "|\\.tmp)");

    private final Path cacheDirectory;
    /** False for one that finds nothing and keeps nothing. */
    private final boolean on;

    public AtlasCache(Path cacheDirectory) {
        this(cacheDirectory, true);
    }

    public AtlasCache(Path cacheDirectory, boolean on) {
        this.cacheDirectory = cacheDirectory;
        this.on = on;
    }

    /** Writes an entry, reads it and deletes it; says what is wrong, or null. */
    public String check() {
        ByteBuffer blocks = ByteBuffer.allocateDirect(64);
        for (int i = 0; i < blocks.capacity(); i++) {
            blocks.put(i, (byte) (i * 37));
        }
        try {
            writeChain("check", CompressedFormat.BC7, 1, List.of(new ChainLevel(8, 8, blocks.duplicate())));
            Optional<List<ChainLevel>> back = readChain("check", CompressedFormat.BC7, 1);
            return back.isPresent() && back.get().get(0).blocks().equals(blocks) ? null : "what the cache keeps comes back changed";
        } catch (IOException e) {
            return "its folder cannot be written to (" + e.getClass().getSimpleName() + ")";
        } finally {
            try {
                Files.deleteIfExists(fileFor("check", CompressedFormat.BC7));
            } catch (IOException e) {
                // it is a hundred bytes
            }
        }
    }

    /** Loads the codec entries are stored with, by one round trip. */
    public static void warmUp() {
        ByteBuffer sample = ByteBuffer.allocateDirect(4096);
        ByteBuffer packed = BufferCodec.compress(sample, LEVEL);
        if (packed != null) {
            BufferCodec.decompress(packed, sample.remaining());
        }
    }

    /** One level of a cached chain: its size and its encoded blocks. */
    public record ChainLevel(int width, int height, ByteBuffer blocks) {
    }

    /**
     * Reads a whole mip chain stored under an atlas fingerprint. Any mismatch (format, quality,
     * a damaged or truncated file) is a miss.
     */
    public Optional<List<ChainLevel>> readChain(String key, CompressedFormat format, int qualityPreset) throws IOException {
        return readChain(fileFor(key, format), format, qualityPreset);
    }

    /** One of {@link #chains}, whose names say what they were encoded with. */
    public Optional<List<ChainLevel>> readChain(Path file, CompressedFormat format) throws IOException {
        return readChain(file, format, ANY_QUALITY);
    }

    private Optional<List<ChainLevel>> readChain(Path file, CompressedFormat format, int qualityPreset) throws IOException {
        if (!on || !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        ByteBuffer all = readDirect(file);
        if (all.remaining() < HEADER_BYTES) {
            return Optional.empty();
        }
        byte[] magic = new byte[CHAIN_MAGIC.length];
        all.get(magic);
        if (!Arrays.equals(magic, CHAIN_MAGIC)
                || all.getInt() != format.ordinal() || all.getInt() != qualityPreset && qualityPreset != ANY_QUALITY) {
            return Optional.empty();
        }
        int levelCount = all.getInt();
        int payloadLength = all.getInt();
        int storedLength = all.getInt();
        int encoding = all.getInt();
        if (levelCount <= 0 || levelCount > 32 || payloadLength <= 0 || storedLength <= 0
                || (encoding != PAYLOAD_RAW && encoding != PAYLOAD_CELERIS)
                || (encoding == PAYLOAD_RAW && storedLength != payloadLength)
                || all.remaining() < (long) levelCount * LEVEL_BYTES + storedLength) {
            return Optional.empty();
        }
        int[] widths = new int[levelCount];
        int[] heights = new int[levelCount];
        int[] lengths = new int[levelCount];
        long sum = 0;
        for (int i = 0; i < levelCount; i++) {
            widths[i] = all.getInt();
            heights[i] = all.getInt();
            lengths[i] = all.getInt();
            if (widths[i] <= 0 || heights[i] <= 0 || lengths[i] <= 0) {
                return Optional.empty();
            }
            sum += lengths[i];
        }
        if (sum != payloadLength) {
            return Optional.empty();
        }
        ByteBuffer stored = all.slice(all.position(), storedLength);
        ByteBuffer payload = stored;
        if (encoding == PAYLOAD_CELERIS) {
            payload = BufferCodec.decompress(stored, payloadLength);
            if (payload == null) {
                return Optional.empty();
            }
        }
        List<ChainLevel> levels = new ArrayList<>(levelCount);
        int offset = 0;
        for (int i = 0; i < levelCount; i++) {
            // Views of the one payload buffer, which lives until the last level is uploaded.
            ByteBuffer blocks = payload.slice(offset, lengths[i]).order(ByteOrder.LITTLE_ENDIAN);
            levels.add(new ChainLevel(widths[i], heights[i], blocks));
            offset += lengths[i];
        }
        touch(file);
        return Optional.of(levels);
    }

    /**
     * The entries of whole chains with {@code like} in their name, the last used first.
     *
     * @param most how many
     */
    public List<Path> chains(CompressedFormat format, String like, int most) throws IOException {
        if (!on || !Files.isDirectory(cacheDirectory)) {
            return List.of();
        }
        Map<Path, Long> used = new HashMap<>();
        try (Stream<Path> files = Files.list(cacheDirectory)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (name.contains(like) && name.endsWith(format.fileExtension())) {
                    try {
                        used.put(file, Files.getLastModifiedTime(file).toMillis());
                    } catch (NoSuchFileException gone) {
                        // pruned meanwhile, as another game with the same folder may do
                    }
                }
            }
        }
        return used.entrySet().stream().sorted(Map.Entry.<Path, Long>comparingByValue().reversed()).limit(most)
                .map(Map.Entry::getKey).toList();
    }

    /** What was stored after a chain with it, or null. The chain itself is not read. */
    public ByteBuffer readNotes(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            ByteBuffer end = ByteBuffer.allocate(Integer.BYTES + NOTES_MAGIC.length).order(ByteOrder.LITTLE_ENDIAN);
            long at = channel.size() - end.capacity();
            if (at < 0 || !fill(channel, end, at)) {
                return null;
            }
            int length = end.getInt();
            byte[] magic = new byte[NOTES_MAGIC.length];
            end.get(magic);
            if (!Arrays.equals(magic, NOTES_MAGIC) || length <= 0 || length > at) {
                return null;
            }
            ByteBuffer notes = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
            return fill(channel, notes, at - length) ? notes : null;
        }
    }

    private static boolean fill(FileChannel channel, ByteBuffer buffer, long at) throws IOException {
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, at + buffer.position()) < 0) {
                return false;
            }
        }
        buffer.flip();
        return true;
    }

    /** A whole file in a direct buffer; cut short if the file shrinks meanwhile. */
    private static ByteBuffer readDirect(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            if (channel.size() > Integer.MAX_VALUE) {
                throw new IOException(file.getFileName() + " is larger than any entry");
            }
            ByteBuffer all = ByteBuffer.allocateDirect((int) channel.size()).order(ByteOrder.LITTLE_ENDIAN);
            while (all.hasRemaining() && channel.read(all) >= 0) {
                // until it is full or the file ends
            }
            return all.flip();
        }
    }

    /** One level to store: its size, and its bytes in as many pieces as they come in. */
    public record ChainPart(int width, int height, List<ByteBuffer> pieces) {
    }

    /** Stores a whole mip chain under an atlas fingerprint (all levels in one file). */
    public void writeChain(String key, CompressedFormat format, int qualityPreset, List<ChainLevel> levels) throws IOException {
        writeChain(key, format, qualityPreset, levels, null);
    }

    /** @param notes to go after it, for {@link #readNotes}; null for none */
    public void writeChain(String key, CompressedFormat format, int qualityPreset, List<ChainLevel> levels, ByteBuffer notes)
            throws IOException {
        writeParts(key, format, qualityPreset, levels.stream()
                .map(level -> new ChainPart(level.width(), level.height(), List.of(level.blocks()))).toList(), notes);
    }

    /** {@link #writeChain} of levels in pieces; {@link #readChain} gives each level back whole. */
    public void writeParts(String key, CompressedFormat format, int qualityPreset, List<ChainPart> levels) throws IOException {
        writeParts(key, format, qualityPreset, levels, null);
    }

    private void writeParts(String key, CompressedFormat format, int qualityPreset, List<ChainPart> levels, ByteBuffer notes)
            throws IOException {
        if (!on) {
            return;
        }
        long total = 0;
        List<ByteBuffer> blocks = new ArrayList<>();
        int[] lengths = new int[levels.size()];
        for (int i = 0; i < lengths.length; i++) {
            for (ByteBuffer piece : levels.get(i).pieces()) {
                blocks.add(piece.duplicate());
                lengths[i] = Math.addExact(lengths[i], piece.remaining());
            }
            total += lengths[i];
        }
        int payloadLength = Math.toIntExact(total);
        // A second codec would allocate two extra atlas-sized buffers for already compressed blocks.
        ByteBuffer packed = payloadLength > DEFAULT_MAX_BYTES
                ? null : BufferCodec.compress(blocks, payloadLength, key.contains("-strip3-chain-") ? 1 : LEVEL);
        // Not smaller compressed: the levels go to the file as they are, one after the other.
        List<ByteBuffer> parts = new ArrayList<>(packed != null ? List.of(packed) : blocks);
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES + levels.size() * LEVEL_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        header.put(CHAIN_MAGIC);
        header.putInt(format.ordinal());
        header.putInt(qualityPreset);
        header.putInt(levels.size());
        header.putInt(payloadLength);
        header.putInt(packed != null ? packed.remaining() : payloadLength);
        header.putInt(packed != null ? PAYLOAD_CELERIS : PAYLOAD_RAW);
        for (int i = 0; i < lengths.length; i++) {
            header.putInt(levels.get(i).width());
            header.putInt(levels.get(i).height());
            header.putInt(lengths[i]);
        }
        parts.add(0, header.flip());
        if (notes != null) {
            // After everything else, where versions that do not know them do not look.
            parts.add(notes.duplicate());
            parts.add(ByteBuffer.allocate(Integer.BYTES + NOTES_MAGIC.length).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(notes.remaining()).put(NOTES_MAGIC).flip());
        }

        AtomicFiles.write(fileFor(key, format), channel -> {
            ByteBuffer[] sources = parts.toArray(new ByteBuffer[0]);
            // A gathering write takes a limited number of buffers at a time, in order.
            for (int first = 0; first < sources.length; ) {
                channel.write(sources, first, Math.min(sources.length - first, 1024));
                while (first < sources.length && !sources[first].hasRemaining()) {
                    first++;
                }
            }
        });
    }

    /** Default on-disk cap; override with {@code -Dtessera.cache.maxMB=N}. */
    private static final long DEFAULT_MAX_BYTES = 512L * 1024 * 1024;

    static long stripAllowance(long bytes, long limitMiB) {
        return Math.min(bytes, Math.min(1536L, Math.max(0L, limitMiB)) << 20);
    }
    private static final long STALE_TMP_MILLIS = 60L * 60 * 1000;

    /** Shows the folder in the system's file manager. */
    public void openFolder() {
        try {
            Files.createDirectories(cacheDirectory);
            ClientGame.openFolder(cacheDirectory);
        } catch (IOException e) {
            LoggerFactory.getLogger("Tessera/AtlasCache").warn("Could not open {}", cacheDirectory, e);
        }
    }

    /** What the entries take on disk. */
    public long sizeBytes() {
        long total = 0;
        try (Stream<Path> files = Files.list(cacheDirectory)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (OURS.matcher(name).matches()) {
                    total += Files.size(file);
                }
            }
        } catch (IOException | UncheckedIOException e) {
            return total; // no folder yet, or an entry just deleted
        }
        return total;
    }

    /** The directory the settings say, or the usual one if that is empty (it would be the game's own) or no name for one. */
    public static Path configuredDirectory() {
        String name = Config.get(Config.CACHE_DIRECTORY), usual = Config.CACHE_DIRECTORY.getDefault();
        try {
            return Mods.gameDir().resolve(name.isBlank() ? usual : name);
        } catch (InvalidPathException e) {
            LoggerFactory.getLogger("Tessera/Cache").warn("\"{}\" cannot be a directory: \"{}\" is used", name, usual);
            return Mods.gameDir().resolve(usual);
        }
    }

    public static long configuredMaxBytes() {
        return Long.getLong("tessera.cache.maxMB", DEFAULT_MAX_BYTES / (1024 * 1024)) * 1024 * 1024;
    }

    /**
     * Least-recently-used eviction down to {@code maxBytes} (hits refresh mtime in
     * {@link #touch}), plus removal of orphaned {@code .tmp} files left by crashed
     * writes. Best-effort: I/O errors on individual files are ignored.
     */
    public void prune(long maxBytes) {
        if (!Files.isDirectory(cacheDirectory)) {
            return;
        }
        record Entry(Path path, long size, long mtime) {
        }
        List<Entry> entries = new ArrayList<>();
        long now = System.currentTimeMillis();
        long total = 0L;
        try (Stream<Path> files = Files.list(cacheDirectory)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String name = p.getFileName().toString();
                if (!OURS.matcher(name).matches()) {
                    continue; // the player may have chosen a folder with other things in it
                }
                try {
                    long mtime = Files.getLastModifiedTime(p).toMillis();
                    if (name.endsWith(".tmp")) {
                        if (now - mtime > STALE_TMP_MILLIS) {
                            Files.deleteIfExists(p);
                        }
                        continue;
                    }
                    long size = Files.size(p);
                    entries.add(new Entry(p, size, mtime));
                    total += size;
                } catch (IOException ignored) {
                    // Concurrently removed or unreadable: skip.
                }
            }
        } catch (IOException ignored) {
            return;
        }
        // Reserve up to 1.5 GiB for 32K strips in addition to the ordinary cache.
        // An explicit total budget always wins, even when set to the default value.
        if (maxBytes == DEFAULT_MAX_BYTES && System.getProperty("tessera.cache.maxMB") == null) {
            long strips = entries.stream().filter(e -> e.path().getFileName().toString().contains("-strip3-chain-"))
                    .mapToLong(Entry::size).sum();
            maxBytes += stripAllowance(strips, Long.getLong("tessera.cache.stripMB", 1536L));
        }
        if (total <= maxBytes) {
            return;
        }
        entries.sort(Comparator.comparingLong(Entry::mtime));
        for (Entry e : entries) {
            if (total <= maxBytes) {
                break;
            }
            try {
                Files.deleteIfExists(e.path());
                total -= e.size();
            } catch (IOException ignored) {
                // Locked on Windows, etc.: try the next one.
            }
        }
    }

    private static void touch(Path file) {
        try {
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ignored) {
            // LRU ordering is best-effort.
        }
    }

    private Path fileFor(String hashHex, CompressedFormat format) {
        return cacheDirectory.resolve(hashHex + format.fileExtension());
    }

    /**
     * Which GPU block-compression format a cached blob holds. Determines
     * both the on-disk file extension (so BC1/BC7 caches for the same
     * content hash never collide on the filesystem either) and the
     * in-header discriminator checked by {@link #readChain}.
     */
    public enum CompressedFormat {
        BC1(".bc1"),
        BC7(".bc7"),
        ASTC_4X4(".astc4"),
        ASTC_6X6(".astc6"),
        /** BC1 with one-bit alpha (texels fully opaque or fully transparent). Last: the ordinal is on disk. */
        BC1A(".bc1a");

        private final String extension;

        CompressedFormat(String extension) {
            this.extension = extension;
        }

        public String fileExtension() {
            return extension;
        }
    }
}
