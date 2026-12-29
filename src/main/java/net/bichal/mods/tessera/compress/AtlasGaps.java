package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.gpu.GpuBlocks;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The space between an atlas's sprites. The game never writes to it, so it holds whatever that memory held before, which after
 * a reload is another texture: {@code everythingOnGpu}, which reads the atlas as it is, would encode noise there.
 */
final class AtlasGaps {

    private AtlasGaps() {
    }

    /** Makes it empty at every mip level. Render thread, with a GlState open. */
    static void clear(int glId, Collection<TextureAtlasSprite> sprites, int width, int height, int mipLevel) {
        int[][] taken = sprites.stream().map(sprite -> {
            int padding = 2 * GameSprites.padding(sprite);
            return new int[]{sprite.getX(), sprite.getY(), sprite.getX() + sprite.contents().width() + padding,
                    sprite.getY() + sprite.contents().height() + padding};
        }).toArray(int[][]::new);
        List<int[]> gaps = between(taken, width, height);
        if (gaps.isEmpty()) {
            return;
        }
        int[] scissor = new int[4];
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissor);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        try {
            float[] empty = new float[4];
            for (int level = 0; level <= mipLevel; level++) {
                GpuBlocks.drawTo(glId, level, Math.max(1, width >> level), Math.max(1, height >> level));
                int up = (1 << level) - 1;
                for (int[] gap : gaps) {
                    // Only texels that are of no sprite, not even in part.
                    int x = gap[0] + up >> level, y = gap[1] + up >> level, w = (gap[2] >> level) - x, h = (gap[3] >> level) - y;
                    if (w > 0 && h > 0) {
                        GL11.glScissor(x, y, w, h);
                        GL30.glClearBufferfv(GL11.GL_COLOR, 0, empty);
                    }
                }
            }
        } finally {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
            GpuBlocks.detach();
        }
    }

    /**
     * What a set of rectangles leaves of an area, as rectangles that do not overlap: left, top, right and bottom, the last two
     * outside of it, like those that are given.
     */
    static List<int[]> between(int[][] taken, int width, int height) {
        int[][] byLeft = taken.clone();
        Arrays.sort(byLeft, (a, b) -> Integer.compare(a[0], b[0]));
        int[] rows = IntStream.concat(IntStream.of(0, height), Arrays.stream(taken).flatMapToInt(rect ->
                IntStream.of(rect[1], rect[3]))).filter(y -> y >= 0 && y <= height).sorted().distinct().toArray();
        List<int[]> gaps = new ArrayList<>(), above = new ArrayList<>();
        for (int i = 0; i + 1 < rows.length; i++) {
            int top = rows[i], bottom = rows[i + 1], x = 0;
            List<int[]> here = new ArrayList<>();
            for (int[] rect : byLeft) {
                if (rect[1] < bottom && rect[3] > top) {
                    if (rect[0] > x) {
                        here.add(new int[]{x, top, Math.min(rect[0], width), bottom});
                    }
                    x = Math.max(x, rect[2]);
                }
            }
            if (x < width) {
                here.add(new int[]{x, top, width, bottom});
            }
            // One that goes on from the row above is the same one.
            for (int j = 0; j < here.size(); j++) {
                int[] gap = here.get(j);
                for (int[] other : above) {
                    if (other[0] == gap[0] && other[2] == gap[2]) {
                        other[3] = bottom;
                        here.set(j, other);
                        gap = null;
                        break;
                    }
                }
                if (gap != null) {
                    gaps.add(gap);
                }
            }
            above = here;
        }
        return gaps;
    }
}
