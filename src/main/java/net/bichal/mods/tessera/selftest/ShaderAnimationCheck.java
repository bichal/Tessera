package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code animationsInShader} and {@code splitAnimations}: every frame is where the layout says, and a shader that samples the atlas the way
 * the game's do, rewritten like them, draws each animated sprite with the frame it should show and the rest of
 * the atlas exactly as it does without being rewritten.
 */
final class ShaderAnimationCheck {

    private static final double MIN_FRAME_PSNR = 20.0;
    /** Those that are not compressed: only the blending is another one. */
    private static final double MIN_SPLIT_PSNR = 45.0;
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
    private ShaderAnimationCheck() {
    }

    /** The ways the game samples the atlas: directly, and from 1.21.11 on through two functions, taken from its own shader. */
    private static Map<String, String> fragments() {
        Map<String, String> fragments = new LinkedHashMap<>();
        fragments.put("texture", ShaderBench.FRAGMENT);
        PackFiles.list("shaders/core", "/terrain.fsh").values().forEach(file -> {
            try (var in = file.open()) {
                String terrain = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                int from = terrain.indexOf("vec4 sampleNearest("), to = terrain.indexOf("void main");
                for (String function : new String[]{"sampleNearest", "sampleRGSS"}) {
                    if (from >= 0 && terrain.contains("vec4 " + function + "(")) {
                        fragments.put(function, ShaderBench.FRAGMENT.replace("#version 150", "#version 330")
                                .replace("void main() {", terrain.substring(from, to) + "void main() {")
                                .replace("texture(Sampler0, texCoord0)", function + "(Sampler0, texCoord0, 1.0 / vec2(textureSize(Sampler0, 0)))"));
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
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
        double worst = Pixels.Error.SAME;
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
        animated.forEach(sprite -> before.put(sprite, shown(sprite)));
        for (int i = 0; i < TICKS; i++) {
            atlas.cycleAnimationFrames();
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
        double worst = Pixels.Error.SAME;
        String rewritten = AtlasShaders.rewrite(fragment, null, 1, 0.0F);
        ByteBuffer drawn = draw(rewritten, glId, width, bottom, height);
        ByteBuffer plain = draw(fragment, glId, width, bottom, height);
        if (drawn == null || plain == null || rewritten.equals(fragment)) {
            MemoryUtil.memFree(drawn);
            MemoryUtil.memFree(plain);
            out.add("  the rewritten shader (" + how + ") does not compile or link");
            return false;
        }
        try {
            boolean[] covered = new boolean[width * bottom];
            for (ShaderAnimations.Strip strip : layout.strips()) {
                TextureAtlasSprite sprite = sprites.get(strip.sprite().contents());
                float[] shown = shown(sprite);
                changed += Arrays.equals(shown, before.get(sprite)) ? 0 : 1;
                boolean split = shown.length == 3;
                float part = shown[shown.length - 1];
                int frame = split ? (int) shown[0] : frameAt(strip, shown[0], shown[1]), next = split ? (int) shown[1] : frameAt(strip, shown[2], shown[3]);
                blended += part > 0 ? 1 : 0;
                double psnr = frame < 0 || part > 0 && next < 0 ? 0
                        : psnr(drawn, width, sprite.getX(), sprite.getY(), sprite, frame, Math.max(next, 0), part);
                worst = Math.min(worst, psnr);
                if (psnr < (split ? MIN_SPLIT_PSNR : MIN_FRAME_PSNR)) {
                    wrong++;
                    out.add(String.format("    %s drawn with frame %d (and %.2f of %d): %.1f dB", sprite.contents().name(), frame,
                            part, next, psnr));
                }
                for (int y = 0; y < strip.height(); y++) {
                    Arrays.fill(covered, (sprite.getY() + y) * width + sprite.getX(),
                            (sprite.getY() + y) * width + sprite.getX() + strip.width(), true);
                }
            }
            int differ = 0;
            for (int i = 0; i < covered.length; i++) {
                differ += !covered[i] && drawn.getInt(i * 4) != plain.getInt(i * 4) ? 1 : 0;
            }
            out.add(String.format("  drawn by a rewritten shader (%s) after %d ticks: %d animations moved on, %d blended, %d drawn wrong"
                    + " (worst %.1f dB); %d texels outside them differ", how, TICKS, changed, blended, wrong, worst, differ));
            boolean moved = changed > 0 || ModCompat.worldMod() != null; // those only move the animations that are in view
            return moved && wrong == 0 && differ == 0;
        } finally {
            MemoryUtil.memFree(drawn);
            MemoryUtil.memFree(plain);
        }
    }

    /** Where a sprite is taken from and how much of its next frame ({@link ShaderAnimations#shown}), or which frames ({@link ShaderAnimations#shownFrames}). */
    private static float[] shown(TextureAtlasSprite sprite) {
        float[] frames = ShaderAnimations.shownFrames(sprite);
        return frames != null ? frames : ShaderAnimations.shown(sprite);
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
        if (!GameSprites.isOpen(sprite.contents().byMipLevel[0])) {
            return Pixels.Error.SAME; // freed (releaseSpriteImages): nothing to compare with
        }
        int padding = GameSprites.padding(sprite);
        Pixels.Error error = new Pixels.Error();
        for (int y = 0; y < sprite.contents().height(); y++) {
            for (int x = 0; x < sprite.contents().width(); x++) {
                int a = GameSprites.spriteAbgr(sprite, frame, x, y), b = GameSprites.spriteAbgr(sprite, next, x, y);
                if ((a >>> 24) == 0 && (weight == 0 || (b >>> 24) == 0)) {
                    continue;
                }
                int actual = pixels.getInt(((y0 + padding + y) * stride + x0 + padding + x) * 4);
                float alpha = (a >>> 24) * (1 - weight) + (b >>> 24) * weight;
                for (int shift = 0; shift < 32; shift += 8) {
                    // Colours count as much as they can be seen.
                    float one = shift == 24 ? 1 - weight : (a >>> 24) * (1 - weight) / alpha, other = shift == 24 ? weight : (b >>> 24) * weight / alpha;
                    error.add((a >>> shift & 0xFF) * one + (b >>> shift & 0xFF) * other - (actual >>> shift & 0xFF));
                }
            }
        }
        return error.psnr();
    }

    /** The first {@code rows} rows of the atlas, one texel to one pixel, as a fragment shader draws them; null if it does not link. */
    private static ByteBuffer draw(String fragment, int atlas, int width, int rows, int height) {
        return ShaderBench.draw(VERTEX, fragment, width, rows, program -> {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
            GL20.glUniform1f(GL20.glGetUniformLocation(program, "Bottom"), (float) rows / height);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        });
    }
}
