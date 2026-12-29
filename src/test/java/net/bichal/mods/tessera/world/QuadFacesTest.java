package net.bichal.mods.tessera.world;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuadFacesTest {

    private static final int STRIDE = 32;

    private final Random random = new Random(5);

    /** Corners against the clock, seen from the side it faces; some are bent, have no area or lie across the axes. */
    private float[][] quad() {
        int axis = random.nextInt(3), u = (axis + 1) % 3, v = (axis + 2) % 3;
        float plane = random.nextInt(17 * 16) / 16f, u0 = random.nextInt(16), v0 = random.nextInt(16), w = random.nextInt(5) / 4f + 0.25f, h = random.nextInt(5) / 4f + 0.25f;
        float[][] at = new float[4][3];
        float[][] places = {{u0, v0}, {u0 + w, v0}, {u0 + w, v0 + h}, {u0, v0 + h}};
        boolean away = random.nextBoolean();
        int start = random.nextInt(4);
        for (int i = 0; i < 4; i++) {
            float[] place = places[(away ? 7 - i + start : i + start) % 4];
            at[i][axis] = plane;
            at[i][u] = place[0];
            at[i][v] = place[1];
        }
        switch (random.nextInt(12)) {
            case 0 -> at[random.nextInt(4)][axis] += 0.5f;
            case 1 -> at[1] = at[0].clone();
            case 2 -> at[2] = at[0].clone();
            default -> {
            }
        }
        return at;
    }

    private static boolean faces(float[] a, float[] b, float[] c, double[] eye) {
        double[] ab = {b[0] - a[0], b[1] - a[1], b[2] - a[2]}, ac = {c[0] - a[0], c[1] - a[1], c[2] - a[2]};
        double[] normal = {ab[1] * ac[2] - ab[2] * ac[1], ab[2] * ac[0] - ab[0] * ac[2], ab[0] * ac[1] - ab[1] * ac[0]};
        return normal[0] * (eye[0] - a[0]) + normal[1] * (eye[1] - a[1]) + normal[2] * (eye[2] - a[2]) > 0;
    }

    private static float[][] read(ByteBuffer data, int quad) {
        float[][] at = new float[4][3];
        for (int i = 0; i < 12; i++) {
            at[i / 3][i % 3] = data.getFloat((quad * 4 + i / 3) * STRIDE + i % 3 * 4);
        }
        return at;
    }

    @Test
    void whatCanBeSeenIsDrawnAndMostOfTheRestIsNot() {
        VertexRegion region = new VertexRegion(0, 0, 0, null);
        long drawn = 0, facing = 0, all = 0;
        for (int round = 0; round < 60; round++) {
            int quads = 20 + random.nextInt(300);
            ByteBuffer data = ByteBuffer.allocateDirect(quads * 4 * STRIDE).order(ByteOrder.nativeOrder());
            for (int i = 0; i < quads; i++) {
                float[][] at = quad();
                for (int corner = 0; corner < 4; corner++) {
                    int to = (i * 4 + corner) * STRIDE;
                    data.putFloat(to, at[corner][0]).putFloat(to + 4, at[corner][1]).putFloat(to + 8, at[corner][2]).putInt(to + 12, i).putInt(to + 28, corner);
                }
            }
            QuadFaces faces = QuadFaces.split(data, STRIDE);
            assertNotNull(faces);
            boolean[] there = new boolean[quads];
            for (int i = 0; i < quads; i++) {
                int number = data.getInt(i * 4 * STRIDE + 12);
                assertTrue(!there[number], "a quad comes twice");
                there[number] = true;
                for (int corner = 0; corner < 4; corner++) {
                    assertEquals(number, data.getInt((i * 4 + corner) * STRIDE + 12));
                    assertEquals(corner, data.getInt((i * 4 + corner) * STRIDE + 28));
                }
            }
            for (int look = 0; look < 40; look++) {
                double[] camera = {random.nextDouble() * 60 - 20, random.nextDouble() * 60 - 20, random.nextDouble() * 60 - 20};
                double[] eye = {camera[0] + random.nextDouble() - 0.5, camera[1] + random.nextDouble() - 0.5, camera[2] + random.nextDouble() - 0.5};
                RegionCommands<VertexRegion> commands = new RegionCommands<>();
                int first = 400;
                faces.add(commands, region, first, (int) Math.floor(camera[0]), (int) Math.floor(camera[1]), (int) Math.floor(camera[2]));
                boolean[] shown = new boolean[quads];
                int last = -1;
                for (int i = 0; i < commands.size(); i++) {
                    RegionCommands.Group<VertexRegion> group = commands.get(i);
                    assertTrue(group.counts.remaining() <= 4, "runs next to each other are one");
                    for (int run = 0; run < group.counts.remaining(); run++) {
                        int from = (group.bases.get(run) - first) / 4, count = group.counts.get(run) / 6;
                        assertTrue(from > last && count > 0);
                        last = from + count;
                        for (int quad = from; quad < from + count; quad++) {
                            shown[quad] = true;
                        }
                    }
                }
                for (int quad = 0; quad < quads; quad++) {
                    float[][] at = read(data, quad);
                    boolean seen = faces(at[0], at[1], at[2], eye) || faces(at[2], at[3], at[0], eye);
                    assertTrue(shown[quad] || !seen, "one that is in view is not drawn");
                    drawn += shown[quad] ? 1 : 0;
                    facing += seen ? 1 : 0;
                    all++;
                }
            }
        }
        assertTrue(drawn < all * 0.75 && drawn >= facing, drawn + " of " + all + " drawn, " + facing + " in view");
    }

    /** One may lie on another. */
    @Test
    void thoseOfASideStayInOrder() {
        int quads = 200;
        ByteBuffer data = ByteBuffer.allocateDirect(quads * 4 * STRIDE).order(ByteOrder.nativeOrder());
        for (int i = 0; i < quads; i++) {
            boolean up = i % 3 != 0;
            float[][] at = up ? new float[][]{{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}} : new float[][]{{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}};
            for (int corner = 0; corner < 4; corner++) {
                int to = (i * 4 + corner) * STRIDE;
                data.putFloat(to, at[corner][0]).putFloat(to + 4, at[corner][1]).putFloat(to + 8, at[corner][2]).putInt(to + 12, i);
            }
        }
        assertNotNull(QuadFaces.split(data, STRIDE));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < quads; i++) {
            order.add(data.getInt(i * 4 * STRIDE + 12));
        }
        List<Integer> expected = new ArrayList<>();
        for (int i = 0; i < quads; i++) {
            if (i % 3 != 0) {
                expected.add(i);
            }
        }
        for (int i = 0; i < quads; i += 3) {
            expected.add(i);
        }
        assertEquals(expected, order);
    }

    @Test
    void aFewQuadsAreLeftAsTheyAre() {
        assertNull(QuadFaces.split(ByteBuffer.allocateDirect(8 * 4 * STRIDE).order(ByteOrder.nativeOrder()), STRIDE));
        assertNull(QuadFaces.split(ByteBuffer.allocateDirect(100 * 4 * STRIDE).order(ByteOrder.nativeOrder()), STRIDE), "without area they have no side");
    }
}
