//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class VertexBytesTest {

    private final Random random = new Random(1234567);
    private static final VertexFormat[] FORMATS = {DefaultVertexFormat.BLOCK, DefaultVertexFormat.NEW_ENTITY};

    private float value() {
        return random.nextFloat(-24, 24);
    }

    private PoseStack.Pose pose(int index) {
        PoseStack stack = new PoseStack();
        if (index % 5 != 0) {
            stack.translate(value(), value(), value());
            stack.mulPose(new Quaternionf().rotationZYX(value(), value(), value()));
            if (index % 2 == 0) {
                stack.scale(value(), value(), value());
            }
        }
        return stack.last();
    }

    /** JUnit has the untransformed game. Substitute just the reservation on the direct side. */
    private record Output(ByteBufferBuilder buffer, int tessera$stride) implements DirectVertexWriter {
        @Override
        public long tessera$reserveVertices(int count) {
            return buffer.reserve(count * Math.abs(tessera$stride));
        }
    }

    private interface Draw {
        void draw(BufferBuilder vanilla, DirectVertexWriter direct);
    }

    private static void compare(VertexFormat format, Draw draw) {
        int capacity = 1024;
        try (ByteBufferBuilder expected = new ByteBufferBuilder(capacity);
             ByteBufferBuilder actual = new ByteBufferBuilder(capacity)) {
            // Seed both stores identically, so the comparison also detects writes into padding.
            for (ByteBufferBuilder buffer : new ByteBufferBuilder[]{expected, actual}) {
                MemoryUtil.memSet(buffer.reserve(capacity), 0xA5, capacity);
                buffer.build().close();
            }
            BufferBuilder builder = new BufferBuilder(expected, VertexFormat.Mode.QUADS, format);
            int stride = DirectVertexWriter.stride(actual, VertexFormat.Mode.QUADS, format);
            assertEquals(format.getVertexSize(), Math.abs(stride));
            draw.draw(builder, new Output(actual, stride));
            try (MeshData mesh = builder.buildOrThrow(); ByteBufferBuilder.Result result = actual.build()) {
                ByteBuffer a = mesh.vertexBuffer();
                ByteBuffer b = result.byteBuffer();
                assertEquals(a.remaining(), b.remaining());
                assertEquals(-1, a.mismatch(b), "first differing byte");
            }
        }
    }

    @Test
    void cubesWithChangingFaces() {
        for (VertexFormat format : FORMATS) {
            for (int i = 0; i < 1024; i++) {
                PoseStack.Pose pose = pose(i);
                EnumSet<Direction> faces = EnumSet.allOf(Direction.class);
                if ((i & 2) == 0) {
                    faces.remove(Direction.values()[i % 6]);
                }
                ModelPart.Cube cube = new ModelPart.Cube(i, i / 2, value(), value(), value(), value(), value(), value(),
                        value(), value(), value(), (i & 1) == 0, 64, 32, faces);
                int light = random.nextInt(), overlay = random.nextInt(), color = random.nextInt();
                Draw draw = (vanilla, direct) -> {
                    cube.compile(pose, vanilla, light, overlay, color);
                    assertTrue(CubeCompiler.write(direct, null, cube, pose, light, overlay, color));
                };
                compare(format, draw);
                cube.polygons[0] = cube.polygons[1];
                cube.polygons[0].normal.set(value(), value(), value());
                cube.polygons[0].vertices[0].pos.set(-0f, value(), value());
                cube.polygons[0].vertices[2] = cube.polygons[2].vertices[3];
                compare(format, draw);
            }
        }
    }

    /** Chests, signs, beds and shields: the texture coordinates of the model become those of a sprite in the atlas. */
    @Test
    void cubesDrawnThroughASprite() throws ReflectiveOperationException {
        ResourceLocation name = ResourceLocation.withDefaultNamespace("chest");
        var constructor = TextureAtlasSprite.class.getDeclaredConstructor(ResourceLocation.class, SpriteContents.class,
                int.class, int.class, int.class, int.class);
        constructor.setAccessible(true);
        try (SpriteContents contents = new SpriteContents(name, new FrameSize(64, 48), new NativeImage(64, 48, false), ResourceMetadata.EMPTY)) {
            for (VertexFormat format : FORMATS) {
                for (int i = 0; i < 256; i++) {
                    TextureAtlasSprite sprite = constructor.newInstance(name, contents, 1024, 512, random.nextInt(960), random.nextInt(464));
                    PoseStack.Pose pose = pose(i);
                    ModelPart.Cube cube = new ModelPart.Cube(i % 32, i % 16, value(), value(), value(), value(), value(), value(),
                            value(), value(), value(), (i & 1) == 0, 64, 64, EnumSet.allOf(Direction.class));
                    int light = random.nextInt(), overlay = random.nextInt(), color = random.nextInt();
                    compare(format, (vanilla, direct) -> {
                        cube.compile(pose, new SpriteCoordinateExpander(vanilla, sprite), light, overlay, color);
                        assertTrue(CubeCompiler.write(direct, sprite, cube, pose, light, overlay, color));
                    });
                }
            }
        }
    }

    @Test
    void neverCallCustomSpriteCodeWithAReservedPointer() {
        ResourceLocation name = ResourceLocation.withDefaultNamespace("chest");
        try (SpriteContents contents = new SpriteContents(name, new FrameSize(64, 48), new NativeImage(64, 48, false), ResourceMetadata.EMPTY);
             ByteBufferBuilder store = new ByteBufferBuilder(32)) {
            TextureAtlasSprite sprite = new TextureAtlasSprite(name, contents, 1024, 512, 0, 0) {
                @Override public float getU(float u) {
                    fail("A sprite override could grow the same buffer here");
                    return u;
                }
            };
            var cube = new ModelPart.Cube(0, 0, 0, 0, 0, 1, 1, 1, 0, 0, 0, false, 64, 64, EnumSet.allOf(Direction.class));
            assertFalse(CubeCompiler.write(new Output(store, DirectVertexWriter.ENTITY), sprite, cube, pose(0), 0, 0, 0));
            assertNull(store.build());
        }
    }

    @Test
    void bakedQuads() {
        for (VertexFormat format : FORMATS) {
            for (int i = 0; i < 4096; i++) {
                PoseStack.Pose pose = pose(i);
                int[] data = new int[32];
                float[] brightness = new float[4];
                int[] lights = new int[4];
                for (int j = 0; j < 4; j++) {
                    int v = j * 8;
                    for (int k = 0; k < 6; k++) {
                        data[v + k] = Float.floatToRawIntBits(value());
                    }
                    data[v + 3] = random.nextInt();
                    data[v + 6] = random.nextInt();
                    data[v + 7] = random.nextBoolean() ? 0 : random.nextInt();
                    lights[j] = random.nextInt();
                    brightness[j] = random.nextFloat();
                    if ((i & 8) == 0) { // as in nearly all of the game's
                        data[v + 3] = data[3];
                        data[v + 7] = data[7];
                    }
                }
                BakedQuad quad = new BakedQuad(data, 0, Direction.values()[i % 6], null, true);
                float r = random.nextFloat(), g = random.nextFloat(), b = random.nextFloat(), a = random.nextFloat();
                int light = random.nextInt(), overlay = random.nextInt();
                boolean uniform = (i & 2) == 0;
                boolean tinted = (i & 4) == 0;
                compare(format, (vanilla, direct) -> {
                    if (!uniform) {
                        vanilla.putBulkData(pose, quad, brightness, r, g, b, a, lights, overlay, tinted);
                        assertTrue(QuadCompiler.write(direct, pose, quad, brightness, r, g, b, a, lights, 0, overlay, tinted));
                    } else {
                        //? if neoforge {
                        vanilla.putBulkData(pose, quad, r, g, b, a, light, overlay, tinted);
                        assertTrue(QuadCompiler.write(direct, pose, quad, null, r, g, b, a, null, light, overlay, tinted));
                        //?} else {
                        /*vanilla.putBulkData(pose, quad, r, g, b, a, light, overlay);
                        assertTrue(QuadCompiler.write(direct, pose, quad, null, r, g, b, a, null, light, overlay, false));
                        *///?}
                    }
                });
            }
        }
    }

    /** Its light, size and place in the texture come from its subclasses. */
    private final class Square extends SingleQuadParticle {
        private final float size = value(), u0 = random.nextFloat(), u1 = random.nextFloat(), v0 = random.nextFloat(), v1 = random.nextFloat();
        private final int light = random.nextInt();

        private Square() {
            super(null, 0, 0, 0);
            setColor(random.nextFloat(), random.nextFloat(), random.nextFloat());
            alpha = random.nextFloat();
        }

        @Override public float getQuadSize(float partialTicks) { return size; }
        @Override protected float getU0() { return u0; }
        @Override protected float getU1() { return u1; }
        @Override protected float getV0() { return v0; }
        @Override protected float getV1() { return v1; }
        @Override protected int getLightColor(float partialTicks) { return light; }
        @Override public ParticleRenderType getRenderType() { return ParticleRenderType.PARTICLE_SHEET_OPAQUE; }

        private void draw(BufferBuilder vanilla, DirectVertexWriter direct, Quaternionf rotation, float x, float y, float z) {
            renderRotatedQuad(vanilla, rotation, x, y, z, 0);
            ParticleCompiler.write(direct, rotation, x, y, z, size, u0, u1, v0, v1, rCol, gCol, bCol, alpha, light);
        }
    }

    @Test
    void particles() {
        for (int i = 0; i < 4096; i++) {
            Square particle = new Square();
            Quaternionf rotation = i % 8 == 0 ? new Quaternionf() : new Quaternionf().rotationYXZ(value(), value(), i % 2 == 0 ? value() : 0);
            float x = value(), y = value(), z = value();
            compare(DefaultVertexFormat.PARTICLE, (vanilla, direct) -> particle.draw(vanilla, direct, rotation, x, y, z));
        }
    }

    @Test
    void otherMeshBuildersCannotChangeAParticleMidWrite() {
        Square particle = new Square();
        compare(DefaultVertexFormat.PARTICLE, (vanilla, direct) -> {
            DirectVertexWriter paused = new DirectVertexWriter() {
                public int tessera$stride() { return PARTICLE; }
                public long tessera$reserveVertices(int count) {
                    CompletableFuture.runAsync(() -> {
                        try (ByteBufferBuilder other = new ByteBufferBuilder(1)) {
                            ParticleCompiler.write(new Output(other, PARTICLE), new Quaternionf(), 0, 0, 0,
                                    17, 0, 1, 0, 1, 1, 1, 1, 1, 0);
                        }
                    }).join();
                    return direct.tessera$reserveVertices(count);
                }
            };
            particle.draw(vanilla, paused, new Quaternionf(), 0, 0, 0);
        });
    }

    @Test
    void letters() {
        for (int i = 0; i < 2048; i++) {
            float u0 = random.nextFloat(), u1 = random.nextFloat(), v0 = random.nextFloat(), v1 = random.nextFloat();
            float left = value(), right = value(), up = value(), down = value(), x = value(), y = value();
            float r = random.nextFloat(), g = random.nextFloat(), b = random.nextFloat(), a = random.nextFloat();
            BakedGlyph glyph = new BakedGlyph(null, u0, u1, v0, v1, left, right, up, down);
            var shape = new GlyphCompiler.Shape(u0, u1, v0, v1, left, right, up, down);
            PoseStack.Pose pose = pose(i);
            boolean italic = (i & 1) == 0;
            int light = random.nextInt();
            compare(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, (vanilla, direct) -> {
                glyph.render(italic, x, y, pose.pose(), vanilla, r, g, b, a, light);
                assertTrue(GlyphCompiler.write(direct, shape, italic, x, y, pose.pose(), r, g, b, a, light));
            });
        }
    }

    @Test
    void onlyVanillaQuadBuilders() {
        try (ByteBufferBuilder buffer = new ByteBufferBuilder(256)) {
            class Custom extends BufferBuilder implements DirectVertexWriter {
                Custom() { super(buffer, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK); }
                public int tessera$stride() { return BLOCK; }
                public long tessera$reserveVertices(int count) { throw new AssertionError(); }
            }
            assertNull(DirectVertexWriter.model(new Custom()));
            assertEquals(0, DirectVertexWriter.stride(buffer, VertexFormat.Mode.LINES, DefaultVertexFormat.BLOCK));
            assertEquals(0, DirectVertexWriter.stride(buffer, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION));
        }
    }
}
//?}
