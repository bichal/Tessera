//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.bichal.mods.tessera.mixin.SimpleBakedModelAccessor;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
//? if neoforge {
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.common.util.TriState;
//?}

import java.util.List;
import java.util.Map;

/**
 * Zero-allocation terrain block tessellator backed by {@link SectionBlockCache} and {@link BlockQuadWriter}.
 * Replicates {@link ModelBlockRenderer} (both AO and flat paths, and {@code Block.shouldRenderFace}) bit for bit.
 */
public final class FastModelRenderer {

    private static final Direction[] DIRECTIONS = Direction.values();

    private static final int OCC_SIZE = 1024;
    private static final int OCC_MASK = OCC_SIZE - 1;

    // Direction 3D data values: DOWN=0, UP=1, NORTH=2, SOUTH=3, WEST=4, EAST=5; FLIP_x = x + 6.
    private static final int D = 0, U = 1, N = 2, S = 3, W = 4, E = 5;
    private static final int FD = 6, FU = 7, FN = 8, FS = 9, FW = 10, FE = 11;

    /** Exact replica of {@code ModelBlockRenderer.AdjacencyInfo.corners}, indexed by {@code dir.get3DDataValue()}. */
    private static final Direction[][] CORNERS = {
            {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH}, // DOWN
            {Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH}, // UP
            {Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST},     // NORTH
            {Direction.WEST, Direction.EAST, Direction.DOWN, Direction.UP},     // SOUTH
            {Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH},   // WEST
            {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH}    // EAST
    };

    /** Exact replica of {@code ModelBlockRenderer.AmbientVertexRemap}, indexed by {@code dir.get3DDataValue()}. */
    private static final int[][] REMAP = {
            {0, 1, 2, 3}, // DOWN
            {2, 3, 0, 1}, // UP
            {3, 0, 1, 2}, // NORTH
            {0, 1, 2, 3}, // SOUTH
            {3, 0, 1, 2}, // WEST
            {1, 2, 3, 0}  // EAST
    };

    /** Exact replica of {@code ModelBlockRenderer.AdjacencyInfo.vert0..3Weights} (32 shape indices per face). */
    private static final int[][] WEIGHTS = {
            {FW, S, FW, FS, W, FS, W, S, FW, N, FW, FN, W, FN, W, N, FE, N, FE, FN, E, FN, E, N, FE, S, FE, FS, E, FS, E, S}, // DOWN
            {E, S, E, FS, FE, FS, FE, S, E, N, E, FN, FE, FN, FE, N, W, N, W, FN, FW, FN, FW, N, W, S, W, FS, FW, FS, FW, S}, // UP
            {U, FW, U, W, FU, W, FU, FW, U, FE, U, E, FU, E, FU, FE, D, FE, D, E, FD, E, FD, FE, D, FW, D, W, FD, W, FD, FW}, // NORTH
            {U, FW, FU, FW, FU, W, U, W, D, FW, FD, FW, FD, W, D, W, D, FE, FD, FE, FD, E, D, E, U, FE, FU, FE, FU, E, U, E}, // SOUTH
            {U, S, U, FS, FU, FS, FU, S, U, N, U, FN, FU, FN, FU, N, D, N, D, FN, FD, FN, FD, N, D, S, D, FS, FD, FS, FD, S}, // WEST
            {FD, S, FD, FS, D, FS, D, S, FD, N, FD, FN, D, FN, D, N, FU, N, FU, FN, U, FN, U, N, FU, S, FU, FS, U, FS, U, S}  // EAST
    };

    private static final int[][] CORNER_STEP = new int[6][4];
    private static final int[][] CORNER_DX = new int[6][4];
    private static final int[][] CORNER_DY = new int[6][4];
    private static final int[][] CORNER_DZ = new int[6][4];
    static {
        for (int f = 0; f < 6; f++) {
            for (int c = 0; c < 4; c++) {
                Direction d = CORNERS[f][c];
                CORNER_STEP[f][c] = SectionBlockCache.DIR_STEP[d.get3DDataValue()];
                CORNER_DX[f][c] = d.getStepX();
                CORNER_DY[f][c] = d.getStepY();
                CORNER_DZ[f][c] = d.getStepZ();
            }
        }
    }

