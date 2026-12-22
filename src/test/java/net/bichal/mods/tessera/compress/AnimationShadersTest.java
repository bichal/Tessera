package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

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
                String source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                String patched = AnimationShaders.patch(source, 30, 31);
                assertNotNull(patched, name);
                assertEquals(0, patched.replaceAll("tessera_\\w+\\(Sampler0", "").split("(texture|sample\\w+)\\(Sampler0").length - 1, name);
                found++;
            }
        }
        System.out.println("shaders of the game checked: " + found);
    }
}
