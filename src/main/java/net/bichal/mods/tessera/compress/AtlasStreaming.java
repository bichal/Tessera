package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver.CompressedAtlas;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver.CompressedLevel;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;

/**
 * {@code mipStreaming}: VRAM for the detail that can be seen, and no other, as the texture streaming of game engines.
 *
 * <p>A block of a 512x pack only shows all of its texels from closer than two blocks. So the block atlas starts at a
 * lower mip level, where its sprites have {@link #RESIDENT} texels or a few more, and the levels before that wait in a
 * file. A pool, a texture of a fixed size, has those of the sprites that are near. The shaders that filter the atlas
 * ({@link FilterShaders}) read a sprite's first levels from there, and fade to them once they have arrived.
 *
 * <p>Which ones that are, the GPU says: every few ticks the vertex shaders of blocks and items note the sprites of the
 * vertices that are close enough ({@link AnimationShaders#patchVertices}) in a buffer that is read back without
 * waiting for it. Nothing has to know about models, connected textures or other mods. It costs nothing in the fragment
 * shaders, where writing would keep the GPU from skipping what is hidden.
 *
 * <p>Animated sprites have no more than the atlas has: their frames change too often to be moved about.
 */
public final class AtlasStreaming {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasStreaming");
    /** What F3 and the VRAM budget file the pool under. */
    private static final String STATS_KEY = "mip streaming";

    /** The atlas starts at the level where most of its sprites have this many texels across. */
    private static final int RESIDENT = 64;
    /** The pool's squares are this large at least; it is also the unit of their places in the shaders. */
    static final int UNIT = 16;
    private static final int MAX_IDS = 65535;
    /** Sprites being read from the file at once, and what one tick may send to the GPU. */
    private static final int MAX_LOADS = 48, MAX_BYTES_PER_TICK = 8 << 20;
    /** Ticks a sprite stays after it was last seen near; then its place may be taken. */
    private static final int KEEP_TICKS = 40;
    /** Of a mip level, in 32nds, per tick: how fast new detail fades in. */
    private static final int FADE = 16;
    /** From asking what is near until it is there and has faded in. */
    private static final int LEAD_TICKS = 15;
    /** Sprites are asked for from this much further away than they show their first texels. */
    private static final double AHEAD = 1.25;

    private AtlasStreaming() {
    }

    // ---- whether ----

    /** What the settings ask for. Any thread. */
    static boolean wanted() {
        return Config.get(Config.MIP_STREAMING) && !Config.get(Config.EVERYTHING_ON_GPU) && !Config.get(Config.DISABLE_NATIVE_COMPRESSION)
                && AtlasShaders.possibleHere() && AtlasShaders.drawTheBlocks();
    }

    private static Streamed streamed;

    /** The mip level a compressed atlas's texture begins with: 0 unless it is streamed. Render thread. */
    static int firstLevel(int glId) {
        return streamed != null && streamed.glId == glId ? streamed.first : 0;
    }

    public static boolean active() {
        return streamed != null;
    }

    /** The game's object for the streamed texture (1.21.6+), which sets its own idea of the first level whenever it binds it. */
    public static int hiddenLevels(Object gpuTexture) {
        return streamed != null && streamed.gpuTexture == gpuTexture ? streamed.first : 0;
    }

    // ---- what to stream ----

    /**
     * A sprite and its levels in the file, one after the other.
     *
     * @param x    left edge of its content in the atlas, as {@code y}
     * @param size of the square it takes in the pool
     */
    record Tile(int id, int x, int y, int width, int height, int size, long offset, int bytes) {
    }

    /** An atlas split in two: the levels the texture keeps, and the others in a file. */
    static final class Prepared {
        final CompressedAtlas rest;
        /** All of it, should streaming not start after all. */
        final CompressedAtlas whole;
        final int first;
        private final List<Tile> tiles;
        private final FileChannel file;

        private Prepared(CompressedAtlas whole, CompressedAtlas rest, int first, List<Tile> tiles, FileChannel file) {
            this.whole = whole;
            this.rest = rest;
            this.first = first;
            this.tiles = tiles;
            this.file = file;
        }

        void discard() {
            close(file);
        }
    }

    /** Split, and not streamed yet. */
    private static Prepared waiting;

    /** False, and discarded, when it is an earlier reload's that took longer. */
    private static synchronized boolean waiting(Prepared next, BooleanSupplier current) {
        if (!current.getAsBoolean()) {
            next.discard();
            return false;
        }
        reloading();
        waiting = next;
        return true;
    }

