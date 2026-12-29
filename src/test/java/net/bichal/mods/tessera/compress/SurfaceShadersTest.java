package net.bichal.mods.tessera.compress;

import com.google.gson.JsonParser;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurfaceShadersTest {

    private static final String FRAGMENT = """
            #version 330
            uniform sampler2D Sampler0;
            in vec2 texCoord0;
            out vec4 fragColor;
            void main() {
                fragColor = texture(Sampler0, texCoord0);
            }
            """;

    private static String patched(SurfaceShaders.Surface surface) {
        return AnimationShaders.patch(FRAGMENT, new AnimationShaders.Setup(-1, 31,
                new FilterShaders.Mode(TextureFilter.GAME, 1, 0, TextureView.OFF, true, false, false, surface), 20, 21, 22, 23, 24, 25, -1));
    }

    @Test
    void eachPartIsOnlyThereWhenAskedFor() {
        String none = patched(SurfaceShaders.Surface.NONE);
        assertFalse(none.contains("tessera_look") || none.contains("tessera_View") || none.contains("ENTER") || none.contains("LEAVE") || none.contains("LOOK"), none);
        String relief = patched(new SurfaceShaders.Surface(2, true, false, false));
        assertTrue(relief.contains("#define TESSERA_RELIEF 2") && relief.contains("binding = 24) uniform sampler2D tessera_View"), relief);
        assertTrue(relief.contains("uv = moved ? uv : tessera_enter(uv);") && relief.contains("filtered = moved ? filtered : tessera_leave(filtered);"));
        assertTrue(relief.contains("binding = 25) uniform usampler3D tessera_Ground") && relief.contains(".y & 16777216u) != 0u"), "what lies next to a block");
        String straight = patched(new SurfaceShaders.Surface(2, false, false, false));
        assertFalse(straight.contains("uniform usampler3D"), "nothing to look up without outlines");
        assertTrue(straight.contains("#define TESSERA_OUTLINED 0") && relief.contains("#define TESSERA_OUTLINED 1"));
        assertFalse(patched(new SurfaceShaders.Surface(0, false, true, false)).contains("PATCH_"));
        assertFalse(relief.contains("BIT_") || relief.contains("OPEN"), relief);
        assertFalse(patched(new SurfaceShaders.Surface(0, true, true, false)).contains("uniform usampler3D"));
        assertTrue(relief.indexOf("tessera_look();") < relief.indexOf("if (tessera_measure("), "derivatives before anything depends on the pixel");
        assertTrue(patched(new SurfaceShaders.Surface(0, true, false, true)).contains("binding = 25) uniform usampler3D tessera_Ground"));
    }

    /** What the shader does with the table: a pixel's place on the screen and clip.w have to give the point it came from. */
    @Test
    void theScreenLeadsBackToTheWorld() {
        Matrix4f bobbing = new Matrix4f().translate(0.03F, -0.05F, 0).rotateZ(0.02F).rotateX(0.01F);
        for (boolean reversed : new boolean[]{false, true}) {
            Matrix4f projection = (reversed ? new Matrix4f().perspective(1.2F, 1.78F, 500, 0.05F, true) : new Matrix4f().perspective(1.2F, 1.78F, 0.05F, 500)).mul(bobbing);
            Matrix4f rotation = new Matrix4f().rotateX(0.4F).rotateY(2.1F);
            FloatBuffer data = FloatBuffer.allocate(24);
            assertTrue(SceneView.fill(data, projection, rotation, -70000.25, 64.5, 12.75, 1920, 1080));
            for (Vector3f point : new Vector3f[]{new Vector3f(3, -1, 2), new Vector3f(-40, 12, 55), new Vector3f(0.4F, -1.6F, 0.2F)}) {
                Vector4f clip = new Matrix4f(projection).mul(rotation).transform(new Vector4f(point, 1));
                float x = clip.x / clip.w, y = clip.y / clip.w;
                for (int i = 0; i < 3; i++) {
                    float back = data.get(12 + i) + clip.w * (x * data.get(i) + y * data.get(4 + i) + data.get(8 + i));
                    assertEquals(point.get(i), back, 1e-3, "axis " + i + " of " + point);
                }
            }
            assertEquals(0.75F, data.get(16), 1e-6, "within the block, also where coordinates are negative");
            assertEquals(-70001 & 0xFFFF, data.get(20), "the block, which wraps around as in the ground's texture");
            assertEquals(1, data.get(3));
        }
    }

    @Test
    void theTexturesOfTheGameAreKnown() throws IOException {
        SurfaceTextures known = new SurfaceTextures();
        try (Reader reader = new InputStreamReader(getClass().getResourceAsStream("/assets/tessera/tessera_textures.json"), StandardCharsets.UTF_8)) {
            known.add(JsonParser.parseReader(reader).getAsJsonObject());
        }
        assertTrue(known.varied.has("minecraft:block/gravel"));
        assertTrue(known.inverted.has("minecraft:block/bricks"), "their joints are lighter than the bricks");
        assertTrue(known.varied.has("minecraft:block/stone"), "the game turns it, which cuts through it");
        assertFalse(known.varied.has("minecraft:block/oak_planks") || known.varied.has("minecraft:block/deepslate"), "boards end somewhere, and a pillar can lie");
        known.add(JsonParser.parseString("{\"flat\": [\"mod:block/machine_*\"]}").getAsJsonObject());
        assertTrue(known.flat.has("mod:block/machine_front") && !known.flat.has("mod:block/wall"));
    }
}