    private final float[] shape = new float[12];
    private final float[] aoBrightness = new float[4];
    private final int[] aoLightmap = new int[4];

    // Direct-mapped occlusion cache replacing Block.OCCLUSION_CACHE + BlockStatePairKey allocations.
    private final BlockState[] occA = new BlockState[OCC_SIZE];
    private final BlockState[] occB = new BlockState[OCC_SIZE];
    private final byte[] occDir = new byte[OCC_SIZE];
    private final byte[] occVal = new byte[OCC_SIZE];

    // Per-block tint cache so multi-face tinted blocks (leaves, grass) query BlockColors once per tintIndex.
    private int tintIdx;
    private float tintR, tintG, tintB;

    // Shape flags returned via fields to avoid BitSet or return-object allocation.
    private boolean faceOffset;
    private boolean facePartial;

    public void tesselateBlock(
            SectionBlockCache cache, BlockColors blockColors,
            BakedModel outerModel, BakedModel quadModel, BlockState state,
            BlockPos pos, int lx, int ly, int lz, int pIdx,
            PoseStack poseStack, VertexConsumer consumer, DirectVertexWriter writer,
            RandomSource random, long seed, boolean globalAo
            //? if neoforge
            , ModelData modelData, RenderType renderType
    ) {
        //? if neoforge {
        boolean useAo;
        if (globalAo) {
            if (outerModel.getClass() == SimpleBakedModel.class) {
                useAo = outerModel.useAmbientOcclusion() && state.getLightEmission(cache.region, pos) == 0;
            } else {
                TriState tri = outerModel.useAmbientOcclusion(state, modelData, renderType);
                useAo = switch (tri) {
                    case TRUE -> true;
                    case DEFAULT -> state.getLightEmission(cache.region, pos) == 0;
                    case FALSE -> false;
                };
            }
        } else {
            useAo = false;
        }
        //?} else {
        /*boolean useAo = globalAo && state.getLightEmission() == 0 && outerModel.useAmbientOcclusion();*/
        //?}

        float tx = (float) lx, ty = (float) ly, tz = (float) lz;
        if (state.hasOffsetFunction()) {
            Vec3 off = state.getOffset(cache.region, pos);
            tx += (float) off.x;
            ty += (float) off.y;
            tz += (float) off.z;
        }

        this.tintIdx = -1;
        boolean simple = quadModel.getClass() == SimpleBakedModel.class && quadModel instanceof SimpleBakedModelAccessor;
        Map<Direction, List<BakedQuad>> culled = simple ? ((SimpleBakedModelAccessor) quadModel).tessera$culledFaces() : null;

        if (useAo) {
            for (Direction dir : DIRECTIONS) {
                List<BakedQuad> quads;
                if (simple) {
                    quads = culled.get(dir);
                } else {
                    random.setSeed(seed);
                    //? if neoforge {
                    quads = quadModel.getQuads(state, dir, random, modelData, renderType);
                    //?} else {
                    /*quads = quadModel.getQuads(state, dir, random);*/
                    //?}
                }
                if (!quads.isEmpty() && shouldRenderFace(cache, state, pos, lx, ly, lz, pIdx, dir)) {
                    renderQuadsAo(cache, blockColors, state, pos, lx, ly, lz, pIdx, tx, ty, tz, poseStack, consumer, writer, quads);
                }
            }
            List<BakedQuad> unculled;
            if (simple) {
                unculled = ((SimpleBakedModelAccessor) quadModel).tessera$unculledFaces();
            } else {
                random.setSeed(seed);
                //? if neoforge {
                unculled = quadModel.getQuads(state, null, random, modelData, renderType);
                //?} else {
                /*unculled = quadModel.getQuads(state, null, random);*/
                //?}
            }
            if (!unculled.isEmpty()) {
                renderQuadsAo(cache, blockColors, state, pos, lx, ly, lz, pIdx, tx, ty, tz, poseStack, consumer, writer, unculled);
            }
        } else {
            for (Direction dir : DIRECTIONS) {
                List<BakedQuad> quads;
                if (simple) {
                    quads = culled.get(dir);
                } else {
                    random.setSeed(seed);
                    //? if neoforge {
                    quads = quadModel.getQuads(state, dir, random, modelData, renderType);
                    //?} else {
                    /*quads = quadModel.getQuads(state, dir, random);*/
                    //?}
                }
                if (!quads.isEmpty() && shouldRenderFace(cache, state, pos, lx, ly, lz, pIdx, dir)) {
                    int nx = lx + dir.getStepX(), ny = ly + dir.getStepY(), nz = lz + dir.getStepZ();
                    int packedLight = LevelRenderer.getLightColor(cache.region, state,
                            cache.tmpPos.set(cache.baseX + nx, cache.baseY + ny, cache.baseZ + nz));
                    renderQuadsFlat(cache, blockColors, state, pos, lx, ly, lz, tx, ty, tz,
                            packedLight, false, poseStack, consumer, writer, quads);
                }
            }
            List<BakedQuad> unculled;
            if (simple) {
                unculled = ((SimpleBakedModelAccessor) quadModel).tessera$unculledFaces();
            } else {
                random.setSeed(seed);
                //? if neoforge {
                unculled = quadModel.getQuads(state, null, random, modelData, renderType);
                //?} else {
                /*unculled = quadModel.getQuads(state, null, random);*/
                //?}
            }
            if (!unculled.isEmpty()) {
                renderQuadsFlat(cache, blockColors, state, pos, lx, ly, lz, tx, ty, tz,
                        -1, true, poseStack, consumer, writer, unculled);
            }
        }
    }