    /** The block atlas is made anew: what waits is of the one before. */
    public static synchronized void reloading() {
        if (waiting != null) {
            waiting.discard();
            waiting = null;
        }
    }

    private static synchronized boolean taken(Prepared prepared) {
        boolean still = waiting == prepared;
        waiting = still ? null : waiting;
        return still;
    }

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
     * Splits an encoded atlas, or null when all of it is to be uploaded. Writes a file the size of what is left out: not
     * on the render thread.
     *
     * @param current false once another atlas has taken its place
     */
    static Prepared prepare(CompressedAtlas atlas, Collection<TextureAtlasSprite> sprites, BooleanSupplier current) {
        Target target = atlas.target();
        List<TextureAtlasSprite> still = sprites.stream().filter(sprite -> !TesseraCompat.isAnimated(sprite.contents())).toList();
        int first = firstLevel(still.stream().mapToInt(sprite -> Math.max(sprite.contents().width(), sprite.contents().height())).toArray(),
                atlas.requestedMaxLevel());
        if (first == 0 || target.blockWidth() != 4 || atlas.levels().size() != atlas.requestedMaxLevel() + 1
                || atlas.levels().stream().anyMatch(level -> level.compressedBlocks() == null || !level.compressedBlocks().isDirect())) {
            LOGGER.info("{} is not streamed: its textures are not large enough, or it has no mipmaps.", atlas.atlasLocation());
            return null;
        }
        long left = atlas.levels().stream().filter(level -> level.level() < first).mapToLong(CompressedLevel::bytes).sum();
        if (left <= poolBytes()) {
            LOGGER.info("{} is not streamed: all of its detail ({} MB) takes no more than the pool would ({} MB).", atlas.atlasLocation(),
                    left >> 20, poolBytes() >> 20);
            return null;
        }
        int align = 4 << first - 1; // whole blocks at each of the levels
        List<Tile> tiles = new ArrayList<>();
        long offset = 0;
        for (TextureAtlasSprite sprite : still) {
            int padding = TesseraCompat.padding(sprite), x = sprite.getX() + padding, y = sprite.getY() + padding;
            int width = sprite.contents().width(), height = sprite.contents().height();
            if ((x | y | width | height) % align != 0 || tiles.size() == MAX_IDS) {
                continue;
            }
            long bytes = 0;
            for (int level = 0; level < first; level++) {
                bytes += target.levelBytes(width >> level, height >> level);
            }
            int size = Math.max(UNIT, Integer.highestOneBit(2 * Math.max(width, height) - 1));
            tiles.add(new Tile(tiles.size() + 1, x, y, width, height, size, offset, (int) bytes));
            offset += bytes;
        }
        FileChannel file = null;
        try {
            long start = System.nanoTime();
            file = open();
            write(file, tiles, atlas, first);
            LOGGER.info("{}: the first {} mip levels of {} textures wait in a file ({} MB, written in {} ms).", atlas.atlasLocation(), first,
                    tiles.size(), offset >> 20, (System.nanoTime() - start) / 1_000_000);
        } catch (IOException e) {
            LOGGER.warn("{} is not streamed: its detail could not be written to a file", atlas.atlasLocation(), e);
            close(file);
            return null;
        }
        List<CompressedLevel> rest = atlas.levels().stream().filter(level -> level.level() >= first).toList();
        Prepared prepared = new Prepared(atlas, new CompressedAtlas(atlas.atlasLocation(), target, rest, atlas.requestedMaxLevel(),
                atlas.retainedRgba(), atlas.encoding()), first, tiles, file);
        return waiting(prepared, current) ? prepared : null;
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

    private static void close(FileChannel file) {
        if (file != null) {
            try {
                file.close();
            } catch (IOException e) {
                LOGGER.debug("Closing a streaming file failed", e);
            }
        }
    }

    private static void write(FileChannel file, List<Tile> tiles, CompressedAtlas atlas, int first) throws IOException {
        int blockBytes = atlas.target().bytesPerBlock();
        ByteBuffer buffer = MemoryUtil.memAlloc(Math.max(4 << 20, tiles.stream().mapToInt(Tile::bytes).max().orElse(0)));
        try {
            for (Tile tile : tiles) {
                if (buffer.remaining() < tile.bytes()) {
                    drain(file, buffer);
                }
                for (int level = 0; level < first; level++) {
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

    private static long poolBytes() {
        return (long) Config.get(Config.STREAMING_POOL_MB) << 20;
    }

    // ---- streaming it ----

    /** Before the atlas's texture loses its first levels. False when it has to keep them. Render thread. */
    static boolean start(Prepared prepared, int glId, Object gpuTexture) {
        release();
        if (!taken(prepared)) {
            return false;
        }
        try {
            streamed = new Streamed(prepared, glId, gpuTexture);
        } catch (RuntimeException e) {
            Health.report(Module.STREAMING, "it cannot start", e); // the atlas is uploaded whole
            prepared.discard();
            return false;
        }
        streamed.bind();
        return true;
    }

    /** Whether the shaders and the driver can. Render thread. */
    static boolean ready() {
        return AtlasShaders.streams() && TextureFiltering.active();
    }

    static void release() {
        if (streamed != null) {
            Streamed old = streamed;
            streamed = null;
            old.release();
        }
    }

    /** Once per client tick. */
    public static void tick() {
        if (streamed != null) {
            streamed.tick();
        }
    }

    /** What is wrong with where things go in the pool, or null: no two squares may share a texel, and all have to come back. */
    public static String check() {
        BuddyPool pool = new BuddyPool(64, 64, 8, 32);
        boolean[] taken = new boolean[64];
        int[] sizes = {8, 32, 16, 8, 16, 32};
        long[] squares = new long[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            squares[i] = pool.take(sizes[i]);
            for (int cell = 0; cell < sizes[i] / 8 * (sizes[i] / 8); cell++) {
                int at = (BuddyPool.y(squares[i]) / 8 + cell / (sizes[i] / 8)) * 8 + BuddyPool.x(squares[i]) / 8 + cell % (sizes[i] / 8);
                if (squares[i] < 0 || taken[at]) {
                    return "two textures would share a place in the pool";
                }
                taken[at] = true;
            }
        }
        for (int i = 0; i < sizes.length; i++) {
            pool.give(squares[i], sizes[i]);
        }
        for (int i = 0; i < 4; i++) {
            if (pool.take(32) < 0) {
                return "the pool loses room";
            }
        }
        return null;
    }

    /** For F3, or null. */
    public static String description() {
        Streamed now = streamed;
        return now == null ? null : String.format("%d textures in full, %.1f of %d MB", now.resident, now.residentBytes / 1048576.0,
                now.poolBytes >> 20);
    }

    /** The self-test's: has these sprites loaded now, waiting for the file, and says how many are. */
    public static int loadNow(Collection<TextureAtlasSprite> sprites) {
        return streamed == null ? 0 : streamed.loadNow(sprites);
    }

    /** The self-test's: runs {@code draw} while the vertex shaders note what is near, and says which sprites those were. */
    public static List<Integer> seenBy(Runnable draw) {
        return streamed.seenBy(draw);
    }

    public static int idOf(TextureAtlasSprite sprite) {
        int padding = TesseraCompat.padding(sprite);
        return streamed.tiles.stream().filter(tile -> tile.x() == sprite.getX() + padding && tile.y() == sprite.getY() + padding)
                .mapToInt(Tile::id).findFirst().orElse(0);
    }

    /** Where a tile is on its way. */
    private static final class Place {
        long square = -1;
        boolean arrived;
        /** The finest level it shows, in 32nds: falls to 0 once it has arrived. */
        int least;
        int lastWanted;
    }

    /** Blocks read from the file. */
    private record Loaded(Tile tile, ByteBuffer blocks) {
    }

    private static final class Streamed {
        final int glId, first;
        final Object gpuTexture;
        final List<Tile> tiles;
        final long poolBytes;
        private final Target target;
        private final FileChannel file;
        private final Place[] places;
        private final BuddyPool pool;
        private final int poolTexture, detailTexture, cell;
        private final ConcurrentLinkedQueue<Loaded> arrived = new ConcurrentLinkedQueue<>();
        private final List<Tile> fading = new ArrayList<>();
        private volatile boolean closed;
        private int loading, now;
        int resident;
        long residentBytes;

        /** What the vertex shaders write: how far they look, then for each sprite how near it is. */
        private final int wanted, wantedTexture, copy;
        private long fence;
        private int step;
        private final IntBuffer read;

        Streamed(Prepared prepared, int glId, Object gpuTexture) {
            this.glId = glId;
            this.gpuTexture = gpuTexture;
            this.first = prepared.first;
            this.tiles = prepared.tiles;
            this.file = prepared.file;
            this.target = prepared.rest.target();
            this.cell = TextureFiltering.cell();
            this.places = new Place[tiles.size()];
            for (int i = 0; i < places.length; i++) {
                places[i] = new Place();
            }
            // As close to a square as the size allows.
            int largest = tiles.stream().mapToInt(Tile::size).max().orElse(UNIT), limit = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
            long texels = poolBytes() * 3 / 4 / target.bytesPerBlock() * 16;
            int width = Math.max(largest, Math.min(limit, Integer.highestOneBit((int) Math.sqrt(texels))));
            int height = (int) Math.min(limit, texels / width) / largest * largest;
            if (height == 0 || width > limit) {
                throw new IllegalStateException("the pool has no room for a texture of " + largest + " texels");
            }
            this.pool = new BuddyPool(width, height, UNIT, largest);
            long bytes = 0;
            int columns = TextureFiltering.columns(), rows = TextureFiltering.rows();
            poolTexture = GL11.glGenTextures();
            for (int level = 0; level < first; level++) {
                bytes += target.levelBytes(width >> level, height >> level);
            }
            poolBytes = bytes;
            AtlasShaders.fill(poolTexture, AtlasShaders.poolUnit(), () -> {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, first - 1);
                for (int level = 0; level < first; level++) {
                    GL13.nglCompressedTexImage2D(GL11.GL_TEXTURE_2D, level, target.glFormat(), width >> level, height >> level, 0,
                            (int) target.levelBytes(width >> level, height >> level), 0L);
                }
            });
            detailTexture = GL11.glGenTextures();
            ShortBuffer cells = MemoryUtil.memCallocShort(columns * rows * 4);
            try {
                for (int i = 0; i < columns * rows; i++) {
                    cells.put(i * 4 + 2, (short) (first << 8 | first * 32));
                }
                for (Tile tile : tiles) {
                    for (int y = tile.y() / cell; y < (tile.y() + tile.height()) / cell; y++) {
                        for (int x = tile.x() / cell; x < (tile.x() + tile.width()) / cell; x++) {
                            cells.put((y * columns + x) * 4 + 3, (short) tile.id());
                        }
                    }
                }
                AtlasShaders.fill(detailTexture, AtlasShaders.detailUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16UI,
                        columns, rows, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT, cells));
            } finally {
                MemoryUtil.memFree(cells);
            }

            read = MemoryUtil.memCallocInt(tiles.size() + 1);
            wanted = GL15.glGenBuffers();
            copy = GL15.glGenBuffers();
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, wanted);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, read, GL15.GL_DYNAMIC_COPY);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, copy);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, read, GL15.GL_STREAM_READ);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            int before = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
            wantedTexture = GL11.glGenTextures();
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, wantedTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, wanted);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, before);
            // The game's own textures and buffers count less than without Tessera; the pool is what it costs.
            DebugOverlay.recordCompression(STATS_KEY, -poolBytes, poolBytes);
            VramBudgetEngine.recordResident(STATS_KEY, poolBytes);
            LOGGER.info("Streaming the detail of {} textures into a pool of {}x{} ({} MB); the atlas starts at mip level {}.", tiles.size(),
                    width, height, poolBytes >> 20, first);
        }

        /** Nothing else keeps these. */
        void bind() {
            AtlasShaders.bind(AtlasShaders.poolUnit(), poolTexture, TextureFiltering.sampler());
            AtlasShaders.bind(AtlasShaders.detailUnit(), detailTexture, 0);
            GL42.glBindImageTexture(AtlasShaders.IMAGE_UNIT, wantedTexture, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        }

        void tick() {
            now++;
            bind();
            land(MAX_BYTES_PER_TICK);
            fade();
            look();
        }

        // ---- what is near ----

        /** One step a tick: have the shaders write for a tick, copy that, read the copy once the GPU is through. */
        private void look() {
            switch (step) {
                case 0 -> {
                    ask(true);
                    step = 1;
                }
                case 1 -> {
                    collect();
                    step = 2;
                }
                default -> {
                    int state = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0L);
                    if (state != GL32.GL_TIMEOUT_EXPIRED) {
                        GL32.glDeleteSync(fence);
                        fence = 0;
                        step = 0;
                        if (state != GL32.GL_WAIT_FAILED) {
                            fetch();
                            load(wantedTiles());
                        }
                    }
                }
            }
        }

        /**
         * Clears what was written, and says how far to look: half the screen's height in pixels, times what the resident level is off; and
         * above that how far the camera will have gone until what it asks for now has come.
         */
        private void ask(boolean look) {
            IntBuffer nothing = MemoryUtil.memCallocInt(tiles.size() + 1);
            try {
                nothing.put(0, look ? Math.min((int) (Minecraft.getInstance().getWindow().getHeight() / 2.0 * (1 << first) * AHEAD), 0xFFFF)
                        | (int) (lead() * 16) << 16 : 0);
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, wanted);
                GL15.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, nothing);
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            } finally {
                MemoryUtil.memFree(nothing);
            }
        }

        /** Blocks towards where it looks, at the speed it goes. */
        private double lead() {
            net.minecraft.world.entity.Entity camera = Minecraft.getInstance().getCameraEntity();
            return camera == null ? 0 : lead(camera.getX() - camera.xo, camera.getY() - camera.yo, camera.getZ() - camera.zo, camera.getLookAngle());
        }

        double lead(double x, double y, double z, net.minecraft.world.phys.Vec3 look) {
            return Math.max(0, Math.min((x * look.x + y * look.y + z * look.z) * LEAD_TICKS, 64));
        }

        private void collect() {
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, wanted);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, copy);
            GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, read.capacity() * 4L);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            ask(false);
        }

        private void fetch() {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, copy);
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, read);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }

        /** The nearest first. */
        private List<Tile> wantedTiles() {
            List<Tile> near = new ArrayList<>();
            for (Tile tile : tiles) {
                if (read.get(tile.id()) != 0) {
                    places[tile.id() - 1].lastWanted = now;
                    near.add(tile);
                }
            }
            near.sort(Comparator.comparingInt(tile -> -read.get(tile.id())));
            return near;
        }

        // ---- bringing it ----

        private void load(List<Tile> near) {
            for (Tile tile : near) {
                Place place = places[tile.id() - 1];
                if (place.square >= 0) {
                    continue;
                }
                if (loading >= MAX_LOADS) {
                    return;
                }
                place.square = room(tile.size());
                if (place.square < 0) {
                    return; // everything in the pool is near as well
                }
                loading++;
                CompletableFuture.runAsync(() -> {
                    arrived.add(new Loaded(tile, readTile(tile)));
                    if (closed) {
                        drop(); // nobody else will
                    }
                }, TesseraCompat.backgroundExecutor()).exceptionally(failure -> {
                    Health.fail(Module.STREAMING, "a texture could not be read", failure);
                    return null;
                });
            }
        }

        /** A square of the pool; those seen near longest ago give theirs up. */
        private long room(int size) {
            long square = pool.take(size);
            if (square >= 0) {
                return square;
            }
            ArrayDeque<Tile> old = new ArrayDeque<>(tiles.stream().filter(tile -> places[tile.id() - 1].arrived
                            && places[tile.id() - 1].lastWanted < now - KEEP_TICKS)
                    .sorted(Comparator.comparingInt(tile -> places[tile.id() - 1].lastWanted)).toList());
            while (square < 0 && !old.isEmpty()) {
                evict(old.poll());
                square = pool.take(size);
            }
            return square;
        }

        private void evict(Tile tile) {
            Place place = places[tile.id() - 1];
            pool.give(place.square, tile.size());
            place.square = -1;
            place.arrived = false;
            fading.remove(tile);
            resident--;
            residentBytes -= tile.bytes();
            tell(tile);
        }

        /** Null when it cannot be read. Background thread. */
        private ByteBuffer readTile(Tile tile) {
            if (closed) {
                return null;
            }
            ByteBuffer blocks = MemoryUtil.memAlloc(tile.bytes());
            try {
                while (blocks.hasRemaining()) {
                    if (file.read(blocks, tile.offset() + blocks.position()) < 0) {
                        throw new IOException("the file ends early");
                    }
                }
                return blocks.flip();
            } catch (IOException e) {
                MemoryUtil.memFree(blocks);
                if (!closed) {
                    LOGGER.warn("Reading the detail of a texture failed: {}", e.toString());
                }
                return null;
            }
        }

        /** Puts what has been read into the pool. */
        private void land(int most) {
            Loaded loaded;
            while (most > 0 && (loaded = arrived.poll()) != null) {
                loading--;
                Tile tile = loaded.tile();
                Place place = places[tile.id() - 1];
                if (loaded.blocks() == null) {
                    pool.give(place.square, tile.size());
                    place.square = -1;
                    continue;
                }
                most -= tile.bytes();
                ByteBuffer blocks = loaded.blocks();
                AtlasShaders.write(poolTexture, AtlasShaders.poolUnit(), () -> {
                    int at = 0;
                    for (int level = 0; level < first; level++) {
                        int width = tile.width() >> level, height = tile.height() >> level, bytes = (int) target.levelBytes(width, height);
                        GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, level, BuddyPool.x(place.square) >> level,
                                BuddyPool.y(place.square) >> level, width, height, target.glFormat(), blocks.slice(at, bytes));
                        at += bytes;
                    }
                });
                MemoryUtil.memFree(blocks);
                place.arrived = true;
                place.least = first * 32;
                fading.add(tile);
                resident++;
                residentBytes += tile.bytes();
            }
        }

        private void fade() {
            fading.removeIf(tile -> {
                Place place = places[tile.id() - 1];
                place.least = Math.max(0, place.least - FADE);
                tell(tile);
                return place.least == 0;
            });
        }

        /** Tells the shaders where a sprite's detail is, and how much of it to show. */
        private void tell(Tile tile) {
            Place place = places[tile.id() - 1];
            int columns = tile.width() / cell, rows = tile.height() / cell;
            ShortBuffer cells = MemoryUtil.memAllocShort(columns * rows * 4);
            try {
                short x = (short) (place.arrived ? BuddyPool.x(place.square) / UNIT + 1 : 0);
                short y = (short) (place.arrived ? BuddyPool.y(place.square) / UNIT : 0);
                short level = (short) (first << 8 | (place.arrived ? place.least : first * 32));
                for (int i = 0; i < columns * rows; i++) {
                    cells.put(x).put(y).put(level).put((short) tile.id());
                }
                cells.flip();
                AtlasShaders.write(detailTexture, AtlasShaders.detailUnit(), () -> GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0,
                        tile.x() / cell, tile.y() / cell, columns, rows, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT, cells));
            } finally {
                MemoryUtil.memFree(cells);
            }
        }

        // ---- the self-test ----

        int loadNow(Collection<TextureAtlasSprite> sprites) {
            List<Tile> all = new ArrayList<>();
            for (TextureAtlasSprite sprite : sprites) {
                int id = idOf(sprite);
                if (id > 0) {
                    all.add(tiles.get(id - 1));
                    places[id - 1].lastWanted = now;
                }
            }
            for (int tries = 0; tries < 2000 && !all.stream().allMatch(tile -> places[tile.id() - 1].arrived && places[tile.id() - 1].least == 0); tries++) {
                load(all);
                land(Integer.MAX_VALUE);
                fade();
                if (loading > 0) {
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
                }
            }
            bind();
            return (int) all.stream().filter(tile -> places[tile.id() - 1].arrived).count();
        }

        List<Integer> seenBy(Runnable draw) {
            if (fence != 0) {
                GL32.glDeleteSync(fence);
                fence = 0;
            }
            ask(true);
            bind();
            draw.run();
            collect();
            GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 5_000_000_000L);
            GL32.glDeleteSync(fence);
            fence = 0;
            step = 0;
            fetch();
            return wantedTiles().stream().map(Tile::id).toList();
        }

        // ---- the end ----

        /** Frees what has been read and not used. Any thread. */
        private void drop() {
            for (Loaded loaded; (loaded = arrived.poll()) != null; ) {
                if (loaded.blocks() != null) {
                    MemoryUtil.memFree(loaded.blocks());
                }
            }
        }

        void release() {
            closed = true;
            close(file);
            drop();
            if (fence != 0) {
                GL32.glDeleteSync(fence);
            }
            MemoryUtil.memFree(read);
            GL42.glBindImageTexture(AtlasShaders.IMAGE_UNIT, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
            GL11.glDeleteTextures(new int[]{poolTexture, detailTexture, wantedTexture});
            GL15.glDeleteBuffers(new int[]{wanted, copy});
            TextureFiltering.bindEmptyDetail();
            DebugOverlay.resetAtlas(STATS_KEY);
            VramBudgetEngine.recordResident(STATS_KEY, -1);
        }
    }
}
