package net.bichal.mods.tessera.world;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * Which quads of a section's mesh cannot be seen from where the camera is, because they face away from it: of a hill in front, the sides
 * towards what is behind it, which is half of its quads or a little less. The graphics card would find out by itself, but only after
 * working out where their corners are. So a mesh is put in order, by the side each quad faces, and only the runs that can be seen are drawn.
 *
 * <p>Only quads that lie exactly in a plane along the axes have a side. Those of a side stay in the order they came in, as one may lie
 * right on another, like the grass on the side of a block.
 */
final class QuadFaces {

    /** The sides in this order leave one run of those in view for most places of the camera, and the ones without a side are always in it. */
    private static final int EAST = 0, SOUTH = 1, UP = 2, ANY = 3, WEST = 4, NORTH = 5, DOWN = 6, SIDES = 7;
    /** Fewer quads than this are drawn at once: a draw of their own costs more than their corners. */
    private static final int LEAST = 16;
    /** Blocks between the camera and the eye the world is drawn from, at most: it sways while walking, and when hurt. */
    private static final int SWAY = 1;

    /** Where the runs end, in quads. */
    private final int east, south, up, any, west, north, down;
    /** The first plane of the sides that are seen from beyond it, and the last of the others, in whole blocks of the region. */
    private final short fromEast, fromSouth, fromUp, fromWest, fromNorth, fromDown;

    private QuadFaces(int[] ends, float[] planes) {
        east = ends[EAST];
        south = ends[SOUTH];
        up = ends[UP];
        any = ends[ANY];
        west = ends[WEST];
        north = ends[NORTH];
        down = ends[DOWN];
        fromEast = (short) Math.floor(planes[EAST]);
        fromSouth = (short) Math.floor(planes[SOUTH]);
        fromUp = (short) Math.floor(planes[UP]);
        fromWest = (short) Math.ceil(planes[WEST]);
        fromNorth = (short) Math.ceil(planes[NORTH]);
        fromDown = (short) Math.ceil(planes[DOWN]);
    }

    /**
     * Puts the quads of a mesh in order. Any thread.
     *
     * @param data   vertices with the position first, already where they are in their region
     * @param stride bytes of a vertex
     * @return null if it is not worth it, and then nothing has changed
     */
    static QuadFaces split(ByteBuffer data, int stride) {
        int quad = stride * 4, quads = data.remaining() / quad;
        if (quads < LEAST) {
            return null;
        }
        long from = MemoryUtil.memAddress(data);
        byte[] sides = new byte[quads];
        int[] counts = new int[SIDES];
        float[] planes = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, 0, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int i = 0; i < quads; i++) {
            long at = from + (long) i * quad;
            int side = side(at, stride);
            sides[i] = (byte) side;
            counts[side]++;
            if (side < ANY) {
                planes[side] = Math.min(planes[side], MemoryUtil.memGetFloat(at + axis(side)));
            } else if (side > ANY) {
                planes[side] = Math.max(planes[side], MemoryUtil.memGetFloat(at + axis(side)));
            }
        }
        if (counts[ANY] > quads - LEAST) {
            return null;
        }
        long copy = MemoryUtil.nmemAlloc((long) quads * quad);
        if (copy == MemoryUtil.NULL) {
            return null;
        }
        int[] ends = new int[SIDES], next = new int[SIDES];
        for (int side = 0, end = 0; side < SIDES; side++) {
            next[side] = end;
            ends[side] = end += counts[side];
        }
        try {
            MemoryUtil.memCopy(from, copy, (long) quads * quad);
            for (int i = 0; i < quads; i++) {
                MemoryUtil.memCopy(copy + (long) i * quad, from + (long) next[sides[i]]++ * quad, quad);
            }
        } finally {
            MemoryUtil.nmemFree(copy);
        }
        return new QuadFaces(ends, planes);
    }

    /** The offset in a vertex of the coordinate that all of a side have in common. */
    private static int axis(int side) {
        return switch (side) {
            case EAST, WEST -> 0;
            case UP, DOWN -> 4;
            default -> 8;
        };
    }

    /** From which side its corners go round against the clock, which is the one a quad is drawn for. */
    private static int side(long at, int stride) {
        long b = at + stride, c = b + stride, d = c + stride;
        float ax = MemoryUtil.memGetFloat(at), ay = MemoryUtil.memGetFloat(at + 4), az = MemoryUtil.memGetFloat(at + 8);
        float bx = MemoryUtil.memGetFloat(b), by = MemoryUtil.memGetFloat(b + 4), bz = MemoryUtil.memGetFloat(b + 8);
        float cx = MemoryUtil.memGetFloat(c), cy = MemoryUtil.memGetFloat(c + 4), cz = MemoryUtil.memGetFloat(c + 8);
        float dx = MemoryUtil.memGetFloat(d), dy = MemoryUtil.memGetFloat(d + 4), dz = MemoryUtil.memGetFloat(d + 8);
        if (ax == bx && bx == cx && cx == dx) {
            return side(EAST, WEST, turn(ay, az, by, bz, cy, cz), turn(cy, cz, dy, dz, ay, az));
        }
        if (ay == by && by == cy && cy == dy) {
            return side(UP, DOWN, turn(az, ax, bz, bx, cz, cx), turn(cz, cx, dz, dx, az, ax));
        }
        if (az == bz && bz == cz && cz == dz) {
            return side(SOUTH, NORTH, turn(ax, ay, bx, by, cx, cy), turn(cx, cy, dx, dy, ax, ay));
        }
        return ANY;
    }

    /** Twice the area of a triangle, less than zero if it goes round with the clock. */
    private static float turn(float au, float av, float bu, float bv, float cu, float cv) {
        return (bu - au) * (cv - av) - (bv - av) * (cu - au);
    }

    /** One of the two triangles may have no area, but they cannot be seen from different sides. Also for what is no number. */
    private static int side(int towards, int away, float first, float second) {
        return first >= 0 && second >= 0 && first + second > 0 ? towards : first <= 0 && second <= 0 && first + second < 0 ? away : ANY;
    }

    /**
     * Adds what can be seen of a mesh.
     *
     * @param first its first vertex
     * @param x     the block the camera is in, from the region's corner
     */
    void add(RegionCommands<VertexRegion> commands, VertexRegion region, int first, int x, int y, int z) {
        boolean[] seen = SEEN;
        seen[EAST] = x + 1 + SWAY > fromEast;
        seen[SOUTH] = z + 1 + SWAY > fromSouth;
        seen[UP] = y + 1 + SWAY > fromUp;
        seen[WEST] = x - SWAY < fromWest;
        seen[NORTH] = z - SWAY < fromNorth;
        seen[DOWN] = y - SWAY < fromDown;
        int start = 0;
        for (int side = 0; side < SIDES; side++) {
            if (!seen[side]) {
                add(commands, region, first, start, start(side));
                start = end(side);
            }
        }
        add(commands, region, first, start, down);
    }

    /** Render thread. */
    private static final boolean[] SEEN = {true, true, true, true, true, true, true};

    private static void add(RegionCommands<VertexRegion> commands, VertexRegion region, int first, int start, int end) {
        if (end > start) {
            commands.add(region, region.slot, first + start * 4, (end - start) * 6);
        }
    }

    private int start(int side) {
        return side == 0 ? 0 : end(side - 1);
    }

    private int end(int side) {
        return switch (side) {
            case EAST -> east;
            case SOUTH -> south;
            case UP -> up;
            case ANY -> any;
            case WEST -> west;
            case NORTH -> north;
            default -> down;
        };
    }
}
