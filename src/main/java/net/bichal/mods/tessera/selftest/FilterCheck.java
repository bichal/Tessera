package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * {@code textureFiltering}: a shader that samples the atlas the way the game's do, rewritten for each filter, draws
 * sprites up close, from afar, squeezed and turned. Every filter has to compile, to stay within the colours of the
 * sprite it draws (else one next to it has bled in), and to show single texels as they are where it should.
 */
final class FilterCheck {

    private static final int SPRITES = 40, TILE = 32, SIDE = 16 * TILE;
    /** Of a channel: what rounding in the GPU's filter, and in its alpha weighting, may add. */
    private static final int TOLERANCE = 3;

    private static final String VERTEX = """
            #version 150
            uniform vec4 Rect;
            uniform float Turned;
            out vec2 texCoord0;
            void main() {
                vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
                vec2 turned = vec2(corner.x + corner.y, corner.x - corner.y + 1.0) * 0.5;
                texCoord0 = Rect.xy + Rect.zw * mix(corner, turned, Turned);
            }
            """;
    /** Pixels the sprite is drawn over, and whether it is turned by 45 degrees. */
    private record Shape(int width, int height, boolean turned) {
    }

    private static final List<Shape> SHAPES = List.of(new Shape(32, 32, false), new Shape(16, 16, false), new Shape(32, 3, false),
            new Shape(3, 32, false), new Shape(5, 5, false), new Shape(32, 4, true));

    private FilterCheck() {
    }

    static boolean run(String name, TextureAtlas atlas, int glId, int width, int height, List<String> out) {
        // Static sprites from all over the atlas.
        List<TextureAtlasSprite> all = GameSprites.textures(atlas).stream()
                .filter(sprite -> !GameSprites.isAnimated(sprite.contents()))
                .sorted(Comparator.comparing(sprite -> sprite.contents().name().toString())).toList();
        int step = Math.max(1, all.size() / SPRITES);
        List<TextureAtlasSprite> sprites = Stream.iterate(0, i -> i + step).limit(SPRITES).filter(i -> i < all.size()).map(all::get).toList();
        int[][] ranges = ranges(sprites, width, height);
        boolean ok = true;
        ByteBuffer plain = draw(ShaderBench.FRAGMENT, glId, sprites, width, height);
        if (plain == null) {
            out.add("  the shader the filters are compared with does not compile or link");
            return false;
        }
        try {
            for (TextureFilter filter : TextureFilter.values()) {
                for (int anisotropy : new int[]{1, 8}) {
                    if (filter == TextureFilter.GAME && anisotropy == 1) {
                        continue;
                    }
                    String how = filter + (anisotropy > 1 ? " with " + anisotropy + "x anisotropy" : "");
                    String rewritten = AtlasShaders.rewrite(ShaderBench.FRAGMENT, filter, anisotropy, 0.0F);
                    long start = System.nanoTime();
                    ByteBuffer drawn = rewritten.equals(ShaderBench.FRAGMENT) ? null : draw(rewritten, glId, sprites, width, height);
                    if (drawn == null) {
                        out.add("  the shader rewritten for " + how + " does not compile or link");
                        ok = false;
                        continue;
                    }
                    try {
                        int outside = 0, pixels = 0, most = 0, changed = 0;
                        String worst = "";
                        for (int s = 0; s < sprites.size(); s++) {
                            for (int shape = 0; shape < SHAPES.size(); shape++) {
                                for (int y = 0; y < SHAPES.get(shape).height(); y++) {
                                    for (int x = 0; x < SHAPES.get(shape).width(); x++) {
                                        int at = pixel(s, shape, x, y), over = 0;
                                        for (int c = 0; c < 4; c++) {
                                            int value = drawn.get(at + c) & 0xFF;
                                            over = Math.max(over, Math.max(ranges[s][c] - value, value - ranges[s][c + 4]));
                                        }
                                        pixels++;
                                        outside += over > TOLERANCE ? 1 : 0;
                                        if (over > most) {
                                            most = over;
                                            worst = sprites.get(s).contents().name() + " in " + SHAPES.get(shape);
                                        }
                                        // Drawn at its own size or twice that, each pixel is one texel, for these.
                                        if ((filter == TextureFilter.SMOOTH || filter == TextureFilter.GAME) && shape < 2 && sprites.get(s).contents().width() <= 16) {
                                            changed += different(drawn, plain, at) ? 1 : 0;
                                        }
                                    }
                                }
                            }
                        }
                        out.add(String.format("  %s filtered by %s: %d of %d pixels outside their sprite's colours (by %d at most%s), %d texels not as they are, %.1f ms",
                                name, how, outside, pixels, Math.max(0, most), most > TOLERANCE ? ": " + worst : "", changed, (System.nanoTime() - start) / 1e6));
                        ok &= outside == 0 && changed == 0;
                    } finally {
                        MemoryUtil.memFree(drawn);
                    }
                }
            }
            for (TextureView view : TextureView.values()) {
                ByteBuffer drawn = draw(AtlasShaders.rewrite(ShaderBench.FRAGMENT, TextureFilter.SMOOTH, 8, 0.0F, view), glId, sprites, width, height);
                if (drawn == null) {
                    out.add("  the shader rewritten for the view " + view + " does not compile or link");
                    ok = false;
                } else {
                    MemoryUtil.memFree(drawn);
                }
            }
            return ok;
        } finally {
            MemoryUtil.memFree(plain);
        }
    }

