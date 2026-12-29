package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The GPU pipeline's shaders as text: whether they encode right is the self-test's to say, which has a GPU. */
class GpuShadersTest {

    /** What GLSL 1.50 does not have, and words it reserves that some compilers do not let pass as names. */
    private static final Pattern TOO_NEW = Pattern.compile("\\blayout\\s*\\(|\\b(floatBitsToInt|floatBitsToUint|intBitsToFloat"
            + "|uintBitsToFloat|bitfieldExtract|bitfieldInsert|bitCount|findMSB|findLSB|textureGather|imageLoad|imageStore|fma)\\b");
    private static final Pattern RESERVED = Pattern.compile("\\b(sample|input|output|active|filter|half|fixed|common|partition"
            + "|resource|noise|cast|using|union|enum|this|inline|volatile|public|static|extern|interface|long|short|double"
            + "|unsigned|goto|template|packed|superp)\\b");

    private static String withoutComments(String source) {
        return source.replaceAll("//[^\\n]*", "");
    }

    private static void check(String name, String source) {
        String code = withoutComments(source);
        assertFalse(TOO_NEW.matcher(code).find(), () -> name + " uses more than GLSL 1.50 has");
        Matcher reserved = RESERVED.matcher(code);
        assertFalse(reserved.find(), () -> name + " uses a reserved word: " + reserved.group());
        assertEquals(code.chars().filter(c -> c == '{').count(), code.chars().filter(c -> c == '}').count(), name);
        assertEquals(1, code.split("#version 150", -1).length - 1, name + ": one version line");
        assertTrue(code.startsWith("#version 150"), name + ": the version comes first");
        assertEquals(1, code.split("void main\\(\\)", -1).length - 1, name + ": one main");
    }

    @Test
    void everyProgramIsPlainGlsl150() {
        for (Target target : Target.values()) {
            if (GpuBlocks.encodes(target)) {
                check("blocks " + target, GpuBlocks.encoder(target) + GpuProgram.source("blocks.fsh"));
                check("frames " + target, GpuBlocks.encoder(target) + GpuProgram.source("frame.glsl")
                        + GpuProgram.source("frames_blocks.fsh"));
            }
        }
        check("copy", "#version 150\n" + GpuProgram.source("frame.glsl") + GpuProgram.source("frames_copy.fsh"));
        check("probe", "#version 150\n" + GpuProgram.source("probe.fsh"));
        for (String file : new String[]{"screen.vsh", "frames.vsh", "check.fsh", "sum.fsh"}) {
            check(file, GpuProgram.source(file));
        }
    }

    /** An atlas and the frames copied into it: what is not visible has to look the same in both, as mip levels blend it in. */
    @Test
    void hiddenColoursAreTheSameInFrames() {
        Pattern hidden = Pattern.compile("(?m)^.*\\b(sum|whole)\\b.*$");
        assertEquals(hidden.matcher(withoutComments(GpuProgram.source("blocks.fsh"))).results().map(m -> m.group().strip()).toList(),
                hidden.matcher(withoutComments(GpuProgram.source("frames_blocks.fsh"))).results().map(m -> m.group().strip()).toList());
    }

    /** What goes from the vertex shader to the fragment shader has to be declared the same in both. */
    @Test
    void framesAreHandedOverWhole() {
        Pattern out = Pattern.compile("flat out (\\w+ \\w+);"), in = Pattern.compile("flat in (\\w+ \\w+);");
        assertEquals(out.matcher(GpuProgram.source("frames.vsh")).results().map(m -> m.group(1)).toList(),
                in.matcher(GpuProgram.source("frame.glsl")).results().map(m -> m.group(1)).toList());
    }

    @Test
    void theComputeShaderHasTheEncoder() {
        String shader = GpuProgram.source("bc7_encode.comp");
        assertTrue(shader.contains("//#include bc7.glsl\n"));
        for (String part : new String[]{"block.glsl", "bc7.glsl", "bc1.glsl", "astc.glsl"}) {
            assertFalse(GpuProgram.source(part).contains("#version"), part);
        }
    }

    @Test
    void moreQualityIsNeverLessEffort() {
        for (Target target : new Target[]{Target.BC7, Target.BC1, Target.BC1_ALPHA}) {
            int before = -1;
            for (int quality = -1; quality <= 9; quality++) {
                int effort = GpuBlocks.effort(target, quality);
                assertTrue(effort >= before && (effort & 15) <= 8 && effort >> 4 <= 8, target + " " + quality);
                before = effort;
            }
        }
        assertFalse(GpuBlocks.encodes(Target.ASTC_6X6));
    }
}
