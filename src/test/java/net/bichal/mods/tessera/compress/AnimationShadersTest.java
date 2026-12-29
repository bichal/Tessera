package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The text of the rewritten shaders; whether they compile and draw the right frames is the self-test's to say. */
class AnimationShadersTest {

    private static final String SOLID = """
            #version 150

            uniform sampler2D Sampler0;
            uniform sampler2D Sampler2;
            in vec4 vertexColor;
            in vec2 texCoord0;
            out vec4 fragColor;

            void main() {
                vec4 color = texture(Sampler0, texCoord0) * vertexColor * texture(Sampler2, texCoord0);
                fragColor = color;
            }
            """;

    @Test
    void everySampleOfTheAtlasGoesThroughTheMap() {
        String patched = AnimationShaders.patch(SOLID, 30, 31);
        assertNotNull(patched);
        assertTrue(patched.contains("tessera_texture(Sampler0, texCoord0) * vertexColor * texture(Sampler2, texCoord0)"), patched);
        assertTrue(patched.contains("layout(binding = 30) uniform usampler2D tessera_Map;"));
        assertTrue(patched.contains("layout(binding = 31) uniform sampler2D tessera_Frames;"));
        assertTrue(patched.startsWith("#version 150\n#extension GL_ARB_shading_language_420pack : enable\n"), "extensions come first");
        assertTrue(patched.indexOf("bool tessera_find") < patched.indexOf("void main"));
        assertTrue(patched.indexOf("uniform sampler2D Sampler0;") < patched.indexOf("bool tessera_find"));
    }

    @Test
    void argumentsWithCommasAndABiasStayWhole() {
        String clamped = AnimationShaders.patch(SOLID.replace("texture(Sampler0, texCoord0)",
                "texture( Sampler0 , clamp(texCoord0, 0.0, 1.0), max(0.0, -4.0))"), 30, 31);
        assertNotNull(clamped);
        assertTrue(clamped.contains("tessera_texture( Sampler0 , clamp(texCoord0, 0.0, 1.0), max(0.0, -4.0))"), clamped);
    }

    @Test
    void theGamesOwnSamplingFunctionsAreWrapped() {
        String terrain = """
                #version 330
                uniform sampler2D u_BlockTex; // The block texture
                in vec2 uv0;
                out vec4 fragColor;
                vec4 sampleNearest(sampler2D source, vec2 uv, vec2 pixelSize, vec2 du, vec2 dv, vec2 size) {
                    return textureGrad(source, uv, du, dv);
                }
                vec4 sampleNearest(sampler2D source, vec2 uv, vec2 pixelSize) {
                    vec2 du = dFdx(uv);
                    vec2 dv = dFdy(uv);
                    return sampleNearest(source, uv, pixelSize, du, dv, sqrt(du * du + dv * dv));
                }
                void main() {
                    fragColor = sampleNearest(u_BlockTex, uv0, vec2(0.1));
                }
                """;
        String patched = AnimationShaders.patch(terrain, 14, 15);
        assertNotNull(patched);
        assertTrue(patched.contains("fragColor = tessera_sampleNearest(u_BlockTex, uv0, vec2(0.1));"), patched);
        assertTrue(patched.contains("vec2 du = tessera_dx;"));
        assertTrue(patched.contains("tessera_dx = dFdx(uv);"), "worked out once, from the coordinate before it is moved");
        assertFalse(patched.contains("tessera_sampleRGSS"));
        assertNull(AnimationShaders.patch(terrain.replace("vec2 uv, vec2 pixelSize)", "vec2 at, vec2 pixelSize)"), 14, 15),
                "a function that is not as expected");
    }

    @Test
    void whatIsNotAnAtlasShaderIsLeftAlone() {
        assertNull(AnimationShaders.patch(SOLID.replace("Sampler0", "DiffuseSampler"), 30, 31));
        assertNull(AnimationShaders.patch(SOLID.replace("texture(Sampler0, texCoord0)", "textureProj(Sampler0, vec3(1.0))"), 30, 31));
        assertNull(AnimationShaders.patch("#version 150\nvoid main() {}\n", 30, 31));
        assertNull(AnimationShaders.patch(SOLID.replace("#version 150\n", ""), 30, 31), "without a version, the extension has no place");
        assertNull(AnimationShaders.patch(SOLID.replace("texture(Sampler0, texCoord0)", "texture(Sampler0, texCoord0"), 30, 31));
        String once = AnimationShaders.patch(SOLID, 30, 31);
        assertNull(AnimationShaders.patch(once, 30, 31), "only once");
    }

    private static String split(String source, FilterShaders.Mode filter) {
        return AnimationShaders.patch(source, new AnimationShaders.Setup(30, 31, filter, 20, 21, 22, 23, 24, 25, 29));
    }

