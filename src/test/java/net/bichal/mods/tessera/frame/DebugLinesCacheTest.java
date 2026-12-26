//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.frame;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebugLinesCacheTest {

    private record DirectWriter(ByteBufferBuilder store, int vertexSize) implements FrameBufferWriter {
        @Override
        public boolean tessera$matchesFrameFormat(VertexFormat expectedFormat) {
            return expectedFormat.getVertexSize() == vertexSize;
        }

        @Override
        public int tessera$frameVertexSize() {
            return vertexSize;
        }

        @Override
        public long tessera$frameReserve(int vertexCount) {
            return store.reserve(vertexCount * vertexSize);
        }
    }

    @Test
    void fillRectMatchesVanillaGuiFillBitForBit() {
        Random random = new Random(135792468L);
        for (int i = 0; i < 256; i++) {
            int minX = random.nextInt(-50, 800);
            int maxX = random.nextInt(-50, 800);
            int minY = random.nextInt(-50, 600);
            int maxY = random.nextInt(-50, 600);
            float z = (i % 4 == 0) ? 0.0F : random.nextInt(-200, 3000);
            Matrix4f pose = new Matrix4f().translate(0.0F, 0.0F, z);
            int color = random.nextInt();

            try (ByteBufferBuilder expected = new ByteBufferBuilder(256);
                 ByteBufferBuilder actual = new ByteBufferBuilder(256)) {
                // Seed identically so unwritten padding bytes would be detected.
                for (ByteBufferBuilder b : new ByteBufferBuilder[]{expected, actual}) {
                    MemoryUtil.memSet(b.reserve(256), 0xA5, 256);
                    b.build().close();
                }

                // Vanilla GuiGraphics.fill(RenderType.gui(), minX, minY, maxX, maxY, 0, color)
                int x0 = minX, x1 = maxX, y0 = minY, y1 = maxY;
                if (x0 < x1) {
                    int t = x0;
                    x0 = x1;
                    x1 = t;
                }
                if (y0 < y1) {
                    int t = y0;
                    y0 = y1;
                    y1 = t;
                }
                BufferBuilder vanilla = new BufferBuilder(expected, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                vanilla.addVertex(pose, (float) x0, (float) y0, 0.0F).setColor(color);
                vanilla.addVertex(pose, (float) x0, (float) y1, 0.0F).setColor(color);
                vanilla.addVertex(pose, (float) x1, (float) y1, 0.0F).setColor(color);
                vanilla.addVertex(pose, (float) x1, (float) y0, 0.0F).setColor(color);

                FrameBufferWriter.fillRect(new DirectWriter(actual, DefaultVertexFormat.POSITION_COLOR.getVertexSize()),
                        minX, minY, maxX, maxY, z, color);

                try (MeshData mesh = vanilla.buildOrThrow(); ByteBufferBuilder.Result raw = actual.build()) {
                    ByteBuffer a = mesh.vertexBuffer();
                    ByteBuffer b = raw.byteBuffer();
                    assertEquals(a.remaining(), b.remaining());
                    assertEquals(-1, a.mismatch(b), "first differing byte at trial " + i);
                }
            }
        }
    }

    @Test
    void copyWordsReplaysRecordedTextQuadsBitForBit() {
        Random random = new Random(246813579L);
        try (ByteBufferBuilder expected = new ByteBufferBuilder(4096);
             ByteBufferBuilder actual = new ByteBufferBuilder(4096)) {
            BufferBuilder vanilla = new BufferBuilder(expected, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            int quads = 37;
            for (int q = 0; q < quads; q++) {
                for (int v = 0; v < 4; v++) {
                    vanilla.addVertex(random.nextFloat(-500, 500), random.nextFloat(-500, 500), 0.0F)
                            .setColor(random.nextInt())
                            .setUv(random.nextFloat(), random.nextFloat())
                            .setLight(random.nextInt());
                }
            }
            try (MeshData mesh = vanilla.buildOrThrow()) {
                ByteBuffer src = mesh.vertexBuffer();
                long[] words = new long[src.remaining() >>> 3];
                for (int i = 0; i < words.length; i++) {
                    words[i] = src.getLong(src.position() + (i << 3));
                }
                FrameBufferWriter.copyLongs(
                        new DirectWriter(actual, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP.getVertexSize()),
                        words, quads * 4);
                try (ByteBufferBuilder.Result raw = actual.build()) {
                    ByteBuffer b = raw.byteBuffer();
                    assertEquals(src.remaining(), b.remaining());
                    assertEquals(-1, src.mismatch(b));
                }
            }
        }
    }

    @Test
    void detectsObfuscatedFormattingAndIdentityMatrix() {
        assertFalse(DebugLinesCache.hasObfuscatedFormatting("XYZ: 32.500 / 70.000 / 64.500"));
        assertFalse(DebugLinesCache.hasObfuscatedFormatting("\u00a7d[Tessera]\u00a7r \u00a7aENABLED\u00a7r"));
        assertFalse(DebugLinesCache.hasObfuscatedFormatting("trailing \u00a7"));
        assertTrue(DebugLinesCache.hasObfuscatedFormatting("hello \u00a7kworld"));
        assertTrue(DebugLinesCache.hasObfuscatedFormatting("\u00a7Ksecret"));

        assertEquals(net.minecraft.ChatFormatting.OBFUSCATED, net.minecraft.ChatFormatting.getByCode('\u212a'));
        assertTrue(DebugLinesCache.hasObfuscatedFormatting("\u00a7\u212asecret"));

        assertTrue(DebugLinesCache.isPureZTranslation(new Matrix4f()));
        assertTrue(DebugLinesCache.isPureZTranslation(new Matrix4f().translate(0.0F, 0.0F, 2600.0F)));
        assertFalse(DebugLinesCache.isPureZTranslation(new Matrix4f().translate(1.0F, 0.0F, 0.0F)));
        assertFalse(DebugLinesCache.isPureZTranslation(new Matrix4f().scale(2.0F, 2.0F, 1.0F)));

        assertTrue(DebugLinesCache.sameMatrix(new Matrix4f().translate(0, 0, 2600), new Matrix4f().translate(0, 0, 2600)));
        assertFalse(DebugLinesCache.sameMatrix(new Matrix4f().translate(0, 0, 2600), new Matrix4f().translate(0, 0, 2800)));
    }

    @Test
    void debugCacheKeysMatchExactCoordinatesAndIdentity() {
        Object r1 = new Object(), r2 = new Object();
        var noise = new DebugCaches.NoiseLine(r1, 10, 64, -20, "NoiseRouter ...");
        assertTrue(noise.matches(r1, 10, 64, -20));
        assertFalse(noise.matches(r2, 10, 64, -20));
        assertFalse(noise.matches(r1, 11, 64, -20));
        assertFalse(noise.matches(r1, 10, 65, -20));
        assertFalse(noise.matches(r1, 10, 64, -21));

        var biome = new DebugCaches.BiomeLine(r1, 2, 16, -5, "Biome builder ...");
        assertTrue(biome.matches(r1, 2, 16, -5));
        assertFalse(biome.matches(r2, 2, 16, -5));
        assertFalse(biome.matches(r1, 3, 16, -5));

        int before = DebugCaches.fontGeneration();
        DebugCaches.fontReloaded();
        assertEquals(before + 1, DebugCaches.fontGeneration());
    }
}
//?}
