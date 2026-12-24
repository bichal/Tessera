package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamingShadersTest {

    private static final String BLOCKS = """
            #version 330
            in vec2 UV0;
            uniform sampler2D Sampler2;
            uniform mat4 ProjMat;
            out vec2 texCoord0;
            void main() {
                gl_Position = ProjMat * vec4(1.0);
                texCoord0 = UV0;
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

    private static AnimationShaders.Setup setup(boolean blocks, boolean entities, boolean streamed) {
        return new AnimationShaders.Setup(-1, 31, new FilterShaders.Mode(TextureFilter.SMOOTH, 1, 0, TextureView.OFF, blocks, entities, streamed),
                26, 27, 28, 29);
    }

    @Test
    void verticesSayWhatIsNear() {
        String patched = AnimationShaders.patchVertices(BLOCKS, setup(true, false, true), 7);
        assertNotNull(patched);
        assertTrue(patched.contains("void tessera_main() {"), patched);
        assertTrue(patched.contains("uniform sampler2D Sampler0;"));
        assertTrue(patched.contains("tessera_want(Sampler0, texCoord0, abs(ProjMat[1][1]));"));
        assertTrue(patched.contains("layout(r32ui, binding = 7) uniform uimageBuffer tessera_Wanted;"));
        assertTrue(patched.startsWith("#version 330\n#extension"));
        assertNull(AnimationShaders.patchVertices(patched, setup(true, false, true), 7), "patched twice");
        String sodium = BLOCKS.replace("texCoord0", "v_TexCoord").replace("ProjMat", "u_ProjectionMatrix");
        assertTrue(AnimationShaders.patchVertices(sodium, setup(true, false, true), 7)
                .contains("tessera_want(u_BlockTex, v_TexCoord, abs(u_ProjectionMatrix[1][1]));"));
        assertTrue(AnimationShaders.patchVertices(sodium.replace("in vec2 UV0;", "in vec2 UV0;\nvec2 _vert_tex_diffuse_coord_bias;"), setup(true, false, true), 7)
                .contains("tessera_want(u_BlockTex, v_TexCoord - _vert_tex_diffuse_coord_bias * 4.0e-5,"), "Sodium's rounding undone");
        assertNull(AnimationShaders.patchVertices(BLOCKS.replace("out vec2 texCoord0;", ""), setup(true, false, true), 7));
    }

    /** From 26.3 on the game hands OpenGL shaders whose names it has made up. */
    @Test
    void madeUpNamesAreUnderstood() {
        String fragment = FRAGMENT.replace("Sampler0", "_uniform_00_06").replace("texCoord0", "_interface_variable_03");
        assertEquals("_uniform_00_06", AnimationShaders.sampled(fragment));
        assertNull(AnimationShaders.sampled(FRAGMENT), "named as before: not one of them");
        assertNull(AnimationShaders.patch(fragment, setup(true, false, true)));
        String patched = AnimationShaders.patch(fragment, setup(true, false, true), "_uniform_00_06");
        assertNotNull(patched);
        assertTrue(patched.contains("tessera_texture(_uniform_00_06, _interface_variable_03)"), patched);
        String blocks = BLOCKS.replace("texCoord0", "_interface_variable_03").replace("uniform mat4 ProjMat;", "uniform P { mat4 ProjMat; } _uniform_instance_00_02;")
                .replace("= ProjMat", "= _uniform_instance_00_02.ProjMat");
        assertTrue(AnimationShaders.patchVertices(blocks, setup(true, false, true), 7, "_uniform_00_06")
                .contains("tessera_want(_uniform_00_06, _interface_variable_03, abs(_uniform_instance_00_02.ProjMat[1][1]));"));
    }

    @Test
    void eachPartIsOnlyThereWhenAskedFor() {
        String streamed = AnimationShaders.patch(FRAGMENT, setup(true, false, true));
        assertTrue(streamed.contains("tessera_Pool") && streamed.contains("binding = 29"), streamed);
        assertFalse(streamed.contains("tessera_entity("));
        assertFalse(streamed.contains("STREAM_UNIT"));
        String entities = AnimationShaders.patch(FRAGMENT, setup(false, true, false));
        assertTrue(entities.contains("if (tessera_entity(atlas, uv, bias, entity))"));
        assertTrue(entities.contains("#extension GL_ARB_texture_query_levels : enable"));
        assertFalse(entities.contains("tessera_measure") || entities.contains("tessera_Sprites") || entities.contains("MARK_"));
        assertFalse(AnimationShaders.patch(FRAGMENT, setup(true, false, false)).contains("uniform sampler2D tessera_Pool"));
    }

    @Test
    void theAtlasBeginsWhereMostOfItHas64Texels() {
        assertEquals(0, SplitAtlas.firstLevel(sizes(1000, 16), 4));
        assertEquals(1, SplitAtlas.firstLevel(sizes(1000, 128), 4));
        assertEquals(3, SplitAtlas.firstLevel(sizes(1000, 512), 4));
        assertEquals(2, SplitAtlas.firstLevel(sizes(1000, 512), 2), "no further than there are levels");
        int[] mixed = Arrays.copyOf(sizes(2000, 16), 2010);
        Arrays.fill(mixed, 2000, 2010, 256);
        assertEquals(2, SplitAtlas.firstLevel(mixed, 4), "a few large ones are most of the area");
    }

    /** A 1024x pack whose atlas also has the 16x textures of a mod. */
    @Test
    void smallTexturesAmongLargeOnesCanBeLoadedToo() {
        int large = 1024 | 2048, small = 16 | 1024;
        assertEquals(4, SplitAtlas.wholeBlocks(4, new int[]{large, large}));
        int first = SplitAtlas.wholeBlocks(4, new int[]{large, small});
        assertEquals(3, first);
        assertEquals(0, (small >> first - 1) % 4, "whole blocks at the last level left out");
        assertEquals(3, SplitAtlas.wholeBlocks(3, new int[]{large, 17}), "one of an odd size cannot be loaded at any level");
        assertEquals(0, SplitAtlas.wholeBlocks(0, new int[]{small}));
    }

    @Test
    void entityLevelsStopWhereAFaceIsTwoTexels() {
        assertEquals(3, EntityMipmaps.levels(64, 64)); // 32, 16, and the mark
        assertEquals(3, EntityMipmaps.levels(64, 32));
        assertEquals(6, EntityMipmaps.levels(512, 512));
        assertEquals(0, EntityMipmaps.levels(16, 16));
        assertEquals(0, EntityMipmaps.levels(63, 64));
        assertTrue(EntityMipmaps.isEntity("minecraft:textures/entity/cow/cow.png"));
        assertFalse(EntityMipmaps.isEntity("minecraft:textures/entity/cow/cow_n.png"));
        assertFalse(EntityMipmaps.isEntity("minecraft:textures/gui/icons.png"));
    }

    private static int[] sizes(int count, int size) {
        int[] all = new int[count];
        Arrays.fill(all, size);
        return all;
    }
}