    private boolean shouldRenderFace(SectionBlockCache cache, BlockState state, BlockPos pos,
                                     int lx, int ly, int lz, int pIdx, Direction face) {
        int dir3d = face.get3DDataValue();
        int nx = lx + face.getStepX(), ny = ly + face.getStepY(), nz = lz + face.getStepZ();
        int nIdx = pIdx + SectionBlockCache.DIR_STEP[dir3d];
        BlockState neighbor = cache.getState(nIdx, nx, ny, nz);
        if (state.getBlock().hasDynamicShape() || neighbor.getBlock().hasDynamicShape()) {
            return Block.shouldRenderFace(state, cache.region, pos, face,
                    cache.tmpPos.set(cache.baseX + nx, cache.baseY + ny, cache.baseZ + nz));
        }
        if (state.skipRendering(neighbor, face)) {
            return false;
        }
        //? if neoforge {
        BlockPos.MutableBlockPos nPos = cache.tmpPos.set(cache.baseX + nx, cache.baseY + ny, cache.baseZ + nz);
        if (neighbor.hidesNeighborFace(cache.region, nPos, state, face.getOpposite()) && state.supportsExternalFaceHiding()) {
            return false;
        }
        //?}
        if (!neighbor.canOcclude()) {
            return true;
        }
        int slot = ((System.identityHashCode(state) * 31 + System.identityHashCode(neighbor)) * 7 + dir3d) & OCC_MASK;
        if (this.occA[slot] == state && this.occB[slot] == neighbor && this.occDir[slot] == dir3d) {
            return this.occVal[slot] != 0;
        }
        VoxelShape shape1 = state.getFaceOcclusionShape(cache.region, pos, face);
        if (shape1.isEmpty()) {
            return true;
        }
        //? if fabric
        /*BlockPos.MutableBlockPos nPos = cache.tmpPos.set(cache.baseX + nx, cache.baseY + ny, cache.baseZ + nz);*/
        VoxelShape shape2 = neighbor.getFaceOcclusionShape(cache.region, nPos, face.getOpposite());
        boolean visible = Shapes.joinIsNotEmpty(shape1, shape2, BooleanOp.ONLY_FIRST);
        this.occA[slot] = state;
        this.occB[slot] = neighbor;
        this.occDir[slot] = (byte) dir3d;
        this.occVal[slot] = (byte) (visible ? 1 : 0);
        return visible;
    }

