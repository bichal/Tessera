package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * What lies around the camera: for {@code groundTransitions} which ground, for the shaders to draw that of the next block, and for
 * {@code surfaceRelief} where there is nothing, for a block's outline to have relief. An engine paints its terrain with a map of materials; here it is a texture of 128x64x128 blocks that goes with the camera, each block at its place
 * modulo the size, so that only what comes into it has to be written. Render thread, a few sections of the world per tick.
 */
public final class GroundMap {

    private static final int SIDE = 128, HEIGHT = 64, COLUMNS = SIDE / 16, LAYERS = HEIGHT / 16;
    private static final int SECTIONS = COLUMNS * LAYERS * COLUMNS;
    /** Per tick: of those that are not there yet, and of those that are, in turn. */
    private static final int NEW = 16, AGAIN = 2;
    /** In the second number of a block, over the colour of its ground: nothing in it can be seen through a block next to it. */
    static final int OPEN = 1 << 24;
    /** Sections that may be missing at the edges without the shaders having to wait. */
    private static final int MISSING = 64;

    /** @param cell of its texture in the map of the sprites, from 1 on */
    private record Ground(int cell, boolean grass) {
    }

    private static boolean running;
    private static int missing = SECTIONS;
    /** Whether all of it was there once, in this world: until then the texture may hold anything. */
    private static boolean whole;
    private static Map<Block, Ground> grounds = Map.of();
    private static final Map<BlockState, Boolean> OPENINGS = new IdentityHashMap<>();
    private static int texture;
    private static boolean filled;
    private static ClientLevel level;
    /** The section of the world each part of the texture has; MIN_VALUE for none. */
    private static final long[] HAS = new long[SECTIONS];
    private static int turn;
    /** Those with a block that changed. */
    private static final Deque<Long> CHANGED = new ArrayDeque<>();
    /** Parts of the window from its middle outwards. */
    private static final int[] ORDER = order();
    private static final IntBuffer DATA = MemoryUtil.memCallocInt(16 * 16 * 16 * 2);

    private GroundMap() {
    }

    private static int[] order() {
        Integer[] all = new Integer[SECTIONS];
        Arrays.setAll(all, i -> i);
        Arrays.sort(all, Comparator.comparingDouble(i -> {
            double x = i % COLUMNS - COLUMNS / 2 + 0.5, z = i / COLUMNS % COLUMNS - COLUMNS / 2 + 0.5, y = i / (COLUMNS * COLUMNS) - LAYERS / 2 + 0.5;
            return x * x + y * y + z * z;
        }));
        return Arrays.stream(all).mapToInt(i -> i).toArray();
    }

