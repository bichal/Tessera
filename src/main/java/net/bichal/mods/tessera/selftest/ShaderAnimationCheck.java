package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code animationsInShader}: every frame is where the layout says, and a shader that samples the atlas the way
 * the game's do, rewritten like them, draws each animated sprite with the frame it should show and the rest of
 * the atlas exactly as it does without being rewritten.
 */
final class ShaderAnimationCheck {

    private static final double MIN_FRAME_PSNR = 20.0;
    private static final int TICKS = 60;

    private static final String VERTEX = """
            #version 150
            uniform float Bottom;
            out vec2 texCoord0;
            void main() {
                vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                texCoord0 = corner * vec2(1.0, Bottom);
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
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

    private ShaderAnimationCheck() {
    }

    /** The ways the game samples the atlas: directly, and from 1.21.11 on through two functions, taken from its own shader. */
    private static Map<String, String> fragments() {
        Map<String, String> fragments = new java.util.LinkedHashMap<>();
        fragments.put("texture", FRAGMENT);
        TesseraSelfTest.resources("shaders/core", "/terrain.fsh").values().forEach(file -> {
            try (var in = file.open()) {
                String terrain = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                int from = terrain.indexOf("vec4 sampleNearest("), to = terrain.indexOf("void main");
                for (String function : new String[]{"sampleNearest", "sampleRGSS"}) {
                    if (from >= 0 && terrain.contains("vec4 " + function + "(")) {
                        fragments.put(function, FRAGMENT.replace("#version 150", "#version 330")
                                .replace("void main() {", terrain.substring(from, to) + "void main() {")
                                .replace("texture(Sampler0, texCoord0)", function + "(Sampler0, texCoord0, 1.0 / vec2(textureSize(Sampler0, 0)))"));
                    }
                }
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        return fragments;
    }

    /** @param atlasPixels level 0 as the driver decodes it */
    static boolean run(String name, TextureAtlas atlas, int glId, int width, int height, ByteBuffer atlasPixels,
                       List<TextureAtlasSprite> animated, List<String> out) {
        ShaderAnimations.Layout layout = ShaderAnimations.playingLayout();
        boolean ok = true;
        int frames = 0, badFrames = 0;
        double worst = Double.POSITIVE_INFINITY;
        int bottom = height;
        Map<Object, TextureAtlasSprite> sprites = new IdentityHashMap<>();
        for (TextureAtlasSprite sprite : animated) {
            sprites.put(sprite.contents(), sprite);
        }
        for (ShaderAnimations.Strip strip : layout.strips()) {
            TextureAtlasSprite sprite = sprites.get(strip.sprite().contents());
            for (int i = 0; i < strip.frames().length; i++) {
                bottom = Math.min(bottom, strip.at()[i * 2 + 1]);
                double psnr = psnr(atlasPixels, width, strip.at()[i * 2], strip.at()[i * 2 + 1], sprite,
                        strip.frames()[i], strip.frames()[i], 0);
                frames++;
                worst = Math.min(worst, psnr);
                if (psnr < MIN_FRAME_PSNR) {
                    badFrames++;
                    out.add(String.format("    frame %d of %s at %d,%d: %.1f dB", strip.frames()[i], sprite.contents().name(),
                            strip.at()[i * 2], strip.at()[i * 2 + 1], psnr));
                }
            }
        }
        ok &= badFrames == 0 && layout.strips().size() == animated.size();
        out.add(String.format("%s: the shaders play %d animations (of %d), %d more frames in the atlas from row %d of %d, worst %.1f dB",
                name, layout.strips().size(), animated.size(), frames, bottom, height, worst));

        Map<TextureAtlasSprite, float[]> before = new IdentityHashMap<>();
        animated.forEach(sprite -> before.put(sprite, ShaderAnimations.shown(sprite)));
        for (int i = 0; i < TICKS; i++) {
            atlas.tick();
        }
        for (Map.Entry<String, String> fragment : fragments().entrySet()) {
            ok &= checkDrawn(fragment.getKey(), fragment.getValue(), glId, width, bottom, height, layout, sprites, before, out);
        }
        return ok;
    }

    private static boolean checkDrawn(String how, String fragment, int glId, int width, int bottom, int height,
                                      ShaderAnimations.Layout layout, Map<Object, TextureAtlasSprite> sprites,
                                      Map<TextureAtlasSprite, float[]> before, List<String> out) {
        int changed = 0, wrong = 0, blended = 0;
        ByteBuffer drawn = draw(AtlasShaders.rewrite(fragment, null, 1, 0.0F), glId, width, bottom, height);
        ByteBuffer plain = draw(fragment, glId, width, bottom, height);
        if (drawn == null || plain == null || AtlasShaders.rewrite(fragment, null, 1, 0.0F).equals(fragment)) {
            MemoryUtil.memFree(drawn);
            MemoryUtil.memFree(plain);
            out.add("  the rewritten shader (" + how + ") does not compile or link");
            return false;
        }
        try {
            boolean[] covered = new boolean[width * bottom];
            for (ShaderAnimations.Strip strip : layout.strips()) {
                TextureAtlasSprite sprite = sprites.get(strip.sprite().contents());
                float[] shown = ShaderAnimations.shown(sprite);
                changed += java.util.Arrays.equals(shown, before.get(sprite)) ? 0 : 1;
                int frame = frameAt(strip, shown[0], shown[1]), next = frameAt(strip, shown[2], shown[3]);
                blended += shown[4] > 0 ? 1 : 0;
                double psnr = frame < 0 || next < 0 ? 0
                        : psnr(drawn, width, sprite.getX(), sprite.getY(), sprite, frame, next, shown[4]);
                if (psnr < MIN_FRAME_PSNR) {
                    wrong++;
                    out.add(String.format("    %s drawn with frame %d (and %.2f of %d): %.1f dB", sprite.contents().name(), frame,
                            shown[4], next, psnr));
                }
                for (int y = 0; y < strip.height(); y++) {
                    java.util.Arrays.fill(covered, (sprite.getY() + y) * width + sprite.getX(),
                            (sprite.getY() + y) * width + sprite.getX() + strip.width(), true);
                }
            }
            int differ = 0;
            for (int i = 0; i < covered.length; i++) {
                differ += !covered[i] && drawn.getInt(i * 4) != plain.getInt(i * 4) ? 1 : 0;
            }
            out.add(String.format("  drawn by a rewritten shader (%s) after %d ticks: %d animations moved on, %d blended, %d drawn wrong;"
                    + " %d texels outside them differ", how, TICKS, changed, blended, wrong, differ));
            return changed > 0 && wrong == 0 && differ == 0;
        } finally {
            MemoryUtil.memFree(drawn);
            MemoryUtil.memFree(plain);
        }
    }

    /** Which frame is at a place in the atlas; the sprite's own holds the first. -1 for none. */
    private static int frameAt(ShaderAnimations.Strip strip, float x, float y) {
        if (Math.round(x) == strip.sprite().x() && Math.round(y) == strip.sprite().y()) {
            return 0;
        }
        for (int i = 0; i < strip.frames().length; i++) {
            if (Math.round(x) == strip.at()[i * 2] && Math.round(y) == strip.at()[i * 2 + 1]) {
                return strip.frames()[i];
            }
        }
        return -1;
    }

    /** A place in an image against a frame of a sprite, blended with another; the padding is left out. */
    private static double psnr(ByteBuffer pixels, int stride, int x0, int y0, TextureAtlasSprite sprite, int frame, int next, float weight) {
        if (!TesseraCompat.isOpen(sprite.contents().byMipLevel[0])) {
            return Double.POSITIVE_INFINITY; // freed (releaseSpriteImages): nothing to compare with
        }
        int padding = TesseraCompat.padding(sprite);
        long sum = 0, count = 0;
        for (int y = 0; y < sprite.contents().height(); y++) {
            for (int x = 0; x < sprite.contents().width(); x++) {
                int a = TesseraCompat.spriteAbgr(sprite, frame, x, y), b = TesseraCompat.spriteAbgr(sprite, next, x, y);
                if ((a >>> 24) == 0 && (weight == 0 || (b >>> 24) == 0)) {
                    continue;
                }
                int actual = pixels.getInt(((y0 + padding + y) * stride + x0 + padding + x) * 4);
                float alpha = (a >>> 24) * (1 - weight) + (b >>> 24) * weight;
                for (int shift = 0; shift < 32; shift += 8) {
                    // Colours count as much as they can be seen.
                    float one = shift == 24 ? 1 - weight : (a >>> 24) * (1 - weight) / alpha, other = shift == 24 ? weight : (b >>> 24) * weight / alpha;
                    float d = (a >>> shift & 0xFF) * one + (b >>> shift & 0xFF) * other - (actual >>> shift & 0xFF);
                    sum += Math.round(d * d);
                }
                count++;
            }
        }
        return count == 0 || sum == 0 ? Double.POSITIVE_INFINITY : 10 * Math.log10(255.0 * 255.0 * count * 4 / sum);
    }

    /** The first {@code rows} rows of the atlas, one texel to one pixel, as a fragment shader draws them; null if it does not link. */
    private static ByteBuffer draw(String fragment, int atlas, int width, int rows, int height) {
        int program = GL20.glCreateProgram();
        for (int type : new int[]{GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER}) {
            int shader = GL20.glCreateShader(type);
            GL20.glShaderSource(shader, type == GL20.GL_VERTEX_SHADER ? VERTEX : fragment);
            GL20.glCompileShader(shader);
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
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, rows);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, ours);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, target);
        GL11.glViewport(0, 0, width, rows);
        GL30.glBindVertexArray(empty);
        GL20.glUseProgram(program);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "Sampler0"), 0);
        GL20.glUniform1f(GL20.glGetUniformLocation(program, "Bottom"), (float) rows / height);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
        GL33.glBindSampler(0, 0);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        ByteBuffer drawn = MemoryUtil.memAlloc(width * rows * 4).order(ByteOrder.LITTLE_ENDIAN);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glReadPixels(0, 0, width, rows, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, drawn);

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