    private void renderQuadsAo(SectionBlockCache cache, BlockColors blockColors, BlockState state,
                               BlockPos pos, int lx, int ly, int lz, int pIdx,
                               float tx, float ty, float tz,
                               PoseStack poseStack, VertexConsumer consumer, DirectVertexWriter writer,
                               List<BakedQuad> quads) {
        float[] br = this.aoBrightness;
        int[] lm = this.aoLightmap;
        for (int q = 0, n = quads.size(); q < n; q++) {
            BakedQuad quad = quads.get(q);
            Direction dir = quad.getDirection();
            calculateShape(cache, state, pos, quad.getVertices(), dir, true);
            int dir3d = dir.get3DDataValue();
            //? if neoforge {
            if (!quad.hasAmbientOcclusion()) {
                float flatShade = quad.isShade() ? cache.shadeOn[dir3d] : cache.shadeOff[dir3d];
                BlockPos lightPos = this.faceOffset
                        ? cache.tmpPos.set(cache.baseX + lx + dir.getStepX(), cache.baseY + ly + dir.getStepY(), cache.baseZ + lz + dir.getStepZ())
                        : pos;
                int flatLight = LevelRenderer.getLightColor(cache.region, state, lightPos);
                emitQuad(cache, blockColors, state, pos, poseStack, consumer, writer, quad, tx, ty, tz,
                        flatShade, flatShade, flatShade, flatShade, flatLight, flatLight, flatLight, flatLight);
                continue;
            }
            //?}
            calculateAo(cache, lx, ly, lz, pIdx, dir, dir3d, quad.isShade());
            emitQuad(cache, blockColors, state, pos, poseStack, consumer, writer, quad, tx, ty, tz,
                    br[0], br[1], br[2], br[3], lm[0], lm[1], lm[2], lm[3]);
        }
    }

    private void renderQuadsFlat(SectionBlockCache cache, BlockColors blockColors, BlockState state,
                                 BlockPos pos, int lx, int ly, int lz,
                                 float tx, float ty, float tz, int packedLight, boolean repackLight,
                                 PoseStack poseStack, VertexConsumer consumer, DirectVertexWriter writer,
                                 List<BakedQuad> quads) {
        for (int q = 0, n = quads.size(); q < n; q++) {
            BakedQuad quad = quads.get(q);
            Direction dir = quad.getDirection();
            if (repackLight) {
                calculateShape(cache, state, pos, quad.getVertices(), dir, false);
                BlockPos lightPos = this.faceOffset
                        ? cache.tmpPos.set(cache.baseX + lx + dir.getStepX(), cache.baseY + ly + dir.getStepY(), cache.baseZ + lz + dir.getStepZ())
                        : pos;
                packedLight = LevelRenderer.getLightColor(cache.region, state, lightPos);
            }
            int dir3d = dir.get3DDataValue();
            float shade = quad.isShade() ? cache.shadeOn[dir3d] : cache.shadeOff[dir3d];
            emitQuad(cache, blockColors, state, pos, poseStack, consumer, writer, quad, tx, ty, tz,
                    shade, shade, shade, shade, packedLight, packedLight, packedLight, packedLight);
        }
    }

    private void emitQuad(SectionBlockCache cache, BlockColors blockColors, BlockState state, BlockPos pos,
                          PoseStack poseStack, VertexConsumer consumer, DirectVertexWriter writer,
                          BakedQuad quad, float tx, float ty, float tz,
                          float br0, float br1, float br2, float br3,
                          int lm0, int lm1, int lm2, int lm3) {
        float r, g, b;
        if (quad.isTinted()) {
            int idx = quad.getTintIndex();
            if (idx != this.tintIdx) {
                int color = blockColors.getColor(state, cache.region, pos, idx);
                this.tintIdx = idx;
                this.tintR = (float) (color >> 16 & 0xFF) / 255.0F;
                this.tintG = (float) (color >> 8 & 0xFF) / 255.0F;
                this.tintB = (float) (color & 0xFF) / 255.0F;
            }
            r = this.tintR;
            g = this.tintG;
            b = this.tintB;
        } else {
            r = 1.0F;
            g = 1.0F;
            b = 1.0F;
        }
        BlockQuadWriter.write(writer, consumer, poseStack, quad, tx, ty, tz, r, g, b,
                br0, br1, br2, br3, lm0, lm1, lm2, lm3);
    }