    @Test
    void whatMovesIsReadFromATextureOfItsOwn() {
        String patched = split(SOLID, null);
        assertNotNull(patched);
        assertTrue(patched.contains("layout(binding = 29) uniform sampler2D tessera_Moving;"), patched);
        assertTrue(patched.contains("vec4 now = tessera_shown(at.xy);"), patched);
        assertTrue(patched.contains("return still;") && patched.indexOf("vec4 still = texture(atlas, uv, bias);") < patched.indexOf("if (tessera_moving(atlas"),
                "the driver works out the level before pixels go different ways");
        assertTrue(patched.contains("bool moved = false;"), "nothing is moved within the atlas");
        assertTrue(patched.indexOf("tessera_level(atlas, uv)") < patched.indexOf("if (tessera_moving(atlas"), "worked out where every pixel comes by");
        assertFalse(Pattern.compile("MOVED|SPLIT|STILL|LEVEL|MOVING_UNIT|FIND").matcher(patched).find(), "a placeholder was left");
        assertFalse(AnimationShaders.patch(SOLID, 30, 31).contains("tessera_Moving"), "nothing of it without");

        // Two parts of it are written apart: names of the one may not be the other's. A driver refuses the shader then.
        assertTrue(split(SOLID, new FilterShaders.Mode(TextureFilter.SMOOTH, 1, 0, TextureView.OFF)).lines().filter(line -> line.matches("(float|vec[234]|bool) tessera_\\w+;.*"))
                .map(line -> line.replaceAll(";.*", "").replaceAll("^\\w+ ", "")).sorted().reduce("", (one, next) -> {
                    assertFalse(one.equals(next), next + " is declared twice");
                    return next;
                }).length() > 0);

        String filtered = split(SOLID, new FilterShaders.Mode(TextureFilter.SMOOTH, 1, 0, TextureView.OFF));
        assertTrue(filtered.indexOf("if (tessera_moving(atlas") < filtered.indexOf("if (tessera_measure(atlas"), "it is not filtered: it is not in the atlas");
    }

    private static String filtered(String source, TextureFilter filter, int anisotropy, boolean animations) {
        return AnimationShaders.patch(source, new AnimationShaders.Setup(animations ? 30 : -1, 31,
                new FilterShaders.Mode(filter, anisotropy, -0.5F, TextureView.OFF), 28, 29));
    }

    @Test
    void aFilterNeedsNoAnimations() {
        String patched = filtered(SOLID, TextureFilter.SMOOTH, 8, false);
        assertNotNull(patched);
        assertTrue(patched.contains("layout(binding = 28) uniform usampler2D tessera_Sprites;"), patched);
        assertTrue(patched.contains("layout(binding = 29) uniform sampler2D tessera_Atlas;"));
        assertTrue(patched.contains("#define TESSERA_FILTER 1\n#define TESSERA_ANISOTROPY 8\n#define TESSERA_BIAS -0.5\n"));
        assertTrue(patched.contains("bool moved = false;"));
        assertFalse(patched.contains("tessera_Map") || patched.contains("tessera_find"), "nothing of the animations");
        assertFalse(patched.contains("FILTER\n                if (!moved)") || patched.contains("FIND"), "a placeholder was left");
    }

    @Test
    void aFilterReadsTheFrameOfAnAnimation() {
        String patched = filtered(SOLID, TextureFilter.BICUBIC, 1, true);
        assertNotNull(patched);
        assertTrue(patched.contains("bool moved = tessera_find(atlas, uv, shift, next);"), patched);
        assertTrue(patched.contains("tessera_mix(filtered, tessera_filtered(uv, shift.zw), next)"));
        assertFalse(AnimationShaders.patch(SOLID, 30, 31).contains("tessera_Sprites"), "nothing of the filter without one");
    }

    @Test
    void theOrdinalsAreTheOnesTheShaderKnows() {
        assertEquals(List.of("GAME", "SMOOTH", "RGSS", "BILINEAR", "BICUBIC"),
                Arrays.stream(TextureFilter.values()).map(Enum::name).toList());
    }

    /** The shaders of the version under test, where its resources are on the class path. */
    @Test
    void theGamesShadersAreUnderstood() throws IOException {
        int found = 0;
        for (String name : new String[]{"terrain", "block", "entity", "particle", "rendertype_solid", "rendertype_cutout",
                "rendertype_cutout_mipped", "rendertype_translucent", "rendertype_entity_cutout", "rendertype_item_entity_translucent_cull"}) {
            try (InputStream in = AnimationShaders.class.getResourceAsStream("/assets/minecraft/shaders/core/" + name + ".fsh")) {
                if (in == null) {
                    continue;
                }
                String source = whole(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                String patched = AnimationShaders.patch(source, 30, 31);
                assertNotNull(patched, name);
                assertEquals(0, patched.replaceAll("tessera_\\w+\\(Sampler0", "").split("(texture|sample\\w+)\\(Sampler0").length - 1, name);
                found++;
            }
        }
        System.out.println("shaders of the game checked: " + found);
    }

    /** With what it includes in its place, as the driver gets it: some of the functions that are replaced are there from 26.3 on. */
    private static String whole(String source) {
        return Pattern.compile("(?m)^[ \\t]*#include <minecraft:(\\w+\\.glsl)>").matcher(source).replaceAll(include -> {
            try (InputStream in = AnimationShaders.class.getResourceAsStream("/assets/minecraft/shaders/include/" + include.group(1))) {
                return Matcher.quoteReplacement(whole(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
