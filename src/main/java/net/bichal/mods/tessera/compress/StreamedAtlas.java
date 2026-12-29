package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.DetailFile.Tile;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.LockSupport;

/**
 * The block atlas while {@link AtlasStreaming} streams it: the pool with the first levels of the sprites that are near, the
 * table that tells the shaders where those are, and the buffer in which they say what is near. Render thread, but for the reads.
 */
final class StreamedAtlas {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasStreaming");
    /** What F3 and the VRAM budget file the pool under. */
    private static final String STATS_KEY = "mip streaming";

    /** Sprites being read from the file at once, and what one tick may send to the GPU. */
    private static final int MAX_LOADS = 48, MAX_BYTES_PER_TICK = 8 << 20;
    /** Ticks a sprite stays after it was last seen near; then its place may be taken. */
    private static final int KEEP_TICKS = 40;
    /** Of a mip level, in 32nds, per tick: how fast new detail fades in. */
    private static final int FADE = 16;
    /** Reads of the file that may fail before it is given up: what cannot be read is asked for again and again. */
    private static final int MOST_FAILURES = 3;
    /** From asking what is near until it is there and has faded in. */
    private static final int LEAD_TICKS = 15;
    /** Sprites are asked for from this much further away than they show their first texels. */
    private static final double AHEAD = 1.25;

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

    final int glId, first;
    final Object gpuTexture;
    final List<Tile> tiles;
    final long poolBytes;
    private final Target target;
    private final DetailFile detail;
    private final Place[] places;
    private final BuddyPool pool;
    private final int poolTexture, detailTexture, cell;
    private final ConcurrentLinkedQueue<Loaded> arrived = new ConcurrentLinkedQueue<>();
    private final List<Tile> fading = new ArrayList<>();
    private volatile boolean closed;
    private int loading, now, failures;
    int resident;
    long residentBytes;

    /** What the vertex shaders write: how far they look, then for each sprite how near it is. */
    private final int wanted, wantedTexture, copy;
    private long fence;
    private int step;
    private IntBuffer read;

