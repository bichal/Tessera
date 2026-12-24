package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.CompressedLevel;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.config.Config;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** The mip levels that a {@link SplitAtlas} leaves out, sprite by sprite, in a file that is deleted once it is closed. */
final class DetailFile {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasStreaming");

    /**
     * A sprite and its levels in the file, one after the other.
     *
     * @param x    left edge of its content in the atlas, as {@code y}
     * @param size of the square it takes in the pool
     */
    record Tile(int id, int x, int y, int width, int height, int size, long offset, int bytes) {
    }

    final List<Tile> tiles;
    private final FileChannel file;

    private DetailFile(List<Tile> tiles, FileChannel file) {
        this.tiles = tiles;
        this.file = file;
    }

    /** Writes the first {@code levels} levels of the sprites. Not on the render thread. */
    static DetailFile write(List<Tile> tiles, CompressedAtlas atlas, int levels) throws IOException {
        DetailFile detail = new DetailFile(tiles, open());
        try {
            write(detail.file, tiles, atlas, levels);
            return detail;
        } catch (Throwable t) {
            detail.close();
            throw t;
        }
    }

    /** Reads the levels of a tile; fails when the file ends early or has been closed. Any thread. */
    void read(Tile tile, ByteBuffer blocks) throws IOException {
        while (blocks.hasRemaining()) {
            if (file.read(blocks, tile.offset() + blocks.position()) < 0) {
                throw new IOException("the file ends early");
            }
        }
    }

    void close() {
        try {
            file.close();
        } catch (IOException e) {
            LOGGER.debug("Closing a streaming file failed", e);
        }
    }

    private static FileChannel open() throws IOException {
        Path directory = Platform.gameDir().resolve(Config.get(Config.CACHE_DIRECTORY)).resolve("streaming");
        Files.createDirectories(directory);
        try (DirectoryStream<Path> old = Files.newDirectoryStream(directory, "*.blocks")) {
            for (Path path : old) {
                if (Files.getLastModifiedTime(path).toMillis() < System.currentTimeMillis() - 86_400_000L) {
                    Files.deleteIfExists(path); // of a game that crashed
                }
            }
        } catch (IOException inUse) {
            LOGGER.debug("Old streaming files stay", inUse);
        }
        Path path = Files.createTempFile(directory, "atlas", ".blocks");
        path.toFile().deleteOnExit();
        return FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE);
    }

    private static void write(FileChannel file, List<Tile> tiles, CompressedAtlas atlas, int levels) throws IOException {
        int blockBytes = atlas.target().bytesPerBlock();
        ByteBuffer buffer = MemoryUtil.memAlloc(Math.max(4 << 20, tiles.stream().mapToInt(Tile::bytes).max().orElse(0)));
        try {
            for (Tile tile : tiles) {
                if (buffer.remaining() < tile.bytes()) {
                    drain(file, buffer);
                }
                for (int level = 0; level < levels; level++) {
                    CompressedLevel from = atlas.levels().get(level);
                    int stride = (from.width() + 3 >> 2) * blockBytes, row = (tile.width() >> level + 2) * blockBytes;
                    long at = (long) (tile.y() >> level + 2) * stride + (tile.x() >> level + 2) * blockBytes;
                    ByteBuffer blocks = from.compressedBlocks();
                    for (int y = 0; y < tile.height() >> level + 2; y++, at += stride) {
                        buffer.put(blocks.slice(Math.toIntExact(blocks.position() + at), row));
                    }
                }
            }
            drain(file, buffer);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static void drain(FileChannel file, ByteBuffer buffer) throws IOException {
        buffer.flip();
        while (buffer.hasRemaining()) {
            file.write(buffer);
        }
        buffer.clear();
    }
}
