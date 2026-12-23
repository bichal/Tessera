package net.bichal.mods.tessera.cache;

import net.bichal.mods.tessera.util.TesseraHasher;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

public final class AtlasCache {

    // TSR3 (TSR2 stored the blocks as they were): the payload may be compressed with CacheCodec.
    private static final byte[] MAGIC = {'T', 'S', 'R', '3'};
    // A whole mip chain in one entry, keyed by the atlas fingerprint instead of per-level pixels.
    private static final byte[] CHAIN_MAGIC = {'T', 'S', 'C', '1'};
    private static final byte[] NOTES_MAGIC = {'T', 'S', 'N', '1'};
    private static final int ANY_QUALITY = -1;
    private static final int HEADER_BYTES = MAGIC.length + Integer.BYTES * 7;
    private static final int PAYLOAD_RAW = 0;
    private static final int PAYLOAD_CELERIS = 1;
    /** Part of the key of every whole-chain entry, and of no other. */
    public static final String CHAIN_KEY = "-chain-";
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
            write("check", CompressedFormat.BC7, 8, 8, 1, blocks.duplicate());
            Optional<CachedAtlas> back = read("check", CompressedFormat.BC7);
            return back.isPresent() && back.get().compressedBlocks().equals(blocks) ? null : "what the cache keeps comes back changed";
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
        ByteBuffer packed = CacheCodec.compress(sample);
        if (packed != null) {
            CacheCodec.decompress(packed, sample.remaining());
        }
    }

    /** Whether any entry of a single mip level is left, from the versions that wrote them. */
    public boolean hasLevelEntries() {
        if (!on || !Files.isDirectory(cacheDirectory)) {
            return false;
        }
        try (java.util.stream.Stream<Path> files = Files.list(cacheDirectory)) {
            return files.filter(Files::isRegularFile).map(file -> file.getFileName().toString())
                    .anyMatch(name -> !name.contains(CHAIN_KEY) && !name.endsWith(".tmp"));
        } catch (IOException | java.io.UncheckedIOException e) {
            return false;
        }
    }

    public String hashHex(ByteBuffer rgba8Direct, int length) {
        ByteBuffer slice = rgba8Direct.duplicate();
        slice.limit(slice.position() + length);
        return TesseraHasher.hashContent(slice);
    }

    /**
     * Reads a cached compressed atlas, scoped to a specific {@link CompressedFormat}.
     *
     * <p>The cache key is content-hash-based (see {@link #hashHex}), which only
     * covers pixel data -- it says nothing about which GL format the caller
     * wants that content encoded to. The same RGBA8 pixels can legitimately
     * be requested as BC1 for one atlas bucket and BC7 for another (e.g. a
     * sprite whose opaque/alpha classification differs between mod-added
     * variants sharing identical pixels), so {@code format} is threaded
     * through both the read and write paths and is checked against what's
     * on disk before a hit is returned -- a format mismatch is treated as a
     * cache miss, never as a silently-wrong-format hit.
     */
    public Optional<CachedAtlas> read(String hashHex, CompressedFormat format) throws IOException {
        Path file = fileFor(hashHex, format);
        if (!on || !Files.isRegularFile(file)) {
            return Optional.empty();
        }

        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            if (channel.size() < HEADER_BYTES) {
                return Optional.empty();
            }

            ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            while (header.hasRemaining()) {
                if (channel.read(header) < 0) {
                    // Truncated file, shorter than its own declared header
                    // size -- treat as a miss rather than reading a
                    // partially zero-filled header.
                    return Optional.empty();
                }
            }
            header.flip();

            byte[] magic = new byte[MAGIC.length];
            header.get(magic);
            if (!java.util.Arrays.equals(magic, MAGIC)) {
                return Optional.empty();
            }

            int formatOrdinal = header.getInt();
            if (formatOrdinal != format.ordinal()) {
                // Same content hash, different requested format (or a stale
                // cache file from before format-tagging existed) -- treat as a
                // miss rather than returning bytes in the wrong GL format.
                return Optional.empty();
            }

            int width = header.getInt();
            int height = header.getInt();
            int qualityPreset = header.getInt();
            int payloadLength = header.getInt();
            int storedLength = header.getInt();
            int encoding = header.getInt();

            // Corrupt header guard: negative/oversized lengths would otherwise throw
            // IllegalArgumentException from allocateDirect, or allocate garbage sizes.
            if (payloadLength <= 0 || storedLength <= 0 || width <= 0 || height <= 0
                    || (encoding != PAYLOAD_RAW && encoding != PAYLOAD_CELERIS)
                    || (encoding == PAYLOAD_RAW && storedLength != payloadLength)
                    || channel.size() < (long) HEADER_BYTES + storedLength) {
                return Optional.empty();
            }

            ByteBuffer payload = ByteBuffer.allocateDirect(storedLength).order(ByteOrder.LITTLE_ENDIAN);
            while (payload.hasRemaining()) {
                if (channel.read(payload) < 0) {
                    // Truncated mid-read (e.g. concurrent external
                    // modification of the cache file) -- treat as a miss
                    // rather than spinning forever or returning a
                    // partially-filled buffer.
                    return Optional.empty();
                }
            }
            payload.flip();

            if (encoding == PAYLOAD_CELERIS) {
                payload = CacheCodec.decompress(payload, payloadLength);
                if (payload == null) {
                    return Optional.empty(); // does not decode: recompress and overwrite
                }
            }

            touch(file); // refresh LRU position for prune()
            return Optional.of(new CachedAtlas(width, height, qualityPreset, payload));
        }
    }

    // False Positive
    @SuppressWarnings("ResultOfMethodCallIgnored")
    public void write(String hashHex, CompressedFormat format, int width, int height, int qualityPreset, ByteBuffer compressedBlocks) throws IOException {
        if (!on) {
            return;
        }
        Files.createDirectories(cacheDirectory);

        int payloadLength = compressedBlocks.remaining();
        // Block data is mostly runs of identical or empty blocks: store it compressed when that is smaller.
        ByteBuffer packed = CacheCodec.compress(compressedBlocks);
        ByteBuffer stored = packed != null ? packed : compressedBlocks.duplicate();
        int storedLength = stored.remaining();
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        header.put(MAGIC);
        header.putInt(format.ordinal());
        header.putInt(width);
        header.putInt(height);
        header.putInt(qualityPreset);
        header.putInt(payloadLength);
        header.putInt(storedLength);
        header.putInt(packed != null ? PAYLOAD_CELERIS : PAYLOAD_RAW);
        header.flip();

        // Gathering write: header + payload straight from the (direct) block buffer,
        // instead of first copying the whole payload into a heap staging buffer.
        ByteBuffer[] parts = {header, stored};
        long total = (long) HEADER_BYTES + storedLength;

        Path tempFile = Files.createTempFile(cacheDirectory, hashHex, ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(tempFile,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                long written = 0;
                while (written < total) {
                    written += channel.write(parts);
                }
            }
            Files.move(tempFile, fileFor(hashHex, format), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.deleteIfExists(tempFile);
            throw e;
        }
    }


    /** One level of a cached chain: its size and its encoded blocks. */
    public record ChainLevel(int width, int height, ByteBuffer blocks) {
    }

    /**
     * Reads a whole mip chain stored under an atlas fingerprint. Any mismatch (format, quality,
     * a damaged or truncated file) is a miss.
     */
    public Optional<java.util.List<ChainLevel>> readChain(String key, CompressedFormat format, int qualityPreset) throws IOException {
        return readChain(fileFor(key, format), format, qualityPreset);
    }

    /** One of {@link #chains}, whose names say what they were encoded with. */
    public Optional<java.util.List<ChainLevel>> readChain(Path file, CompressedFormat format) throws IOException {
        return readChain(file, format, ANY_QUALITY);
    }

    private Optional<java.util.List<ChainLevel>> readChain(Path file, CompressedFormat format, int qualityPreset) throws IOException {
        if (!on || !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        ByteBuffer all = readDirect(file);
        if (all.remaining() < CHAIN_MAGIC.length + Integer.BYTES * 6) {
            return Optional.empty();
        }
        byte[] magic = new byte[CHAIN_MAGIC.length];
        all.get(magic);
        if (!java.util.Arrays.equals(magic, CHAIN_MAGIC)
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
                || all.remaining() < levelCount * Integer.BYTES * 3 + storedLength) {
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
            payload = CacheCodec.decompress(stored, payloadLength);
            if (payload == null) {
                return Optional.empty();
            }
        }
        java.util.List<ChainLevel> levels = new java.util.ArrayList<>(levelCount);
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
    public java.util.List<Path> chains(CompressedFormat format, String like, int most) throws IOException {
        if (!on || !Files.isDirectory(cacheDirectory)) {
            return java.util.List.of();
        }
        java.util.Map<Path, Long> used = new java.util.HashMap<>();
        try (java.util.stream.Stream<Path> files = Files.list(cacheDirectory)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (name.contains(like) && name.endsWith(format.fileExtension())) {
                    used.put(file, Files.getLastModifiedTime(file).toMillis());
                }
            }
        }
        return used.entrySet().stream().sorted(java.util.Map.Entry.<Path, Long>comparingByValue().reversed()).limit(most)
                .map(java.util.Map.Entry::getKey).toList();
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
            if (!java.util.Arrays.equals(magic, NOTES_MAGIC) || length <= 0 || length > at) {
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
            ByteBuffer all = ByteBuffer.allocateDirect(Math.toIntExact(channel.size())).order(ByteOrder.LITTLE_ENDIAN);
            while (all.hasRemaining() && channel.read(all) >= 0) {
                // until it is full or the file ends
            }
            return all.flip();
        }
    }

    /** One level to store: its size, and its bytes in as many pieces as they come in. */
    public record ChainPart(int width, int height, java.util.List<ByteBuffer> pieces) {
    }

    /** Stores a whole mip chain under an atlas fingerprint (all levels in one file). */
    public void writeChain(String key, CompressedFormat format, int qualityPreset, java.util.List<ChainLevel> levels) throws IOException {
        writeChain(key, format, qualityPreset, levels, null);
    }

    /** @param notes to go after it, for {@link #readNotes}; null for none */
    public void writeChain(String key, CompressedFormat format, int qualityPreset, java.util.List<ChainLevel> levels, ByteBuffer notes)
            throws IOException {
        writeParts(key, format, qualityPreset, levels.stream()
                .map(level -> new ChainPart(level.width(), level.height(), java.util.List.of(level.blocks()))).toList(), notes);
    }

    /** {@link #writeChain} of levels in pieces; {@link #readChain} gives each level back whole. */
    public void writeParts(String key, CompressedFormat format, int qualityPreset, java.util.List<ChainPart> levels) throws IOException {
        writeParts(key, format, qualityPreset, levels, null);
    }

    private void writeParts(String key, CompressedFormat format, int qualityPreset, java.util.List<ChainPart> levels, ByteBuffer notes)
            throws IOException {
        if (!on) {
            return;
        }
        Files.createDirectories(cacheDirectory);
        long total = 0;
        java.util.List<ByteBuffer> blocks = new java.util.ArrayList<>();
        int[] lengths = new int[levels.size()];
        for (int i = 0; i < lengths.length; i++) {
            for (ByteBuffer piece : levels.get(i).pieces()) {
                blocks.add(piece.duplicate());
                lengths[i] = Math.addExact(lengths[i], piece.remaining());
            }
            total += lengths[i];
        }
        int payloadLength = Math.toIntExact(total);
        ByteBuffer packed = CacheCodec.compress(blocks, payloadLength);
        // Not smaller compressed: the levels go to the file as they are, one after the other.
        java.util.List<ByteBuffer> parts = new java.util.ArrayList<>(packed != null ? java.util.List.of(packed) : blocks);
        ByteBuffer header = ByteBuffer.allocate(CHAIN_MAGIC.length + Integer.BYTES * 6 + levels.size() * Integer.BYTES * 3)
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

        Path tempFile = Files.createTempFile(cacheDirectory, key, ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(tempFile, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer[] sources = parts.toArray(new ByteBuffer[0]);
                // A gathering write takes a limited number of buffers at a time, in order.
                for (int first = 0; first < sources.length; ) {
                    channel.write(sources, first, Math.min(sources.length - first, 1024));
                    while (first < sources.length && !sources[first].hasRemaining()) {
                        first++;
                    }
                }
            }
            Files.move(tempFile, fileFor(key, format), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.deleteIfExists(tempFile);
            throw e;
        }
    }

    /** Default on-disk cap; override with {@code -Dtessera.cache.maxMB=N}. */
    private static final long DEFAULT_MAX_BYTES = 512L * 1024 * 1024;
    private static final long STALE_TMP_MILLIS = 60L * 60 * 1000;

    /** Shows the folder in the system's file manager. */
    public void openFolder() {
        try {
            Files.createDirectories(cacheDirectory);
            net.bichal.mods.tessera.compat.TesseraCompat.openFolder(cacheDirectory);
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger("Tessera").warn("Could not open {}", cacheDirectory, e);
        }
    }

    /** What the entries take on disk. */
    public long sizeBytes() {
        long total = 0;
        try (java.util.stream.Stream<Path> files = Files.list(cacheDirectory)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (java.util.Arrays.stream(CompressedFormat.values()).anyMatch(format -> name.endsWith(format.extension))) {
                    total += Files.size(file);
                }
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            return total; // no folder yet, or an entry just deleted
        }
        return total;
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
        java.util.List<Entry> entries = new java.util.ArrayList<>();
        long now = System.currentTimeMillis();
        long total = 0L;
        try (java.util.stream.Stream<Path> files = Files.list(cacheDirectory)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String name = p.getFileName().toString();
                try {
                    long mtime = Files.getLastModifiedTime(p).toMillis();
                    if (name.endsWith(".tmp")) {
                        if (now - mtime > STALE_TMP_MILLIS) {
                            Files.deleteIfExists(p);
                        }
                        continue;
                    }
                    if (java.util.Arrays.stream(CompressedFormat.values()).noneMatch(f -> name.endsWith(f.extension))) {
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
        if (total <= maxBytes) {
            return;
        }
        entries.sort(java.util.Comparator.comparingLong(Entry::mtime));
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
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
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
     * in-header discriminator checked by {@link #read}.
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

    public record CachedAtlas(int width, int height, int qualityPreset, ByteBuffer compressedBlocks) {
    }
}
