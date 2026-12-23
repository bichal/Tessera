package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.EntityMipmaps;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.selftest.ShaderBench.Rectangle;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code entityMipmaps}: entity textures have levels of ours, compressed or not; drawn at their own size they are what they
 * were, and at a quarter of it what their third level is.
 */
final class EntityCheck {

    /** The image drawn: cells with room for a texture of the largest size looked at and, next to it, a quarter of it. */
    private static final int SIDE = 1024, LARGEST = 128, CELL = LARGEST + LARGEST / 4, COLUMNS = SIDE / CELL, TEXTURES = COLUMNS * (SIDE / LARGEST);

    private EntityCheck() {
    }

    static boolean run(List<String> out) {
        List<Integer> names = new ArrayList<>();
        int without = 0, compressed = 0, unmarked = 0;
        for (Map.Entry<?, ?> entry : TesseraCompat.loadedTextures(Minecraft.getInstance().getTextureManager()).entrySet()) {
            if (!String.valueOf(entry.getKey()).contains("textures/entity/") || !(entry.getValue() instanceof net.minecraft.client.renderer.texture.SimpleTexture texture)
                    || texture.getClass() != net.minecraft.client.renderer.texture.SimpleTexture.class) {
                continue;
            }
            int glId = TesseraCompat.glId(texture);
            TesseraCompat.bindTexture(glId);
            int width = level(0, GL11.GL_TEXTURE_WIDTH), last = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL);
            if (width < 64 || width > LARGEST || level(0, GL11.GL_TEXTURE_HEIGHT) > LARGEST) {
                continue;
            }
            if (last < 3 || last > 12 || level(3, GL11.GL_TEXTURE_WIDTH) != width >> 3) {
                without++;
            } else {
                boolean blocks = level(0, GL13.GL_TEXTURE_COMPRESSED) != 0;
                compressed += blocks ? 1 : 0;
                names.add(blocks ? 0 : names.size(), glId);
                ByteBuffer mark = read(last, level(last, GL11.GL_TEXTURE_WIDTH), level(last, GL11.GL_TEXTURE_HEIGHT));
                unmarked += EntityMipmaps.isMark(mark.getInt(0)) ? 0 : 1;
                MemoryUtil.memFree(mark);
            }
        }
        int all = names.size();
        names.subList(Math.min(TEXTURES, all), all).clear();
        boolean ok = all > 20 && EntityMipmaps.made() > 0 && unmarked == 0;
        out.add(String.format("entity textures given mip levels: %d (%d ms); %d have them (%d compressed, %d without the mark), %d of a size for them do not; %d drawn%s",
                EntityMipmaps.made(), EntityMipmaps.millis(), all, compressed, unmarked, without, names.size(), ok ? "" : " (NOT enough)"));
        // Each at its own size, and next to that at a quarter of it: all of them in one image, as compiling the shaders is slow.
        List<Rectangle> rectangles = new ArrayList<>();
        List<Integer> textures = new ArrayList<>();
        List<ByteBuffer> levels = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            TesseraCompat.bindTexture(names.get(i));
            int width = level(0, GL11.GL_TEXTURE_WIDTH), height = level(0, GL11.GL_TEXTURE_HEIGHT), x = i % COLUMNS * CELL, y = i / COLUMNS * LARGEST;
            for (int level : new int[]{0, 2}) {
                rectangles.add(new Rectangle(0, 0, 1, 1, level == 0 ? x : x + LARGEST, y, width >> level, height >> level, 1));
                textures.add(names.get(i));
                levels.add(read(level, width >> level, height >> level));
            }
        }
        for (TextureFilter filter : TextureFilter.values()) {
            ByteBuffer drawn = ShaderBench.draw(ShaderBench.VERTEX, AtlasShaders.rewriteForEntities(ShaderBench.FRAGMENT, filter, 8), textures, SIDE, rectangles);
            if (drawn == null) {
                out.add("  the shader for entities and " + filter + " does not compile or link");
                return false;
            }
            int changed = 0;
            double[] sum = new double[2];
            double worst = 99;
            for (int i = 0; i < rectangles.size(); i++) {
                Rectangle place = rectangles.get(i);
                ByteBuffer level = levels.get(i);
                boolean own = i % 2 == 0;
                double psnr = ShaderBench.psnr(drawn, SIDE, place.x(), place.y(), place.width(), place.height(), (x, y) -> {
                    int abgr = level.getInt((y * place.width() + x) * 4);
                    return own ? cut(abgr) : abgr;
                });
                sum[i % 2] += psnr;
                changed += own && psnr < 35 ? 1 : 0;
                worst = own ? worst : Math.min(worst, psnr);
            }
            MemoryUtil.memFree(drawn);
            // Of a cutout texture the drawn alpha is 0 or 255, that of the level in between: 20 dB is as close as some get.
            boolean right = changed == 0 && sum[1] / names.size() > 24;
            out.add(String.format("  %s: at their own size %.1f dB from themselves, %d changed; at a quarter %.1f dB from their third level (worst %.1f)%s",
                    filter, sum[0] / names.size(), changed, sum[1] / names.size(), worst, right ? "" : " (NOT as they should be)"));
            ok &= right;
        }
        levels.forEach(MemoryUtil::memFree);
        return ok;
    }

    /** Off by a little once compressed. */
    private static int cut(int abgr) {
        int alpha = abgr >>> 24;
        return alpha < 4 ? 0 : alpha > 251 ? abgr | 0xFF000000 : abgr;
    }

    private static int level(int level, int what) {
        return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, what);
    }

    private static ByteBuffer read(int level, int width, int height) {
        ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return pixels;
    }
}
