package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.EntityMipmaps;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.selftest.ShaderBench.Rectangle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SimpleTexture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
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
        for (Map.Entry<?, ?> entry : GlTextures.loadedTextures(Minecraft.getInstance().getTextureManager()).entrySet()) {
            if (!String.valueOf(entry.getKey()).contains("textures/entity/") || !(entry.getValue() instanceof SimpleTexture texture)
                    || texture.getClass() != SimpleTexture.class) {
                continue;
            }
            int glId = GlTextures.glId(texture);
            GlTextures.bindTexture(glId);
            int width = Pixels.parameter(0, GL11.GL_TEXTURE_WIDTH), last = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL);
            if (width < 64 || width > LARGEST || Pixels.parameter(0, GL11.GL_TEXTURE_HEIGHT) > LARGEST) {
                continue;
            }
            if (last < 3 || last > 12 || Pixels.parameter(3, GL11.GL_TEXTURE_WIDTH) != width >> 3) {
                without++;
            } else {
                boolean blocks = Pixels.parameter(0, GL13.GL_TEXTURE_COMPRESSED) != 0;
                compressed += blocks ? 1 : 0;
                names.add(blocks ? 0 : names.size(), glId);
                ByteBuffer mark = Pixels.read(last, Pixels.parameter(last, GL11.GL_TEXTURE_WIDTH), Pixels.parameter(last, GL11.GL_TEXTURE_HEIGHT));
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
        try {
            for (int i = 0; i < names.size(); i++) {
                GlTextures.bindTexture(names.get(i));
                int width = Pixels.parameter(0, GL11.GL_TEXTURE_WIDTH), height = Pixels.parameter(0, GL11.GL_TEXTURE_HEIGHT), x = i % COLUMNS * CELL, y = i / COLUMNS * LARGEST;
                for (int level : new int[]{0, 2}) {
                    rectangles.add(new Rectangle(0, 0, 1, 1, level == 0 ? x : x + LARGEST, y, width >> level, height >> level, 1));
                    textures.add(names.get(i));
                    levels.add(Pixels.read(level, width >> level, height >> level));
                }
            }
            for (TextureFilter filter : TextureFilter.values()) {
                ok &= checkFilter(filter, rectangles, textures, levels, out);
            }
        } finally {
            levels.forEach(MemoryUtil::memFree);
        }
        return ok;
    }

    /** Even rectangles are textures at their own size, odd ones the third level of the one before. */
    private static boolean checkFilter(TextureFilter filter, List<Rectangle> rectangles, List<Integer> textures, List<ByteBuffer> levels,
                                       List<String> out) {
        ByteBuffer drawn = ShaderBench.draw(ShaderBench.VERTEX, AtlasShaders.rewriteForEntities(ShaderBench.FRAGMENT, filter, 8), textures, SIDE, rectangles);
        if (drawn == null) {
            out.add("  the shader for entities and " + filter + " does not compile or link");
            return false;
        }
        int changed = 0, glowing = 0, each = rectangles.size() / 2;
        double[] sum = new double[2];
        double worst = Pixels.Error.SAME;
        try {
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
                glowing += invisibleWithColour(drawn, place) > 0 ? 1 : 0;
            }
        } finally {
            MemoryUtil.memFree(drawn);
        }
        // Of a cutout texture the drawn alpha is 0 or 255, that of the level in between: 20 dB is as close as some get.
        boolean right = changed == 0 && glowing == 0 && sum[1] / each > 24;
        out.add(String.format("  %s: at their own size %.1f dB from themselves, %d changed; at a quarter %.1f dB from their third level (worst %.1f); %d with a colour where nothing is drawn%s",
                filter, sum[0] / each, changed, sum[1] / each, worst, glowing, right ? "" : " (NOT as they should be)"));
        return right;
    }

    /** Texels without alpha that have a colour: the game would add it to what is behind, as it does for glowing eyes. */
    private static int invisibleWithColour(ByteBuffer image, Rectangle place) {
        int count = 0;
        for (int y = place.y(); y < place.y() + place.height(); y++) {
            for (int x = place.x(); x < place.x() + place.width(); x++) {
                int abgr = image.getInt((y * SIDE + x) * 4);
                count += abgr >>> 24 == 0 && abgr != 0 ? 1 : 0;
            }
        }
        return count;
    }

    /** Off by a little once compressed. */
    private static int cut(int abgr) {
        int alpha = abgr >>> 24;
        return alpha < 4 ? 0 : alpha > 251 ? abgr | 0xFF000000 : abgr;
    }
}