    private void calculateShape(SectionBlockCache cache, BlockState state, BlockPos pos,
                                int[] vertices, Direction direction, boolean needShape) {
        float minX = 32.0F, minY = 32.0F, minZ = 32.0F;
        float maxX = -32.0F, maxY = -32.0F, maxZ = -32.0F;
        for (int i = 0; i < 4; i++) {
            int v = i << 3;
            float vx = Float.intBitsToFloat(vertices[v]);
            float vy = Float.intBitsToFloat(vertices[v + 1]);
            float vz = Float.intBitsToFloat(vertices[v + 2]);
            if (vx < minX) minX = vx;
            if (vy < minY) minY = vy;
            if (vz < minZ) minZ = vz;
            if (vx > maxX) maxX = vx;
            if (vy > maxY) maxY = vy;
            if (vz > maxZ) maxZ = vz;
        }

        boolean partial;
        boolean offset;
        switch (direction) {
            case DOWN -> {
                partial = minX >= 1.0E-4F || minZ >= 1.0E-4F || maxX <= 0.9999F || maxZ <= 0.9999F;
                offset = minY == maxY && (minY < 1.0E-4F || state.isCollisionShapeFullBlock(cache.region, pos));
            }
            case UP -> {
                partial = minX >= 1.0E-4F || minZ >= 1.0E-4F || maxX <= 0.9999F || maxZ <= 0.9999F;
                offset = minY == maxY && (maxY > 0.9999F || state.isCollisionShapeFullBlock(cache.region, pos));
            }
            case NORTH -> {
                partial = minX >= 1.0E-4F || minY >= 1.0E-4F || maxX <= 0.9999F || maxY <= 0.9999F;
                offset = minZ == maxZ && (minZ < 1.0E-4F || state.isCollisionShapeFullBlock(cache.region, pos));
            }
            case SOUTH -> {
                partial = minX >= 1.0E-4F || minY >= 1.0E-4F || maxX <= 0.9999F || maxY <= 0.9999F;
                offset = minZ == maxZ && (maxZ > 0.9999F || state.isCollisionShapeFullBlock(cache.region, pos));
            }
            case WEST -> {
                partial = minY >= 1.0E-4F || minZ >= 1.0E-4F || maxY <= 0.9999F || maxZ <= 0.9999F;
                offset = minX == maxX && (minX < 1.0E-4F || state.isCollisionShapeFullBlock(cache.region, pos));
            }
            default -> { // EAST
                partial = minY >= 1.0E-4F || minZ >= 1.0E-4F || maxY <= 0.9999F || maxZ <= 0.9999F;
                offset = minX == maxX && (maxX > 0.9999F || state.isCollisionShapeFullBlock(cache.region, pos));
            }
        }
        this.faceOffset = offset;
        this.facePartial = partial;

        // Only partial faces read shape[]; skip 12 stores + 6 subtractions on full block faces.
        if (needShape && partial) {
            float[] sh = this.shape;
            sh[W] = minX;
            sh[E] = maxX;
            sh[D] = minY;
            sh[U] = maxY;
            sh[N] = minZ;
            sh[S] = maxZ;
            sh[FW] = 1.0F - minX;
            sh[FE] = 1.0F - maxX;
            sh[FD] = 1.0F - minY;
            sh[FU] = 1.0F - maxY;
            sh[FN] = 1.0F - minZ;
            sh[FS] = 1.0F - maxZ;
        }
    }

