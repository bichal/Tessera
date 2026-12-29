//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.BitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Per-thread 18x18x18 cache covering {@code [-1..16]^3} around the section being compiled.
 * Unpacks the center section's {@link PalettedContainer} once into a flat {@link BlockState} array
 * (indexed {@code ((lz + 1) * 18 + (ly + 1)) * 18 + (lx + 1)} to match the compile loop) and lazily
 * caches 1-block border states, lightmap values, shade brightness, and AO translucency flags.
 */
public final class SectionBlockCache {

    static final int SIDE = 18;
    static final int PLANE = SIDE * SIDE; // 324 (step for +Z)
    static final int VOLUME = SIDE * SIDE * SIDE; // 5832
    static final int LIGHT_UNSET = Integer.MAX_VALUE;

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();
    private static final BlockState VOID_AIR = Blocks.VOID_AIR.defaultBlockState();

    private static final Direction[] DIRECTIONS = Direction.values();

    /** Stride in {@link #states}/{@link #lights}/{@link #shades} per {@link Direction#get3DDataValue()}. */
    static final int[] DIR_STEP = new int[6];
    static {
        for (Direction d : DIRECTIONS) {
            DIR_STEP[d.get3DDataValue()] = d.getStepZ() * PLANE + d.getStepY() * SIDE + d.getStepX();
        }
    }

    private static final AtomicBoolean TOLD = new AtomicBoolean();
    private static final MethodHandle CHUNKS_GETTER = findArrayField(RenderChunkRegion.class);
    private static final MethodHandle DATA_GETTER = findRecordField(PalettedContainer.class);

    final BlockState[] states = new BlockState[VOLUME];
    final int[] lights = new int[VOLUME];
    final float[] shades = new float[VOLUME];
    /** 0 = unset, 1 = blocks AO corner, 2 = lets AO corner through. */
    final byte[] aoOpen = new byte[VOLUME];

    final float[] shadeOn = new float[6];
    final float[] shadeOff = new float[6];

    private final int[] scratchIds = new int[4096];
    private final BlockState[] scratchPal = new BlockState[256];

    final BlockPos.MutableBlockPos tmpPos = new BlockPos.MutableBlockPos();

    BlockAndTintGetter region;
    int baseX, baseY, baseZ;
    boolean allAir;

    static int idx(int lx, int ly, int lz) {
        return ((lz + 1) * SIDE + (ly + 1)) * SIDE + (lx + 1);
    }

    /** Populates the cache for one section compile. Returns {@code true} if the center section has only air. */
    @SuppressWarnings("unchecked")
    public boolean init(BlockAndTintGetter region, SectionPos sectionPos) {
        this.region = region;
        this.baseX = sectionPos.minBlockX();
        this.baseY = sectionPos.minBlockY();
        this.baseZ = sectionPos.minBlockZ();
        this.allAir = false;

        boolean unpacked = false;
        if (region instanceof RenderChunkRegion rcr && CHUNKS_GETTER != null && DATA_GETTER != null) {
            try {
                Object[] chunks = (Object[]) CHUNKS_GETTER.invokeExact(rcr);
                if (chunks != null && chunks.length > 4 && chunks[4] instanceof FastRenderChunk center && !center.tessera$debug()) {
                    List<PalettedContainer<BlockState>> sections = center.tessera$sections();
                    if (sections == null) {
                        this.allAir = true;
                        return true;
                    }
                    int secIdx = center.tessera$wrapped().getSectionIndex(this.baseY);
                    if (secIdx < 0 || secIdx >= sections.size()) {
                        this.allAir = true;
                        return true;
                    }
                    PalettedContainer<BlockState> container = sections.get(secIdx);
                    if (container == null) {
                        this.allAir = true;
                        return true;
                    }
                    Object rawData = DATA_GETTER.invokeExact(container);
                    if (rawData instanceof PalettedData pd) {
                        BitStorage storage = pd.tessera$storage();
                        Palette<BlockState> palette = (Palette<BlockState>) pd.tessera$palette();
                        if (storage instanceof ZeroBitStorage) {
                            BlockState single = palette.valueFor(0);
                            if (single == AIR || single == CAVE_AIR || single == VOID_AIR) {
                                this.allAir = true;
                                return true;
                            }
                            Arrays.fill(this.states, null);
                            fillCenterUniform(single);
                        } else {
                            Arrays.fill(this.states, null);
                            storage.unpack(this.scratchIds);
                            unpackCenter(palette);
                        }
                        unpacked = true;
                    }
                }
            } catch (Throwable e) {
                slower(e); // each block is asked of the region
            }
        }
        if (!unpacked) {
            Arrays.fill(this.states, null);
        }

        Arrays.fill(this.lights, LIGHT_UNSET);
        Arrays.fill(this.shades, Float.NaN);
        Arrays.fill(this.aoOpen, (byte) 0);
        for (int i = 0; i < 6; i++) {
            Direction d = DIRECTIONS[i];
            int k = d.get3DDataValue();
            this.shadeOn[k] = region.getShade(d, true);
            this.shadeOff[k] = region.getShade(d, false);
        }
        return false;
    }

    public void clearRefs() {
        this.region = null;
    }

    private void fillCenterUniform(BlockState state) {
        BlockState[] dst = this.states;
        for (int lz = 0; lz < 16; lz++) {
            int zOff = (lz + 1) * PLANE;
            for (int ly = 0; ly < 16; ly++) {
                int row = zOff + (ly + 1) * SIDE + 1;
                Arrays.fill(dst, row, row + 16, state);
            }
        }
    }