    /** The alpha of a cutout texture, off by a little once compressed, may have become exact. */
    private static boolean different(ByteBuffer drawn, ByteBuffer plain, int at) {
        int alpha = drawn.get(at + 3) & 0xFF, before = plain.get(at + 3) & 0xFF;
        if (Math.abs(alpha - before) > TOLERANCE && alpha != (before < 128 ? 0 : 255)) {
            return true;
        }
        for (int c = 0; c < 3 && alpha != 0; c++) {
            if (Math.abs((drawn.get(at + c) & 0xFF) - (plain.get(at + c) & 0xFF)) > TOLERANCE) {
                return true;
            }
        }
        return false;
    }

    private static int pixel(int sprite, int shape, int x, int y) {
        int tile = sprite * SHAPES.size() + shape;
        return ((tile / 16 * TILE + y) * SIDE + tile % 16 * TILE + x) * 4;
    }

    /** The least and the greatest value of each channel over every mip level of a sprite. */
    private static int[][] ranges(List<TextureAtlasSprite> sprites, int width, int height) {
        int[][] ranges = new int[sprites.size()][];
        for (int s = 0; s < ranges.length; s++) {
            ranges[s] = new int[]{255, 255, 255, 255, 0, 0, 0, 0};
        }
        int levels = Math.min(8, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL)) + 1;
        for (int level = 0; level < levels; level++) {
            int stride = width >> level;
            ByteBuffer pixels = Pixels.read(level, stride, height >> level);
            for (int s = 0; s < ranges.length; s++) {
                TextureAtlasSprite sprite = sprites.get(s);
                int padding = GameSprites.padding(sprite);
                int x0 = sprite.getX() + padding >> level, y0 = sprite.getY() + padding >> level;
                for (int y = y0; y < y0 + (sprite.contents().height() >> level); y++) {
                    for (int x = x0; x < x0 + (sprite.contents().width() >> level); x++) {
                        for (int c = 0; c < 4; c++) {
                            int value = pixels.get((y * stride + x) * 4 + c) & 0xFF;
                            ranges[s][c] = Math.min(ranges[s][c], value);
                            ranges[s][c + 4] = Math.max(ranges[s][c + 4], value);
                        }
                    }
                }
            }
            MemoryUtil.memFree(pixels);
        }
        return ranges;
    }

    /** Every sprite in every shape, each in its tile; null if the shader does not link. */
    private static ByteBuffer draw(String fragment, int atlas, List<TextureAtlasSprite> sprites, int width, int height) {
        return ShaderBench.draw(VERTEX, fragment, SIDE, SIDE, program -> {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
            int rect = GL20.glGetUniformLocation(program, "Rect"), turned = GL20.glGetUniformLocation(program, "Turned");
            for (int s = 0; s < sprites.size(); s++) {
                TextureAtlasSprite sprite = sprites.get(s);
                int padding = GameSprites.padding(sprite);
                GL20.glUniform4f(rect, (float) (sprite.getX() + padding) / width, (float) (sprite.getY() + padding) / height,
                        (float) sprite.contents().width() / width, (float) sprite.contents().height() / height);
                for (int shape = 0; shape < SHAPES.size(); shape++) {
                    int at = pixel(s, shape, 0, 0) / 4;
                    GL20.glUniform1f(turned, SHAPES.get(shape).turned() ? 1 : 0);
                    GL11.glViewport(at % SIDE, at / SIDE, SHAPES.get(shape).width(), SHAPES.get(shape).height());
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                }
            }
        });
    }
}
