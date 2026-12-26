//? >=1.21 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
//? if >=26.1
/*import com.mojang.blaze3d.vertex.QuadInstance;*/
import com.mojang.blaze3d.vertex.VertexFormat;
//? if >=26.4
/*import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;*/
//? if <1.21.10 {
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SingleQuadParticle;
//?}
//? if >=26.4 {
/*import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
*///?} elif =1.21.11 {
/*import net.minecraft.client.renderer.state.QuadParticleRenderState;
*///?}
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
//? if >=26.1 {
/*import net.minecraft.client.resources.model.geometry.BakedQuad;
*///?} else {
import net.minecraft.client.renderer.block.model.BakedQuad;
//?}
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.Direction;
//? if >=1.21.11 {
/*import net.minecraft.resources.Identifier;
*///?} else {
import net.minecraft.resources.ResourceLocation;
//?}
//? if <1.21.10
import net.minecraft.server.packs.resources.ResourceMetadata;
//? if neoforge && >=1.21.11 {
/*import net.neoforged.neoforge.client.model.quad.BakedColors;
import net.neoforged.neoforge.client.model.quad.BakedNormals;
*///?}
import org.joml.Quaternionf;
//? if >=1.21.11
/*import org.joml.Vector3f;*/
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.Random;
//? if <1.21.10
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class VertexBytesTest {

    private final Random random = new Random(1234567);
    private static final VertexFormat[] FORMATS = {DefaultVertexFormat.BLOCK, DefaultVertexFormat./*? if >=26.1 {*//*ENTITY*//*?} else {*/ NEW_ENTITY /*?}*/};

    //? if >=26.4 {
    /*private static final PrimitiveTopology QUADS = PrimitiveTopology.QUADS, LINES = PrimitiveTopology.LINES;
    *///?} else {
    private static final VertexFormat.Mode QUADS = VertexFormat.Mode.QUADS, LINES = VertexFormat.Mode.LINES;
    //?}

    private float value() {
        return random.nextFloat(-24, 24);
    }

    private PoseStack.Pose pose(int index) {
        PoseStack stack = new PoseStack();
        if (index % 5 != 0) {
            stack.translate(value(), value(), value());
            stack.mulPose(new Quaternionf().rotationZYX(value(), value(), value())/*? if >=26.4 {*//*.get(new org.joml.Matrix4f())*//*?}*/);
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
            BufferBuilder builder = new BufferBuilder(expected, QUADS, format);
            int stride = DirectVertexWriter.stride(actual, QUADS, format);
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
                //? if >=1.21.10 {
                /*cube.polygons[0].vertices()[0] = new ModelPart.Vertex(-0f, value(), value(), value(), value());
                cube.polygons[0].vertices()[2] = cube.polygons[2].vertices()[3];
                *///?} else {
                cube.polygons[0].normal.set(value(), value(), value());
                cube.polygons[0].vertices[0].pos.set(-0f, value(), value());
                cube.polygons[0].vertices[2] = cube.polygons[2].vertices[3];
                //?}
                compare(format, draw);
            }
        }
    }

    private static SpriteContents picture() {
        return new SpriteContents(/*? if >=1.21.11 {*//*Identifier*//*?} else {*/ ResourceLocation /*?}*/.withDefaultNamespace("chest"),
                new FrameSize(64, 48), new NativeImage(64, 48, false)/*? if <1.21.10 {*/, ResourceMetadata.EMPTY/*?}*/);
    }

    /** Chests, signs, beds and shields: the texture coordinates of the model become those of a sprite in the atlas. */
    @Test
    void cubesDrawnThroughASprite() throws ReflectiveOperationException {
        try (SpriteContents contents = picture()) {
            var constructor = TextureAtlasSprite.class.getDeclaredConstructor(contents.name().getClass(), SpriteContents.class,
                    int.class, int.class, int.class, int.class/*? if >=1.21.11 {*//*, int.class*//*?}*/);
            constructor.setAccessible(true);
            for (VertexFormat format : FORMATS) {
                for (int i = 0; i < 256; i++) {
                    TextureAtlasSprite sprite = constructor.newInstance(contents.name(), contents, 1024, 512, random.nextInt(960), random.nextInt(464)/*? if >=1.21.11 {*//*, i % 3*//*?}*/);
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
        try (SpriteContents contents = picture();
             ByteBufferBuilder store = new ByteBufferBuilder(32)) {
            TextureAtlasSprite sprite = new TextureAtlasSprite(contents.name(), contents, 1024, 512, 0, 0/*? if >=1.21.11 {*//*, 0*//*?}*/) {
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

    //? if >=1.21.11 {
    /*@Test
    void bakedQuads() {
        for (VertexFormat format : FORMATS) {
            for (int i = 0; i < 4096; i++) {
                PoseStack.Pose pose = pose(i);
                Vector3f[] at = new Vector3f[4];
                long[] sprite = new long[4];
                int[] colors = new int[4], normals = new int[4], lights = new int[4];
                float[] brightness = new float[4];
                boolean alike = (i & 8) == 0; // as in nearly all of the game's
                for (int j = 0; j < 4; j++) {
                    at[j] = new Vector3f(value(), value(), i % 7 == 0 ? -0f : value());
                    sprite[j] = random.nextLong();
                    colors[j] = alike && j > 0 ? colors[0] : random.nextInt(3) == 0 ? -1 : random.nextInt();
                    normals[j] = alike && j > 0 ? normals[0] : random.nextBoolean() ? 0 : random.nextInt();
                    lights[j] = random.nextInt();
                    brightness[j] = (i & 16) == 0 ? 1.0F : random.nextFloat();
                }
                int emission = i % 3 == 0 ? random.nextInt(16) : 0;
                Direction side = Direction.values()[i % 6];
                //? if >=26.1 {
                var material = new BakedQuad.MaterialInfo(null, null, null/^? if >=26.4 {^/, null, null/^?}^/, 0, /^? if >=26.4 {^/null/^?} else {^//^true^//^?}^/, emission);
                //?}
                BakedQuad quad = new BakedQuad(at[0], at[1], at[2], at[3], sprite[0], sprite[1], sprite[2], sprite[3],
                        /^? if >=26.1 {^/side, material/^?} else {^//^0, side, null, true, emission^//^?}^/
                        /^? if neoforge {^/, BakedNormals.of(normals[0], normals[1], normals[2], normals[3]),
                        BakedColors.of(colors[0], colors[1], colors[2], colors[3])/^? if <26.1 {^//^, true^//^?}^//^?}^/);
                int overlay = random.nextInt();
                //? if >=26.1 {
                QuadInstance instance = new QuadInstance();
                instance.setOverlayCoords(overlay);
                instance.setColor(random.nextInt());
                for (int j = 0; j < 4; j++) {
                    instance.setLightCoords(j, lights[j]);
                    //? if >=26.4 {
                    instance.setBrightness(j, (short) (brightness[j] * 255));
                    //?} else {
                    /^instance.setColor(j, random.nextInt());
                    ^///?}
                }
                compare(format, (vanilla, direct) -> {
                    vanilla.putBakedQuad(pose, quad, instance);
                    assertTrue(QuadCompiler.write(direct, pose, quad, instance));
                });
                //?} else {
                /^float r = random.nextFloat(), g = random.nextFloat(), b = random.nextFloat(), a = random.nextFloat();
                boolean uniform = (i & 2) == 0;
                compare(format, (vanilla, direct) -> {
                    if (uniform) {
                        vanilla.putBulkData(pose, quad, r, g, b, a, lights[0], overlay);
                        assertTrue(QuadCompiler.write(direct, pose, quad, null, r, g, b, a, null, lights[0], overlay));
                    } else {
                        vanilla.putBulkData(pose, quad, brightness, r, g, b, a, lights, overlay);
                        assertTrue(QuadCompiler.write(direct, pose, quad, brightness, r, g, b, a, lights, 0, overlay));
                    }
                });
                ^///?}
            }
        }
    }
    *///?} else {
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
                BakedQuad quad = new BakedQuad(data, 0, Direction.values()[i % 6], null, true/*? if >=1.21.10 {*//*, i % 3 == 0 ? random.nextInt(16) : 0*//*?}*/);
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

    //?}
    //? if =1.21.11 || >=26.4 {
    /*private static class Square extends QuadParticleRenderState {
        void draw(BufferBuilder vanilla, DirectVertexWriter direct, float x, float y, float z, Quaternionf q,
                  float size, float u0, float u1, float v0, float v1, int color, int light) {
            renderRotatedQuad(vanilla, x, y, z, q.x, q.y, q.z, q.w, size, u0, u1, v0, v1, color, light);
            ParticleCompiler.write(direct, x, y, z, q.x, q.y, q.z, q.w, size, u0, u1, v0, v1, color, light);
        }
    }

    @Test
    void particles() {
        Square square = new Square();
        for (int i = 0; i < 4096; i++) {
            Quaternionf q = switch (i % 3) {
                case 0 -> new Quaternionf();
                case 1 -> new Quaternionf().rotationXYZ(value(), value(), value());
                default -> new Quaternionf(value(), value(), value(), value());
            };
            float x = i % 7 == 0 ? -0f : value(), y = value(), z = value();
            compare(DefaultVertexFormat.PARTICLE, (vanilla, direct) ->
                    square.draw(vanilla, direct, x, y, z, q, value(), value(), value(), value(), value(), random.nextInt(), random.nextInt()));
        }
    }
    *///?} elif <1.21.10 {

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

    //?}

    @Test
    void onlyVanillaQuadBuilders() {
        try (ByteBufferBuilder buffer = new ByteBufferBuilder(256)) {
            class Custom extends BufferBuilder implements DirectVertexWriter {
                Custom() { super(buffer, QUADS, DefaultVertexFormat.BLOCK); }
                public int tessera$stride() { return BLOCK; }
                public long tessera$reserveVertices(int count) { throw new AssertionError(); }
            }
            assertNull(DirectVertexWriter.model(new Custom()));
            assertEquals(0, DirectVertexWriter.stride(buffer, LINES, DefaultVertexFormat.BLOCK));
            assertEquals(0, DirectVertexWriter.stride(buffer, QUADS, DefaultVertexFormat.POSITION));
        }
    }
}
//?}