    private void unpackCenter(Palette<BlockState> palette) {
        BlockState[] dst = this.states;
        int[] ids = this.scratchIds;
        int palSize = palette.getSize();
        if (palSize <= 256) {
            BlockState[] pal = this.scratchPal;
            for (int i = 0; i < palSize; i++) {
                pal[i] = palette.valueFor(i);
            }
            for (int lz = 0; lz < 16; lz++) {
                int dstZ = (lz + 1) * PLANE;
                int srcZ = lz << 4;
                for (int ly = 0; ly < 16; ly++) {
                    int dstRow = dstZ + (ly + 1) * SIDE + 1;
                    int srcRow = (ly << 8) | srcZ;
                    for (int lx = 0; lx < 16; lx++) {
                        dst[dstRow + lx] = pal[ids[srcRow + lx]];
                    }
                }
            }
            Arrays.fill(pal, 0, palSize, null);
        } else {
            for (int lz = 0; lz < 16; lz++) {
                int dstZ = (lz + 1) * PLANE;
                int srcZ = lz << 4;
                for (int ly = 0; ly < 16; ly++) {
                    int dstRow = dstZ + (ly + 1) * SIDE + 1;
                    int srcRow = (ly << 8) | srcZ;
                    for (int lx = 0; lx < 16; lx++) {
                        dst[dstRow + lx] = palette.valueFor(ids[srcRow + lx]);
                    }
                }
            }
        }
    }

    /** Returns the block state at {@code (lx, ly, lz)} in {@code [-1..16]^3}, loading border slots once. */
    public BlockState getState(int index, int lx, int ly, int lz) {
        BlockState st = this.states[index];
        if (st == null) {
            st = this.region.getBlockState(this.tmpPos.set(this.baseX + lx, this.baseY + ly, this.baseZ + lz));
            this.states[index] = st;
        }
        return st;
    }

    /** Cached equivalent of {@code ModelBlockRenderer.Cache.getLightColor(state, region, pos)}. */
    public int getLight(int index, int lx, int ly, int lz) {
        int light = this.lights[index];
        if (light == LIGHT_UNSET) {
            BlockState st = getState(index, lx, ly, lz);
            light = LevelRenderer.getLightColor(this.region, st, this.tmpPos.set(this.baseX + lx, this.baseY + ly, this.baseZ + lz));
            this.lights[index] = light;
        }
        return light;
    }

    /** Cached equivalent of {@code ModelBlockRenderer.Cache.getShadeBrightness(state, region, pos)}. */
    public float getShadeBrightness(int index, int lx, int ly, int lz) {
        float sh = this.shades[index];
        if (Float.isNaN(sh)) {
            BlockState st = getState(index, lx, ly, lz);
            sh = st.getShadeBrightness(this.region, this.tmpPos.set(this.baseX + lx, this.baseY + ly, this.baseZ + lz));
            this.shades[index] = sh;
        }
        return sh;
    }

    /** Cached equivalent of {@code !state.isViewBlocking(region, pos) || state.getLightBlock(region, pos) == 0}. */
    public boolean isAoOpen(int index, int lx, int ly, int lz) {
        byte v = this.aoOpen[index];
        if (v == 0) {
            BlockState st = getState(index, lx, ly, lz);
            this.tmpPos.set(this.baseX + lx, this.baseY + ly, this.baseZ + lz);
            boolean open = !st.isViewBlocking(this.region, this.tmpPos) || st.getLightBlock(this.region, this.tmpPos) == 0;
            this.aoOpen[index] = (byte) (open ? 2 : 1);
            return open;
        }
        return v == 2;
    }

    //? if fabric {
    /*public boolean isAoOpenMaybeOut(int lx, int ly, int lz) {
        if (lx >= -1 && lx <= 16 && ly >= -1 && ly <= 16 && lz >= -1 && lz <= 16) {
            return isAoOpen(idx(lx, ly, lz), lx, ly, lz);
        }
        this.tmpPos.set(this.baseX + lx, this.baseY + ly, this.baseZ + lz);
        BlockState st = this.region.getBlockState(this.tmpPos);
        return !st.isViewBlocking(this.region, this.tmpPos) || st.getLightBlock(this.region, this.tmpPos) == 0;
    }*/
    //?}

    /** Once per game: sections are built all the time. */
    private static void slower(Throwable why) {
        if (TOLD.compareAndSet(false, true)) {
            LoggerFactory.getLogger("Tessera/World").warn("The blocks of a section are read one by one, which is slower", why);
        }
    }

    private static MethodHandle findArrayField(Class<?> owner) {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            for (Field f : owner.getDeclaredFields()) {
                if (f.getType().isArray()) {
                    f.setAccessible(true);
                    return lookup.unreflectGetter(f).asType(MethodType.methodType(Object[].class, owner));
                }
            }
        } catch (Throwable e) {
            slower(e);
            return null;
        }
        slower(new NoSuchFieldException(owner.getName()));
        return null;
    }

    private static MethodHandle findRecordField(Class<?> owner) {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            for (Field f : owner.getDeclaredFields()) {
                if (f.getType().isRecord()) {
                    f.setAccessible(true);
                    return lookup.unreflectGetter(f).asType(MethodType.methodType(Object.class, owner));
                }
            }
        } catch (Throwable e) {
            slower(e);
            return null;
        }
        slower(new NoSuchFieldException(owner.getName()));
        return null;
    }
}
//?}