    private void calculateAo(SectionBlockCache cache, int lx, int ly, int lz, int pIdx,
                             Direction dir, int dir3d, boolean shade) {
        int dx = dir.getStepX(), dy = dir.getStepY(), dz = dir.getStepZ();
        int stepDir = SectionBlockCache.DIR_STEP[dir3d];
        int bx, by, bz, bIdx;
        if (this.faceOffset) {
            bx = lx + dx;
            by = ly + dy;
            bz = lz + dz;
            bIdx = pIdx + stepDir;
        } else {
            bx = lx;
            by = ly;
            bz = lz;
            bIdx = pIdx;
        }

        int[] cStep = CORNER_STEP[dir3d];
        int[] cDx = CORNER_DX[dir3d];
        int[] cDy = CORNER_DY[dir3d];
        int[] cDz = CORNER_DZ[dir3d];

        int idx0 = bIdx + cStep[0], x0 = bx + cDx[0], y0 = by + cDy[0], z0 = bz + cDz[0];
        int i = cache.getLight(idx0, x0, y0, z0);
        float f = cache.getShadeBrightness(idx0, x0, y0, z0);

        int idx1 = bIdx + cStep[1], x1 = bx + cDx[1], y1 = by + cDy[1], z1 = bz + cDz[1];
        int j = cache.getLight(idx1, x1, y1, z1);
        float f1 = cache.getShadeBrightness(idx1, x1, y1, z1);

        int idx2 = bIdx + cStep[2], x2 = bx + cDx[2], y2 = by + cDy[2], z2 = bz + cDz[2];
        int k = cache.getLight(idx2, x2, y2, z2);
        float f2 = cache.getShadeBrightness(idx2, x2, y2, z2);

        int idx3 = bIdx + cStep[3], x3 = bx + cDx[3], y3 = by + cDy[3], z3 = bz + cDz[3];
        int l = cache.getLight(idx3, x3, y3, z3);
        float f3 = cache.getShadeBrightness(idx3, x3, y3, z3);

        // NeoForge removes .move(direction) here (MC-43968); vanilla/Fabric keeps it.
        //? if neoforge {
        boolean flag = cache.isAoOpen(idx0, x0, y0, z0);
        boolean flag1 = cache.isAoOpen(idx1, x1, y1, z1);
        boolean flag2 = cache.isAoOpen(idx2, x2, y2, z2);
        boolean flag3 = cache.isAoOpen(idx3, x3, y3, z3);
        //?} else {
        /*boolean flag = cache.isAoOpenMaybeOut(x0 + dx, y0 + dy, z0 + dz);
        boolean flag1 = cache.isAoOpenMaybeOut(x1 + dx, y1 + dy, z1 + dz);
        boolean flag2 = cache.isAoOpenMaybeOut(x2 + dx, y2 + dy, z2 + dz);
        boolean flag3 = cache.isAoOpenMaybeOut(x3 + dx, y3 + dy, z3 + dz);*/
        //?}

        float f4;
        int i1;
        if (!flag2 && !flag) {
            f4 = f;
            i1 = i;
        } else {
            int dIdx = idx0 + cStep[2], dx0 = x0 + cDx[2], dy0 = y0 + cDy[2], dz0 = z0 + cDz[2];
            f4 = cache.getShadeBrightness(dIdx, dx0, dy0, dz0);
            i1 = cache.getLight(dIdx, dx0, dy0, dz0);
        }

        float f5;
        int j1;
        if (!flag3 && !flag) {
            f5 = f;
            j1 = i;
        } else {
            int dIdx = idx0 + cStep[3], dx0 = x0 + cDx[3], dy0 = y0 + cDy[3], dz0 = z0 + cDz[3];
            f5 = cache.getShadeBrightness(dIdx, dx0, dy0, dz0);
            j1 = cache.getLight(dIdx, dx0, dy0, dz0);
        }

        float f6;
        int k1;
        if (!flag2 && !flag1) {
            //? if neoforge {
            f6 = f1;
            k1 = j;
            //?} else {
            /*f6 = f;
            k1 = i;*/
            //?}
        } else {
            int dIdx = idx1 + cStep[2], dx0 = x1 + cDx[2], dy0 = y1 + cDy[2], dz0 = z1 + cDz[2];
            f6 = cache.getShadeBrightness(dIdx, dx0, dy0, dz0);
            k1 = cache.getLight(dIdx, dx0, dy0, dz0);
        }

        float f7;
        int l1;
        if (!flag3 && !flag1) {
            //? if neoforge {
            f7 = f1;
            l1 = j;
            //?} else {
            /*f7 = f;
            l1 = i;*/
            //?}
        } else {
            int dIdx = idx1 + cStep[3], dx0 = x1 + cDx[3], dy0 = y1 + cDy[3], dz0 = z1 + cDz[3];
            f7 = cache.getShadeBrightness(dIdx, dx0, dy0, dz0);
            l1 = cache.getLight(dIdx, dx0, dy0, dz0);
        }

        int i3;
        if (this.faceOffset) {
            i3 = cache.getLight(bIdx, bx, by, bz);
        } else {
            int adjIdx = pIdx + stepDir;
            int ax = lx + dx, ay = ly + dy, az = lz + dz;
            BlockState adj = cache.getState(adjIdx, ax, ay, az);
            if (!adj.isSolidRender(cache.region, cache.tmpPos.set(cache.baseX + ax, cache.baseY + ay, cache.baseZ + az))) {
                i3 = cache.getLight(adjIdx, ax, ay, az);
            } else {
                i3 = cache.getLight(pIdx, lx, ly, lz);
            }
        }

        float f8 = cache.getShadeBrightness(bIdx, bx, by, bz);

        float br0 = (f3 + f + f5 + f8) * 0.25F;
        float br1 = (f2 + f + f4 + f8) * 0.25F;
        float br2 = (f2 + f1 + f6 + f8) * 0.25F;
        float br3 = (f3 + f1 + f7 + f8) * 0.25F;
        int lm0 = blend(l, i, j1, i3);
        int lm1 = blend(k, i, i1, i3);
        int lm2 = blend(k, j, k1, i3);
        int lm3 = blend(l, j, l1, i3);

        int[] remap = REMAP[dir3d];
        int v0 = remap[0], v1 = remap[1], v2 = remap[2], v3 = remap[3];
        float faceShade = shade ? cache.shadeOn[dir3d] : cache.shadeOff[dir3d];
        float[] outBr = this.aoBrightness;
        int[] outLm = this.aoLightmap;

        if (this.facePartial) {
            float[] sh = this.shape;
            int[] w = WEIGHTS[dir3d];
            float w00 = sh[w[0]] * sh[w[1]], w01 = sh[w[2]] * sh[w[3]], w02 = sh[w[4]] * sh[w[5]], w03 = sh[w[6]] * sh[w[7]];
            float w10 = sh[w[8]] * sh[w[9]], w11 = sh[w[10]] * sh[w[11]], w12 = sh[w[12]] * sh[w[13]], w13 = sh[w[14]] * sh[w[15]];
            float w20 = sh[w[16]] * sh[w[17]], w21 = sh[w[18]] * sh[w[19]], w22 = sh[w[20]] * sh[w[21]], w23 = sh[w[22]] * sh[w[23]];
            float w30 = sh[w[24]] * sh[w[25]], w31 = sh[w[26]] * sh[w[27]], w32 = sh[w[28]] * sh[w[29]], w33 = sh[w[30]] * sh[w[31]];

            outBr[v0] = (br0 * w00 + br1 * w01 + br2 * w02 + br3 * w03) * faceShade;
            outBr[v1] = (br0 * w10 + br1 * w11 + br2 * w12 + br3 * w13) * faceShade;
            outBr[v2] = (br0 * w20 + br1 * w21 + br2 * w22 + br3 * w23) * faceShade;
            outBr[v3] = (br0 * w30 + br1 * w31 + br2 * w32 + br3 * w33) * faceShade;

            outLm[v0] = blendWeighted(lm0, lm1, lm2, lm3, w00, w01, w02, w03);
            outLm[v1] = blendWeighted(lm0, lm1, lm2, lm3, w10, w11, w12, w13);
            outLm[v2] = blendWeighted(lm0, lm1, lm2, lm3, w20, w21, w22, w23);
            outLm[v3] = blendWeighted(lm0, lm1, lm2, lm3, w30, w31, w32, w33);
        } else {
            outBr[v0] = br0 * faceShade;
            outBr[v1] = br1 * faceShade;
            outBr[v2] = br2 * faceShade;
            outBr[v3] = br3 * faceShade;

            outLm[v0] = lm0;
            outLm[v1] = lm1;
            outLm[v2] = lm2;
            outLm[v3] = lm3;
        }
    }

    private static int blend(int c0, int c1, int c2, int c3) {
        if (c0 == 0) c0 = c3;
        if (c1 == 0) c1 = c3;
        if (c2 == 0) c2 = c3;
        return c0 + c1 + c2 + c3 >> 2 & 0x00FF00FF;
    }

    private static int blendWeighted(int b0, int b1, int b2, int b3, float w0, float w1, float w2, float w3) {
        int sky = (int) ((float) (b0 >> 16 & 0xFF) * w0
                + (float) (b1 >> 16 & 0xFF) * w1
                + (float) (b2 >> 16 & 0xFF) * w2
                + (float) (b3 >> 16 & 0xFF) * w3) & 0xFF;
        int blk = (int) ((float) (b0 & 0xFF) * w0
                + (float) (b1 & 0xFF) * w1
                + (float) (b2 & 0xFF) * w2
                + (float) (b3 & 0xFF) * w3) & 0xFF;
        return sky << 16 | blk;
    }
}
//?}