    StreamedAtlas(SplitAtlas split, int glId, Object gpuTexture) {
        this.glId = glId;
        this.gpuTexture = gpuTexture;
        this.first = split.first();
        this.detail = split.detail(); // and nothing else of it: the blocks of the whole atlas can go once it is uploaded
        this.tiles = detail.tiles;
        this.target = split.rest().target();
        this.cell = TextureFiltering.cell();
        this.places = new Place[tiles.size()];
        for (int i = 0; i < places.length; i++) {
            places[i] = new Place();
        }
        // As close to a square as the size allows.
        int largest = tiles.stream().mapToInt(Tile::size).max().orElse(AtlasStreaming.UNIT), limit = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        long texels = AtlasStreaming.poolBytes() * 3 / 4 / target.bytesPerBlock() * 16;
        int width = Math.max(largest, Math.min(limit, Integer.highestOneBit((int) Math.sqrt(texels))));
        int height = (int) Math.min(limit, texels / width) / largest * largest;
        if (height == 0 || width > limit) {
            throw new IllegalStateException("the pool has no room for a texture of " + largest + " texels");
        }
        this.pool = new BuddyPool(width, height, AtlasStreaming.UNIT, largest);
        long bytes = 0;
        int columns = TextureFiltering.columns(), rows = TextureFiltering.rows();
        for (int level = 0; level < first; level++) {
            bytes += target.levelBytes(width >> level, height >> level);
        }
        poolBytes = bytes;
        poolTexture = GL11.glGenTextures();
        detailTexture = GL11.glGenTextures();
        wantedTexture = GL11.glGenTextures();
        wanted = GL15.glGenBuffers();
        copy = GL15.glGenBuffers();
        GpuCapabilities.clearGlErrors();
        try {
            ShaderUnits.fill(poolTexture, ShaderUnits.poolUnit(), () -> {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, first - 1);
                for (int level = 0; level < first; level++) {
                    GL13.nglCompressedTexImage2D(GL11.GL_TEXTURE_2D, level, target.glFormat(), width >> level, height >> level, 0,
                            (int) target.levelBytes(width >> level, height >> level), 0L);
                }
            });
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
                ShaderUnits.fill(detailTexture, ShaderUnits.detailUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16UI,
                        columns, rows, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT, cells));
            } finally {
                MemoryUtil.memFree(cells);
            }

            read = MemoryUtil.memCallocInt(tiles.size() + 1);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, wanted);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, read, GL15.GL_DYNAMIC_COPY);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, copy);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, read, GL15.GL_STREAM_READ);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            int before = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, wantedTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, wanted);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, before);
            int error = GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) {
                throw new IllegalStateException("the driver does not take the pool (OpenGL error 0x" + Integer.toHexString(error) + ")");
            }
        } catch (Throwable e) {
            release();
            throw e;
        }
        // The game's own textures and buffers count less than without Tessera; the pool is what it costs.
        DebugOverlay.recordCompression(STATS_KEY, -poolBytes, poolBytes);
        VramBudgetEngine.recordResident(STATS_KEY, poolBytes);
        TesseraLogs.detail(LOGGER, "Streaming the detail of {} textures into a pool of {}x{} ({} MB); the atlas starts at mip level {}.", tiles.size(),
                width, height, poolBytes >> 20, first);
    }

    /** Binds what the shaders read and write; nothing else keeps these bound. */
    void bind() {
        ShaderUnits.bind(ShaderUnits.poolUnit(), poolTexture, TextureFiltering.sampler());
        ShaderUnits.bind(ShaderUnits.detailUnit(), detailTexture, 0);
        GL42.glBindImageTexture(ShaderUnits.IMAGE_UNIT, wantedTexture, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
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
        Entity camera = Minecraft.getInstance().getCameraEntity();
        return camera == null ? 0 : lead(camera.getX() - camera.xo, camera.getY() - camera.yo, camera.getZ() - camera.zo, camera.getLookAngle());
    }

    double lead(double x, double y, double z, Vec3 look) {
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
            if (loading >= MAX_LOADS || failures >= MOST_FAILURES) {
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
            detail.read(tile, blocks);
            return blocks.flip();
        } catch (Throwable e) {
            MemoryUtil.memFree(blocks);
            if (!closed) {
                LOGGER.warn("Reading the detail of a texture failed: {}", e.toString());
            }
            if (e instanceof Error err) {
                throw err;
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
                if (++failures == MOST_FAILURES) {
                    Health.fail(Module.STREAMING, "its file cannot be read", null);
                }
                continue;
            }
            most -= tile.bytes();
            ByteBuffer blocks = loaded.blocks();
            try {
                ShaderUnits.write(poolTexture, ShaderUnits.poolUnit(), () -> {
                    int at = 0;
                    for (int level = 0; level < first; level++) {
                        int width = tile.width() >> level, height = tile.height() >> level, bytes = (int) target.levelBytes(width, height);
                        GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, level, BuddyPool.x(place.square) >> level,
                                BuddyPool.y(place.square) >> level, width, height, target.glFormat(), blocks.slice(at, bytes));
                        at += bytes;
                    }
                });
            } finally {
                MemoryUtil.memFree(blocks);
            }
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
            short x = (short) (place.arrived ? BuddyPool.x(place.square) / AtlasStreaming.UNIT + 1 : 0);
            short y = (short) (place.arrived ? BuddyPool.y(place.square) / AtlasStreaming.UNIT : 0);
            short level = (short) (first << 8 | (place.arrived ? place.least : first * 32));
            for (int i = 0; i < columns * rows; i++) {
                cells.put(x).put(y).put(level).put((short) tile.id());
            }
            cells.flip();
            ShaderUnits.write(detailTexture, ShaderUnits.detailUnit(), () -> GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0,
                    tile.x() / cell, tile.y() / cell, columns, rows, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT, cells));
        } finally {
            MemoryUtil.memFree(cells);
        }
    }

    // ---- the self-test ----

    /** The number of a sprite's tile, or 0. */
    int idOf(TextureAtlasSprite sprite) {
        int padding = GameSprites.padding(sprite);
        return tiles.stream().filter(tile -> tile.x() == sprite.getX() + padding && tile.y() == sprite.getY() + padding)
                .mapToInt(Tile::id).findFirst().orElse(0);
    }

    /** See {@link AtlasStreaming#loadNow}. */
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
                LockSupport.parkNanos(1_000_000);
            }
        }
        bind();
        return (int) all.stream().filter(tile -> places[tile.id() - 1].arrived).count();
    }

    /** See {@link AtlasStreaming#seenBy}. */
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
        detail.close();
        drop();
        if (fence != 0) {
            GL32.glDeleteSync(fence);
            fence = 0;
        }
        if (read != null) {
            MemoryUtil.memFree(read);
            read = null;
        }
        GL42.glBindImageTexture(ShaderUnits.IMAGE_UNIT, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        GL11.glDeleteTextures(new int[]{poolTexture, detailTexture, wantedTexture});
        GL15.glDeleteBuffers(new int[]{wanted, copy});
        TextureFiltering.bindEmptyDetail();
        DebugOverlay.resetAtlas(STATS_KEY);
        VramBudgetEngine.recordResident(STATS_KEY, -1);
    }
}
