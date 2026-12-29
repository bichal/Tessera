//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.frame;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Per-row cache of measured widths and baked glyph vertices for {@code DebugScreenOverlay.renderLines}.
 *
 * <p>On most frames nearly every F3 line is identical to the previous frame, yet vanilla measures every string twice
 * with {@link Font#width(String)} and re-decomposes every character through {@link Font#drawInBatch}. Recording the
 * exact bytes vanilla writes per row and replaying them via {@link FrameBufferWriter} produces bit-for-bit identical
 * vertex buffers while avoiding repeated string measurement, formatting parsing and glyph lookup.
 */
public final class DebugLinesCache {

    private static final int LINE_HEIGHT = 9;
    private static final int BG_COLOR = -1873784752;
    private static final int TEXT_COLOR = 14737632;
    private static final int FULL_LIGHT = 15728880;

    record Chunk(RenderType type, VertexFormat format, int vertexCount, long[] words) {
    }

    record CachedLine(String text, int guiWidth, int y, int width, Chunk[] chunks) {
    }

    private static final class Side {
        CachedLine[] slots = new CachedLine[64];
        int used;

        void clear() {
            Arrays.fill(slots, 0, used, null);
            used = 0;
        }

        void ensureSize(int size) {
            if (slots.length < size) {
                slots = Arrays.copyOf(slots, Math.max(size, slots.length * 2));
            }
        }
    }

    private final Side left = new Side();
    private final Side right = new Side();
    private final Matrix4f lastPose = new Matrix4f();
    private boolean hasPose;
    private int[] widths = new int[64];
    private CachedLine[] hits = new CachedLine[64];
    private Font lastFont;
    private int lastFontGen = -1;
    private boolean lastBidi;
    /** For the lines that have changed, as those with the place and the time do in every frame. Null until there is one. */
    private ByteBufferBuilder scratch;
    private Recorder recorder;

    public void clear() {
        left.clear();
        right.clear();
        hasPose = false;
        lastFont = null;
        lastFontGen = -1;
    }

    public boolean renderLines(GuiGraphics guiGraphics, boolean managed, Font font, List<String> lines, boolean leftSide) {
        if (!FrameSpeed.debug || !FrameSpeed.gui || !managed || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
            return false;
        }
        MultiBufferSource.BufferSource bufferSource = guiGraphics.bufferSource();
        if (bufferSource.getClass() != MultiBufferSource.BufferSource.class) {
            return false;
        }
        Matrix4f pose = guiGraphics.pose().last().pose();
        int gen = DebugCaches.fontGeneration();
        boolean bidi = font.isBidirectional();
        if (!hasPose || !sameMatrix(pose, lastPose) || font != lastFont || gen != lastFontGen || bidi != lastBidi) {
            left.clear();
            right.clear();
            lastPose.set(pose);
            hasPose = true;
            lastFont = font;
            lastFontGen = gen;
            lastBidi = bidi;
        }

        int count = lines.size();
        Side side = leftSide ? left : right;
        if (count == 0) {
            side.clear();
            return true;
        }

        side.ensureSize(count);
        if (widths.length < count) {
            int next = Math.max(count, widths.length * 2);
            widths = new int[next];
            hits = new CachedLine[next];
        }

        int guiWidth = guiGraphics.guiWidth();
        boolean done = false;
        try {
            for (int j = 0; j < count; j++) {
                String s = lines.get(j);
                if (s == null || s.isEmpty()) {
                    widths[j] = -1;
                    hits[j] = null;
                    side.slots[j] = null;
                    continue;
                }
                int y = 2 + LINE_HEIGHT * j;
                CachedLine slot = side.slots[j];
                if (slot != null && (slot.text == s || slot.text.equals(s)) && slot.guiWidth == guiWidth && slot.y == y) {
                    widths[j] = slot.width;
                    hits[j] = slot;
                } else {
                    int w = font.width(s);
                    widths[j] = w;
                    if (hasObfuscatedFormatting(s)) {
                        hits[j] = null;
                        side.slots[j] = null;
                    } else {
                        if (scratch == null) {
                            scratch = new ByteBufferBuilder(8192);
                            recorder = new Recorder(scratch);
                        }
                        int x = leftSide ? 2 : guiWidth - 2 - w;
                        CachedLine baked = bakeLine(font, s, guiWidth, x, y, w, pose, bidi, recorder);
                        hits[j] = baked;
                        side.slots[j] = baked;
                    }
                }
            }
            if (side.used > count) {
                Arrays.fill(side.slots, count, side.used, null);
            }
            side.used = count;
            done = true;
        } finally {
            if (!done && scratch != null) {
                scratch.close(); // an error may have left it in the middle
                scratch = null;
            }
        }

        // Pass 1: backgrounds, matching vanilla's RenderType.gui() vertex order.
        boolean pureZ = isPureZTranslation(pose);
        float z = pose.m32();
        VertexConsumer bgConsumer = null;
        FrameBufferWriter bgWriter = null;
        for (int j = 0; j < count; j++) {
            int w = widths[j];
            if (w < 0) {
                continue;
            }
            if (bgConsumer == null) {
                bgConsumer = bufferSource.getBuffer(RenderType.gui());
                bgWriter = pureZ ? FrameBufferWriter.of(bgConsumer, DefaultVertexFormat.POSITION_COLOR) : null;
            }
            int l = leftSide ? 2 : guiWidth - 2 - w;
            int y = 2 + LINE_HEIGHT * j;
            if (bgWriter != null) {
                FrameBufferWriter.fillRect(bgWriter, l - 1, y - 1, l + w + 1, y + LINE_HEIGHT - 1, z, BG_COLOR);
            } else {
                guiGraphics.fill(l - 1, y - 1, l + w + 1, y + LINE_HEIGHT - 1, BG_COLOR);
            }
        }

        // Pass 2: text, replaying the exact recorded vertex bytes into the game's BufferBuilder.
        RenderType lastType = null;
        FrameBufferWriter lastWriter = null;
        for (int j = 0; j < count; j++) {
            int w = widths[j];
            if (w < 0) {
                continue;
            }
            CachedLine line = hits[j];
            if (line == null) {
                int l = leftSide ? 2 : guiWidth - 2 - w;
                int y = 2 + LINE_HEIGHT * j;
                guiGraphics.drawString(font, lines.get(j), l, y, TEXT_COLOR, false);
                lastType = null;
                lastWriter = null;
                continue;
            }
            Chunk[] chunks = line.chunks;
            for (int c = 0; c < chunks.length; c++) {
                Chunk chunk = chunks[c];
                if (chunk.type != lastType) {
                    lastType = chunk.type;
                    lastWriter = FrameBufferWriter.of(bufferSource.getBuffer(lastType), chunk.format);
                }
                if (lastWriter != null && lastWriter.tessera$frameVertexSize() == chunk.format.getVertexSize()) {
                    FrameBufferWriter.copyLongs(lastWriter, chunk.words, chunk.vertexCount);
                } else {
                    int l = leftSide ? 2 : guiWidth - 2 - w;
                    int y = 2 + LINE_HEIGHT * j;
                    guiGraphics.drawString(font, lines.get(j), l, y, TEXT_COLOR, false);
                    lastType = null;
                    lastWriter = null;
                    break;
                }
            }
        }
        return true;
    }

    static CachedLine bakeLine(Font font, String text, int guiWidth, int x, int y, int width, Matrix4f pose, boolean bidi, Recorder recorder) {
        recorder.reset();
        font.drawInBatch(text, (float) x, (float) y, TEXT_COLOR, false, pose, recorder,
                Font.DisplayMode.NORMAL, 0, FULL_LIGHT, bidi);
        Chunk[] chunks = recorder.finish();
        return chunks == null ? null : new CachedLine(text, guiWidth, y, width, chunks);
    }

    static boolean hasObfuscatedFormatting(String text) {
        int len = text.length() - 1;
        for (int i = 0; i < len; i++) {
            if (text.charAt(i) == '\u00a7') {
                if (Character.toLowerCase(text.charAt(i + 1)) == 'k') {
                    return true;
                }
                i++;
            }
        }
        return false;
    }

    static boolean isPureZTranslation(Matrix4f m) {
        return m.m00() == 1.0F && m.m01() == 0.0F && m.m02() == 0.0F && m.m03() == 0.0F
                && m.m10() == 0.0F && m.m11() == 1.0F && m.m12() == 0.0F && m.m13() == 0.0F
                && m.m20() == 0.0F && m.m21() == 0.0F && m.m22() == 1.0F && m.m23() == 0.0F
                && m.m30() == 0.0F && m.m31() == 0.0F && m.m33() == 1.0F;
    }

    static boolean sameMatrix(Matrix4f a, Matrix4f b) {
        return Float.floatToRawIntBits(a.m00()) == Float.floatToRawIntBits(b.m00())
                && Float.floatToRawIntBits(a.m01()) == Float.floatToRawIntBits(b.m01())
                && Float.floatToRawIntBits(a.m02()) == Float.floatToRawIntBits(b.m02())
                && Float.floatToRawIntBits(a.m03()) == Float.floatToRawIntBits(b.m03())
                && Float.floatToRawIntBits(a.m10()) == Float.floatToRawIntBits(b.m10())
                && Float.floatToRawIntBits(a.m11()) == Float.floatToRawIntBits(b.m11())
                && Float.floatToRawIntBits(a.m12()) == Float.floatToRawIntBits(b.m12())
                && Float.floatToRawIntBits(a.m13()) == Float.floatToRawIntBits(b.m13())
                && Float.floatToRawIntBits(a.m20()) == Float.floatToRawIntBits(b.m20())
                && Float.floatToRawIntBits(a.m21()) == Float.floatToRawIntBits(b.m21())
                && Float.floatToRawIntBits(a.m22()) == Float.floatToRawIntBits(b.m22())
                && Float.floatToRawIntBits(a.m23()) == Float.floatToRawIntBits(b.m23())
                && Float.floatToRawIntBits(a.m30()) == Float.floatToRawIntBits(b.m30())
                && Float.floatToRawIntBits(a.m31()) == Float.floatToRawIntBits(b.m31())
                && Float.floatToRawIntBits(a.m32()) == Float.floatToRawIntBits(b.m32())
                && Float.floatToRawIntBits(a.m33()) == Float.floatToRawIntBits(b.m33());
    }

    static final class Recorder implements MultiBufferSource {
        private final ByteBufferBuilder store;
        private final List<Chunk> chunks = new ArrayList<>(2);
        private RenderType currentType;
        private BufferBuilder currentBuilder;
        private boolean unsupported;

        Recorder(ByteBufferBuilder store) {
            this.store = store;
        }

        void reset() {
            chunks.clear();
            currentType = null;
            currentBuilder = null;
            unsupported = false;
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            if (renderType == currentType && currentBuilder != null) {
                return currentBuilder;
            }
            flushCurrent();
            if (!FrameBufferWriter.isSupported(store, renderType.mode(), renderType.format())) {
                unsupported = true;
            }
            currentType = renderType;
            currentBuilder = new BufferBuilder(store, renderType.mode(), renderType.format());
            return currentBuilder;
        }

        private void flushCurrent() {
            if (currentBuilder == null) {
                return;
            }
            try (MeshData mesh = currentBuilder.build()) {
                if (mesh != null && !unsupported) {
                    ByteBuffer buf = mesh.vertexBuffer();
                    int bytes = buf.remaining();
                    if ((bytes & 7) != 0 || buf.order() != ByteOrder.nativeOrder()) {
                        unsupported = true;
                    } else {
                        long[] words = new long[bytes >>> 3];
                        int pos = buf.position();
                        for (int i = 0; i < words.length; i++) {
                            words[i] = buf.getLong(pos + (i << 3));
                        }
                        chunks.add(new Chunk(currentType, currentType.format(), mesh.drawState().vertexCount(), words));
                    }
                }
            } finally {
                currentBuilder = null;
                currentType = null;
            }
        }

        Chunk[] finish() {
            flushCurrent();
            if (unsupported) {
                return null;
            }
            return chunks.toArray(Chunk[]::new);
        }
    }
}
//?}
