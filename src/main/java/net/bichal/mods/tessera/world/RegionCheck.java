package net.bichal.mods.tessera.world;

import net.bichal.mods.tessera.compress.gpu.GlState;
import net.bichal.mods.tessera.compress.gpu.GpuProgram;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * Draws three meshes of a region, one of them after its store has grown, where nobody sees it, and looks at what came out: a
 * driver that gets any of it wrong would leave holes in the world.
 */
public final class RegionCheck {

    private static final int SIZE = 8;
    private static final String VERTEX = """
            #version 150
            in vec3 Position;
            uniform vec2 Offset;
            void main() {
                gl_Position = vec4(Position.xy + Offset, 0.0, 1.0);
            }
            """;
    private static final String FRAGMENT = """
            #version 150
            out vec4 color;
            void main() {
                color = vec4(1.0);
            }
            """;

    private RegionCheck() {
    }

    /** What is wrong, or null. Render thread, when {@link GlState#canDraw}. */
    public static String run() {
        GlState.clearErrors();
        int array = GL32C.glGetInteger(GL32C.GL_ARRAY_BUFFER_BINDING);
        int read = GL32C.glGetInteger(GL32C.GL_COPY_READ_BUFFER);
        int write = GL32C.glGetInteger(GL32C.GL_COPY_WRITE_BUFFER);
        int texture = 0, target = 0, staging = 0, indices = 0;
        GpuProgram program = null;
        VertexRegion region = null;
        try (GlState state = new GlState(false); MemoryStack stack = MemoryStack.stackPush()) {
            VertexRegion.check();
            indices = GL32C.glGenBuffers();
            if (indices == 0) {
                return "could not create the terrain test indices";
            }
            region = region(indices);
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, indices);
            GL32C.glBufferData(GL32C.GL_COPY_WRITE_BUFFER, stack.shorts((short) 0, (short) 1, (short) 2, (short) 2, (short) 3, (short) 0), GL32C.GL_STATIC_DRAW);
            staging = GL32C.glGenBuffers();
            VertexRegion.check();
            if (staging == 0) {
                return "could not create the terrain test buffer";
            }
            RegionCommands<VertexRegion> commands = new RegionCommands<>();
            // The corners of a square of two by two: lower left, upper left, which is not drawn and makes the store grow, and upper right.
            int lowerLeft = add(region, staging, 0, 0, 1);
            add(region, staging, 0, 1, 1100);
            int upperRight = add(region, staging, 1, 1, 1);
            commands.add(region, lowerLeft, 6);
            commands.add(region, upperRight, 6);

            texture = GL32C.glGenTextures();
            if (texture == 0) {
                return "could not create the terrain test texture";
            }
            GL32C.glBindTexture(GL32C.GL_TEXTURE_2D, texture);
            GL32C.glTexParameteri(GL32C.GL_TEXTURE_2D, GL32C.GL_TEXTURE_MIN_FILTER, GL32C.GL_NEAREST);
            GL32C.glTexImage2D(GL32C.GL_TEXTURE_2D, 0, GL32C.GL_RGBA8, SIZE, SIZE, 0, GL32C.GL_RGBA, GL32C.GL_UNSIGNED_BYTE, 0L);
            target = GL32C.glGenFramebuffers();
            GL32C.glBindFramebuffer(GL32C.GL_FRAMEBUFFER, target);
            GL32C.glFramebufferTexture2D(GL32C.GL_FRAMEBUFFER, GL32C.GL_COLOR_ATTACHMENT0, GL32C.GL_TEXTURE_2D, texture, 0);
            if (target == 0 || GL32C.glCheckFramebufferStatus(GL32C.GL_FRAMEBUFFER) != GL32C.GL_FRAMEBUFFER_COMPLETE) {
                return "could not create the terrain test framebuffer";
            }
            VertexRegion.check();
            GL32C.glViewport(0, 0, SIZE, SIZE);
            GL32C.glClearBufferfv(GL32C.GL_COLOR, 0, stack.floats(0, 0, 0, 0));
            program = new GpuProgram("terrain check", VERTEX, FRAGMENT, "color", "Position");
            program.use();
            program.set("Offset", -1f, -1f);
            region.draw(commands.get(0), GL32C.GL_UNSIGNED_SHORT);
            ByteBuffer pixels = stack.malloc(SIZE * SIZE * 4);
            GL32C.glReadPixels(0, 0, SIZE, SIZE, GL32C.GL_RGBA, GL32C.GL_UNSIGNED_BYTE, pixels);
            VertexRegion.check();
            for (int i = 0; i < SIZE * SIZE; i++) {
                boolean drawn = pixels.get(i * 4) != 0, expected = i % SIZE < SIZE / 2 == i / SIZE < SIZE / 2;
                if (drawn != expected) {
                    return "the graphics driver does not draw several sections at once well";
                }
            }
            // Second pass: sorted indices with non-zero byte offsets, index buffer growth, and in-place resort updates.
            long first = addSorted(region, staging, 0, 0, 1, 1, 1, false);
            addSorted(region, staging, 0, 1, 0, 1, 750, false); // 1500 quads = 4500 index words -> forces sortedIndices growth
            long updated = addSorted(region, staging, 0, 1, 1, 0, 1, false);
            if (first < 0 || updated < 0) {
                return "could not store sorted terrain test indices";
            }
            ByteBuffer resorted = stack.malloc(24);
            for (int q = 0; q < 2; q++) {
                resorted.putShort((short) 4).putShort((short) 5).putShort((short) 6)
                        .putShort((short) 6).putShort((short) 7).putShort((short) 4);
            }
            region.updateIndices(staging, VertexRegion.indexFirst(updated), resorted.flip());
            TranslucentCommands<VertexRegion, Object> sorted = new TranslucentCommands<>();
            sorted.addRegional(0, 0, 0, region, VertexRegion.vertexFirst(first),
                    (long) VertexRegion.indexFirst(first) * Integer.BYTES, 6, GL32C.GL_UNSIGNED_SHORT);
            sorted.addRegional(0, 0, 0, region, VertexRegion.vertexFirst(updated),
                    (long) VertexRegion.indexFirst(updated) * Integer.BYTES, 6, GL32C.GL_UNSIGNED_SHORT);
            GL32C.glClearBufferfv(GL32C.GL_COLOR, 0, stack.floats(0, 0, 0, 0));
            TranslucentCommands.Step<Object> step = sorted.bucket(0).step(0);
            region.drawSorted(step.counts, step.offsets, step.bases, step.indexType);
            GL32C.glReadPixels(0, 0, SIZE, SIZE, GL32C.GL_RGBA, GL32C.GL_UNSIGNED_BYTE, pixels.clear());
            VertexRegion.check();
            for (int i = 0; i < SIZE * SIZE; i++) {
                boolean drawn = pixels.get(i * 4) != 0, expected = i / SIZE < SIZE / 2;
                if (drawn != expected) {
                    return "the graphics driver does not draw sorted translucent sections well";
                }
            }
            return null;
        } finally {
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, array);
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, read);
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, write);
            if (region != null) {
                region.close();
            }
            if (program != null) {
                program.delete();
            }
            GL32C.glDeleteBuffers(new int[]{indices, staging}); // 0 is ignored, as are the others
            GL32C.glDeleteFramebuffers(target);
            GL32C.glDeleteTextures(texture);
        }
    }

    private static VertexRegion region(int indices) {
        VertexRegion.Quads quads = new VertexRegion.Quads() {
            @Override public int stride() { return 12; }
            @Override public boolean hasIndices(int count) { return true; }

            @Override
            public void attributes() {
                GL32C.glEnableVertexAttribArray(0);
                GL32C.glVertexAttribPointer(0, 3, GL32C.GL_FLOAT, false, 12, 0L);
            }

            @Override
            public void bindIndices(int count) {
                GL32C.glBindBuffer(GL32C.GL_ELEMENT_ARRAY_BUFFER, indices);
            }
        };
        return new VertexRegion(0, 0, 0, quads);
    }

    private static int add(VertexRegion region, int staging, int x, int y, int times) {
        ByteBuffer data = MemoryUtil.memAlloc(times * 4 * 12);
        try {
            for (int i = 0; i < times; i++) {
                data.putFloat(x).putFloat(y).putFloat(0).putFloat(x + 1).putFloat(y).putFloat(0)
                        .putFloat(x + 1).putFloat(y + 1).putFloat(0).putFloat(x).putFloat(y + 1).putFloat(0);
            }
            return region.upload(staging, data.flip());
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static long addSorted(VertexRegion region, int staging, int x0, int y0, int x1, int y1, int pairs, boolean secondQuadFirst) {
        int quads = pairs * 2;
        ByteBuffer vertices = MemoryUtil.memAlloc(quads * 4 * 12);
        ByteBuffer indices = MemoryUtil.memAlloc(quads * 6 * Short.BYTES);
        try {
            for (int i = 0; i < pairs; i++) {
                vertices.putFloat(x0).putFloat(y0).putFloat(0).putFloat(x0 + 1).putFloat(y0).putFloat(0)
                        .putFloat(x0 + 1).putFloat(y0 + 1).putFloat(0).putFloat(x0).putFloat(y0 + 1).putFloat(0);
                vertices.putFloat(x1).putFloat(y1).putFloat(0).putFloat(x1 + 1).putFloat(y1).putFloat(0)
                        .putFloat(x1 + 1).putFloat(y1 + 1).putFloat(0).putFloat(x1).putFloat(y1 + 1).putFloat(0);
                int a = (i * 2 + (secondQuadFirst ? 1 : 0)) * 4;
                int b = (i * 2 + (secondQuadFirst ? 0 : 1)) * 4;
                indices.putShort((short) a).putShort((short) (a + 1)).putShort((short) (a + 2))
                        .putShort((short) (a + 2)).putShort((short) (a + 3)).putShort((short) a);
                indices.putShort((short) b).putShort((short) (b + 1)).putShort((short) (b + 2))
                        .putShort((short) (b + 2)).putShort((short) (b + 3)).putShort((short) b);
            }
            return region.uploadSorted(staging, vertices.flip(), indices.flip());
        } finally {
            MemoryUtil.memFree(indices);
            MemoryUtil.memFree(vertices);
        }
    }
}
