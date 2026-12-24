package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.bichal.mods.tessera.selftest.ShaderBench.Rectangle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * {@code mipStreaming}: the atlas's texture lacks its first levels; sprites that are loaded show every texel of theirs
 * through each of the filters, others as much as the atlas has; and the vertex shaders name the near ones and no others.
 */
final class StreamingCheck {

    private static final int SPRITES = 24, SIDE = 1024;
    private static final double MIN_PSNR = 26, MIN_MEAN_PSNR = 32;

    private StreamingCheck() {
    }

    static boolean run(String name, TextureAtlas atlas, int glId, int width, int height, List<String> out) {
        GlTextures.bindTexture(glId);
        int first = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL);
        boolean ok = first > 0;
        for (int level = 0; level <= first; level++) {
            int have = Pixels.parameter(level, GL11.GL_TEXTURE_WIDTH);
            ok &= have == (level < first ? 0 : width >> first);
        }
        out.add(String.format("%s is streamed: its texture begins at level %d of %dx%d%s; %s", name, first, width, height,
                ok ? "" : " (NOT as it should)", AtlasStreaming.description()));

        List<TextureAtlasSprite> all = GameSprites.textures(atlas).stream()
                .filter(sprite -> AtlasStreaming.idOf(sprite) != 0 && GameSprites.isOpen(sprite.contents().byMipLevel[0])
                        && Math.max(sprite.contents().width(), sprite.contents().height()) <= 256)
                .sorted(Comparator.<TextureAtlasSprite>comparingInt(sprite -> -sprite.contents().width())
                        .thenComparing(sprite -> sprite.contents().name().toString())).toList();
        if (all.isEmpty()) {
            boolean freed = Config.get(Config.RELEASE_SPRITE_IMAGES);
            out.add("  no sprite it could show has its image in memory: " + (freed ? "not compared" : "NOT as it should be"));
            return ok && freed;
        }
        List<TextureAtlasSprite> large = all.stream().filter(sprite -> sprite.contents().width() == all.get(0).contents().width()).toList();
        int step = Math.max(1, large.size() / (2 * SPRITES));
        List<TextureAtlasSprite> near = new ArrayList<>(), far = new ArrayList<>();
        for (int i = 0; i < large.size() && far.size() < SPRITES; i += step) {
            (near.size() <= far.size() ? near : far).add(large.get(i));
        }

        // What the vertex shaders say.
        String vertex = AtlasShaders.rewriteVertices(ShaderBench.VERTEX);
        if (vertex.equals(ShaderBench.VERTEX)) {
            out.add("  the vertex shader was not rewritten");
            return false;
        }
        List<Rectangle> both = new ArrayList<>();
        near.forEach(sprite -> both.add(place(sprite, width, height, 0, 0, 8, 8, 2, 0.02F)));
        far.forEach(sprite -> both.add(place(sprite, width, height, 0, 0, 8, 8, 500, 0.02F)));
        ByteBuffer[] image = new ByteBuffer[1];
        TreeSet<Integer> seen = new TreeSet<>(AtlasStreaming.seenBy(() -> image[0] = ShaderBench.draw(vertex, ShaderBench.FRAGMENT, glId, 16, both)));
        if (image[0] == null) {
            out.add("  the rewritten vertex shader does not compile or link");
            return false;
        }
        MemoryUtil.memFree(image[0]);
        TreeSet<Integer> expected = new TreeSet<>(near.stream().map(AtlasStreaming::idOf).toList());
        out.add(String.format("  drawn near: %d sprites, far: %d; the vertex shaders say %d are near%s", near.size(), far.size(), seen.size(),
                seen.equals(expected) ? "" : " (NOT the right ones)"));
        ok &= seen.equals(expected);

        // What there is to see of them, one texel to a pixel.
        int loaded = AtlasStreaming.loadNow(near);
        int tile = near.get(0).contents().width(), columns = SIDE / tile;
        List<Rectangle> rectangles = new ArrayList<>();
        List<TextureAtlasSprite> drawn = new ArrayList<>();
        for (List<TextureAtlasSprite> kind : List.of(near, far)) {
            for (int i = 0; i < Math.min(kind.size(), columns * columns / 2); i++) {
                TextureAtlasSprite sprite = kind.get(i);
                int at = (kind == near ? 0 : columns * columns / 2) + i;
                rectangles.add(place(sprite, width, height, at % columns * tile, at / columns * tile, sprite.contents().width(),
                        sprite.contents().height(), 1, 0));
                drawn.add(sprite);
            }
        }
        for (TextureFilter filter : new TextureFilter[]{TextureFilter.GAME, TextureFilter.SMOOTH, TextureFilter.BICUBIC}) {
            ByteBuffer pixels = ShaderBench.draw(ShaderBench.VERTEX, AtlasShaders.rewriteStreamed(ShaderBench.FRAGMENT, filter, 8, TextureView.OFF), glId,
                    SIDE, rectangles);
            if (pixels == null) {
                out.add("  the shader for a streamed atlas and " + filter + " does not compile or link");
                return false;
            }
            double sharp = 0, blurred = 0, worst = Pixels.Error.SAME;
            int sharpCount = 0;
            for (int i = 0; i < drawn.size(); i++) {
                TextureAtlasSprite sprite = drawn.get(i);
                Rectangle place = rectangles.get(i);
                double psnr = ShaderBench.psnr(pixels, SIDE, place.x(), place.y(), place.width(), place.height(),
                        (x, y) -> GameSprites.abgr(sprite.contents().byMipLevel[0], x, y));
                if (near.contains(sprite)) {
                    sharp += psnr;
                    sharpCount++;
                    worst = Math.min(worst, psnr);
                } else {
                    blurred += psnr;
                }
            }
            MemoryUtil.memFree(pixels);
            sharp /= Math.max(1, sharpCount);
            blurred /= Math.max(1, drawn.size() - sharpCount);
            boolean right = loaded == near.size() && (filter == TextureFilter.BICUBIC || worst >= MIN_PSNR && sharp >= MIN_MEAN_PSNR) && blurred < sharp;
            out.add(String.format("  %s: %d of %d sprites loaded, %.1f dB from their images (worst %.1f); others %.1f%s", filter, loaded, near.size(),
                    sharp, worst, blurred, right ? "" : " (NOT the detail they should have)"));
            ok &= right;
        }
        return ok;
    }

    private static Rectangle place(TextureAtlasSprite sprite, int width, int height, int x, int y, int w, int h, float away, float inset) {
        int padding = GameSprites.padding(sprite), cw = sprite.contents().width(), ch = sprite.contents().height();
        return new Rectangle((sprite.getX() + padding + cw * inset) / width, (sprite.getY() + padding + ch * inset) / height,
                cw * (1 - 2 * inset) / width, ch * (1 - 2 * inset) / height, x, y, w, h, away);
    }
}
