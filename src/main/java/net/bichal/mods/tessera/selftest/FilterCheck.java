package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
    private static final String FRAGMENT = """
            #version 150
            uniform sampler2D Sampler0;
            in vec2 texCoord0;
            out vec4 fragColor;
            void main() {
                fragColor = texture(Sampler0, texCoord0);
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
        List<TextureAtlasSprite> all = TesseraCompat.textures(atlas).stream()
                .filter(sprite -> !TesseraCompat.isAnimated(sprite.contents()))
                .sorted(Comparator.comparing(sprite -> sprite.contents().name().toString())).toList();
        int step = Math.max(1, all.size() / SPRITES);
        List<TextureAtlasSprite> sprites = Stream.iterate(0, i -> i + step).limit(SPRITES).filter(i -> i < all.size()).map(all::get).toList();
        int[][] ranges = ranges(sprites, width, height);
        boolean ok = true;
        ByteBuffer plain = draw(FRAGMENT, glId, sprites, width, height);
        for (TextureFilter filter : TextureFilter.values()) {
            for (int anisotropy : new int[]{1, 8}) {
                if (filter == TextureFilter.GAME && anisotropy == 1) {
                    continue;
                }
                String how = filter + (anisotropy > 1 ? " with " + anisotropy + "x anisotropy" : "");
                String rewritten = AtlasShaders.rewrite(FRAGMENT, filter, anisotropy, 0.0F);
                long start = System.nanoTime();
                ByteBuffer drawn = rewritten.equals(FRAGMENT) ? null : draw(rewritten, glId, sprites, width, height);
                if (drawn == null) {
                    out.add("  the shader rewritten for " + how + " does not compile or link");
                    ok = false;
                    continue;
                }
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
                MemoryUtil.memFree(drawn);
                out.add(String.format("  %s filtered by %s: %d of %d pixels outside their sprite's colours (by %d at most%s), %d texels not as they are, %.1f ms",
                        name, how, outside, pixels, Math.max(0, most), most > TOLERANCE ? ": " + worst : "", changed, (System.nanoTime() - start) / 1e6));
                ok &= outside == 0 && changed == 0;
            }
        }
        for (TextureView view : TextureView.values()) {
            ByteBuffer drawn = draw(AtlasShaders.rewrite(FRAGMENT, TextureFilter.SMOOTH, 8, 0.0F, view), glId, sprites, width, height);
            if (drawn == null) {
                out.add("  the shader rewritten for the view " + view + " does not compile or link");
                ok = false;
            } else {
                MemoryUtil.memFree(drawn);
            }
        }
        MemoryUtil.memFree(plain);
        return ok;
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
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        for (int level = 0; level < levels; level++) {
            int stride = width >> level;
            ByteBuffer pixels = MemoryUtil.memAlloc(stride * (height >> level) * 4);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            for (int s = 0; s < ranges.length; s++) {
                TextureAtlasSprite sprite = sprites.get(s);
                int padding = TesseraCompat.padding(sprite);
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
        int program = GL20.glCreateProgram();
        for (int type : new int[]{GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER}) {
            int shader = GL20.glCreateShader(type);
            GL20.glShaderSource(shader, type == GL20.GL_VERTEX_SHADER ? VERTEX : fragment);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
                org.slf4j.LoggerFactory.getLogger("Tessera/SelfTest").error("{}\n{}", GL20.glGetShaderInfoLog(shader), fragment);
            }
            GL20.glAttachShader(program, shader);
            GL20.glDeleteShader(shader);
        }
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
            GL20.glDeleteProgram(program);
            return null;
        }
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), array = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
                framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),
                active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE), pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int[] toggles = {GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE, GL11.GL_SCISSOR_TEST};
        boolean[] on = new boolean[toggles.length];
        for (int i = 0; i < toggles.length; i++) {
            on[i] = GL11.glIsEnabled(toggles[i]);
            GL11.glDisable(toggles[i]);
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), sampler = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
        int target = GL30.glGenRenderbuffers(), ours = GL30.glGenFramebuffers(), empty = GL30.glGenVertexArrays();
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, target);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, SIDE, SIDE);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, ours);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, target);
        GL30.glBindVertexArray(empty);
        GL20.glUseProgram(program);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "Sampler0"), 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
        GL33.glBindSampler(0, 0);
        int rect = GL20.glGetUniformLocation(program, "Rect"), turned = GL20.glGetUniformLocation(program, "Turned");
        for (int s = 0; s < sprites.size(); s++) {
            TextureAtlasSprite sprite = sprites.get(s);
            int padding = TesseraCompat.padding(sprite);
            GL20.glUniform4f(rect, (float) (sprite.getX() + padding) / width, (float) (sprite.getY() + padding) / height,
                    (float) sprite.contents().width() / width, (float) sprite.contents().height() / height);
            for (int shape = 0; shape < SHAPES.size(); shape++) {
                int at = pixel(s, shape, 0, 0) / 4;
                GL20.glUniform1f(turned, SHAPES.get(shape).turned() ? 1 : 0);
                GL11.glViewport(at % SIDE, at / SIDE, SHAPES.get(shape).width(), SHAPES.get(shape).height());
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
        }
        ByteBuffer drawn = MemoryUtil.memAlloc(SIDE * SIDE * 4).order(ByteOrder.LITTLE_ENDIAN);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL11.glReadPixels(0, 0, SIDE, SIDE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, drawn);

        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        GL33.glBindSampler(0, sampler);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, bound);
        GL13.glActiveTexture(active);
        GL20.glUseProgram(previousProgram);
        GL30.glBindVertexArray(array);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        for (int i = 0; i < toggles.length; i++) {
            if (on[i]) {
                GL11.glEnable(toggles[i]);
            }
        }
        GL30.glDeleteFramebuffers(ours);
        GL30.glDeleteRenderbuffers(target);
        GL30.glDeleteVertexArrays(empty);
        GL20.glDeleteProgram(program);
        return drawn;
    }
}
