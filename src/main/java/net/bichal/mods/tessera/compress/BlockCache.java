package net.bichal.mods.tessera.compress;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Encoded blocks by a 64-bit key, up to a number of bytes: the least recently used go first. Bounded by
 * size and not by count, since a frame of a high-resolution pack takes hundreds of times what a vanilla
 * one does. Not thread-safe.
 */
final class BlockCache {

    private final long maxBytes;
    private final Map<Long, ByteBuffer> blocks = new LinkedHashMap<>(256, 0.75f, true);
    private long bytes;

    BlockCache(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    ByteBuffer get(long key) {
        return blocks.get(key);
    }

    void put(long key, ByteBuffer value) {
        ByteBuffer previous = blocks.put(key, value);
        bytes += value.remaining() - (previous != null ? previous.remaining() : 0);
        var oldest = blocks.values().iterator();
        // The entry just added is the last one: it stays even when it is over the limit on its own.
        while (bytes > maxBytes && blocks.size() > 1) {
            bytes -= oldest.next().remaining();
            oldest.remove();
        }
    }

    void clear() {
        blocks.clear();
        bytes = 0;
    }

    long bytes() {
        return bytes;
    }
}