    /** The block atlas is in use, and {@code cells} tells where in the map of its sprites each texture is, or null. */
    static void start(Map<Block, String> textures, Function<String, Integer> cells) {
        Map<Block, Ground> found = new IdentityHashMap<>();
        textures.forEach((block, name) -> {
            boolean grass = name.endsWith("#grass");
            Integer cell = cells.apply(grass ? name.substring(0, name.length() - 6) : name);
            if (cell != null) {
                found.put(block, new Ground(cell + 1, grass));
            }
        });
        grounds = found;
        running = true;
        forget();
        if (texture == 0) {
            bindEmpty();
        }
        if (!filled) {
            filled = true;
            ShaderUnits.write3D(texture, ShaderUnits.groundUnit(), () -> GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_RG32UI,
                    SIDE, HEIGHT, SIDE, 0, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_INT, 0L));
        }
    }

    /** Nothing in the texture is of use any more. */
    private static void forget() {
        whole = false;
        missing = SECTIONS;
        Arrays.fill(HAS, Long.MIN_VALUE);
        CHANGED.clear();
    }

    static void stop() {
        running = false;
        forget();
        grounds = Map.of();
        level = null;
        OPENINGS.clear();
        if (filled) {
            filled = false;
            empty(); // 8 MB, which may not be asked for again
        }
    }

    /** Whether nearly all that is around the camera is in the texture; what has been there before may be until then. */
    static boolean ready() {
        return running && whole && missing <= MISSING;
    }

    static void bindEmpty() {
        texture = GL11.glGenTextures();
        empty();
    }

    private static void empty() {
        ShaderUnits.write3D(texture, ShaderUnits.groundUnit(), () -> {
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_RG32UI, 1, 1, 1, 0, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_INT, new int[]{0, 0});
        });
    }

    static void bind() {
        ShaderUnits.bind3D(ShaderUnits.groundUnit(), texture);
    }

    // ---- the world ----

    /** A block of the world has changed. Any thread. */
    public static void changed(BlockPos pos) {
        if (!running || !Minecraft.getInstance().isSameThread()) {
            return; // it comes round again
        }
        Health.guard(Module.SHADERS, () -> noted(pos));
    }

    private static void noted(BlockPos pos) {
        changed(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        if ((pos.getY() & 15) == 0 && !grounds.isEmpty()) {
            changed(pos.getX() >> 4, (pos.getY() >> 4) - 1, pos.getZ() >> 4); // whether that one's top is covered
        }
    }

    private static void changed(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        if (CHANGED.size() < 64 && !CHANGED.contains(key)) {
            CHANGED.add(key);
        }
    }

    static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel now = running ? minecraft.level : null;
        if (level != now) {
            level = now; // null once a world is left: it would stay in memory for as long as this has it
            forget();
        }
        if (level == null || minecraft.getCameraEntity() == null) {
            return;
        }
        BlockPos camera = minecraft.getCameraEntity().blockPosition();
        int firstX = (camera.getX() >> 4) - COLUMNS / 2 + (camera.getX() >> 3 & 1), firstZ = (camera.getZ() >> 4) - COLUMNS / 2 + (camera.getZ() >> 3 & 1);
        int firstY = (camera.getY() >> 4) - LAYERS / 2 + (camera.getY() >> 3 & 1);
        for (int left = 8; left > 0 && !CHANGED.isEmpty(); left--) {
            long key = CHANGED.poll();
            int x = BlockPos.getX(key), y = BlockPos.getY(key), z = BlockPos.getZ(key);
            if (HAS[slot(x, y, z)] == key) {
                write(x, y, z);
            }
        }
        int left = NEW;
        missing = 0;
        for (int i = 0; i < SECTIONS; i++) {
            int x = firstX + ORDER[i] % COLUMNS, z = firstZ + ORDER[i] / COLUMNS % COLUMNS, y = firstY + ORDER[i] / (COLUMNS * COLUMNS);
            if (HAS[slot(x, y, z)] != BlockPos.asLong(x, y, z)) {
                if (left > 0) {
                    write(x, y, z);
                    left--;
                } else {
                    missing++;
                }
            }
        }
        whole |= missing == 0;
        for (int i = 0; i < AGAIN && left == NEW; i++) {
            turn = (turn + 1) % SECTIONS;
            write(firstX + turn % COLUMNS, firstY + turn / (COLUMNS * COLUMNS), firstZ + turn / COLUMNS % COLUMNS);
        }
    }

    private static int slot(int x, int y, int z) {
        return ((y & LAYERS - 1) * COLUMNS + (z & COLUMNS - 1)) * COLUMNS + (x & COLUMNS - 1);
    }

    private static void write(int x, int y, int z) {
        read(x, y, z);
        HAS[slot(x, y, z)] = BlockPos.asLong(x, y, z);
        ShaderUnits.write3D(texture, ShaderUnits.groundUnit(), () -> GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0,
                (x & COLUMNS - 1) * 16, (y & LAYERS - 1) * 16, (z & COLUMNS - 1) * 16, 16, 16, 16, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_INT, DATA));
    }

    /** A section's blocks: 0 for what is no ground, or is covered, but for {@link #OPEN}. */
    private static void read(int x, int y, int z) {
        MemoryUtil.memSet(DATA, 0);
        LevelChunk chunk = level.hasChunk(x, z) ? level.getChunk(x, z) : null;
        int index = chunk == null ? -1 : level.getSectionIndexFromSectionY(y);
        if (chunk == null) {
            return;
        }
        if (index < 0 || index >= chunk.getSections().length || chunk.getSections()[index].hasOnlyAir()) {
            for (int at = 1; at < DATA.capacity(); at += 2) {
                DATA.put(at, OPEN);
            }
            return;
        }
        LevelChunkSection section = chunk.getSections()[index];
        LevelChunkSection above = index + 1 < chunk.getSections().length ? chunk.getSections()[index + 1] : null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int blockZ = 0; blockZ < 16; blockZ++) {
            for (int blockX = 0; blockX < 16; blockX++) {
                BlockState over = above == null || above.hasOnlyAir() ? null : above.getBlockState(blockX, 0, blockZ);
                for (int blockY = 15; blockY >= 0; blockY--) {
                    BlockState state = section.getBlockState(blockX, blockY, blockZ);
                    int at = ((blockZ * 16 + blockY) * 16 + blockX) * 2;
                    if (state.isAir() || !state.canOcclude() && OPENINGS.computeIfAbsent(state, GroundMap::open)) {
                        DATA.put(at + 1, OPEN);
                    }
                    Ground ground = state.isAir() ? null : grounds.get(state.getBlock());
                    if (ground != null && (over == null || !covers(over))) {
                        int color = 0xFFFFFF;
                        if (ground.grass()) {
                            int rgb = BiomeColors.getAverageGrassColor(level, pos.set(x * 16 + blockX, y * 16 + blockY, z * 16 + blockZ));
                            color = rgb >> 16 & 255 | rgb & 0xFF00 | (rgb & 255) << 16;
                        }
                        DATA.put(at, ground.cell()).put(at + 1, color | DATA.get(at + 1));
                    }
                    over = state;
                }
            }
        }
    }

    /** A plant or a torch, but nothing the game leaves faces of the blocks next to it out for, nor snow, which lies on them. */
    private static boolean open(BlockState state) {
        return state.getFluidState().isEmpty() && !(state.getBlock() instanceof SnowLayerBlock)
                && state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    private static boolean covers(BlockState over) {
        return !over.isAir() && (over.canOcclude() || !over.getFluidState().isEmpty() || over.getBlock() instanceof SnowLayerBlock);
    }
}
