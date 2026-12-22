package net.bichal.mods.tessera.compress;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites fragment shaders that sample a texture atlas so that they pick the frame of an animated sprite
 * themselves ({@link ShaderAnimations}), the way game engines play flipbooks: a small map says which
 * animation a texel of the atlas belongs to, a second one where its current frame is, and the coordinate is
 * moved there before the atlas is sampled. Text in, text out; what it does not recognise it leaves alone.
 */
public final class AnimationShaders {

    /** The atlas's sampler: in the game's shaders, and in Sodium's for blocks. */
    private static final Pattern SAMPLER = Pattern.compile("uniform\\s+sampler2D\\s+(Sampler0|u_BlockTex)\\s*;[^\\n]*\\n?");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version[^\\n]*\\n");
    private static final Pattern MAIN = Pattern.compile("(?m)^\\s*void\\s+main\\s*\\(");

    private AnimationShaders() {
    }

    /**
     * @param mapUnit    texture unit of the map: which animation each cell of the atlas holds
     * @param framesUnit texture unit of the table: where each animation's frame is now
     * @return the source with every use of the atlas's sampler replaced, or null when it has none, or one
     *         that is not understood
     */
    public static String patch(String source, int mapUnit, int framesUnit) {
        Matcher sampler = SAMPLER.matcher(source);
        Matcher version = VERSION.matcher(source);
        if (!sampler.find() || !version.find() || source.contains("tessera_Map")) {
            return null;
        }
        String atlas = sampler.group(1);
        StringBuilder out = new StringBuilder(source.length() + 4096);
        List<String> used = new ArrayList<>();
        int calls = 0, copied = 0;
        // The last two are the game's own, from 1.21.11 on, and Sodium's.
        Matcher call = Pattern.compile("\\b(texture|sampleNearest|sampleRGSS)\\s*\\(\\s*" + atlas + "\\s*,").matcher(source);
        while (call.find()) {
            int end = closing(source, source.indexOf('(', call.start()));
            if (end < 0) {
                return null;
            }
            out.append(source, copied, call.start()).append("tessera_").append(call.group(1));
            copied = call.end(1);
            if (!call.group(1).equals("texture") && !used.contains(call.group(1))) {
                used.add(call.group(1));
            }
            calls++;
        }
        if (calls == 0) {
            return null;
        }
        String patched = out.append(source, copied, source.length()).toString();

        StringBuilder wrappers = new StringBuilder();
        if (!used.isEmpty()) {
            // They work out how fast the coordinate changes from the coordinate they are given. A moved one jumps
            // where the map does, so the wrappers work it out from the original.
            patched = patched.replace("dFdx(uv)", "tessera_dx").replace("dFdy(uv)", "tessera_dy");
            for (String function : used) {
                if (!Pattern.compile("vec4\\s+" + function + "\\s*\\(\\s*sampler2D\\s+\\w+\\s*,\\s*vec2\\s+uv\\s*,\\s*vec2\\s+\\w+\\s*\\)")
                        .matcher(source).find()) {
                    return null;
                }
                wrappers.append(WRAPPER.replace("FUNCTION", function));
            }
        }
        Matcher main = MAIN.matcher(patched);
        Matcher declared = SAMPLER.matcher(patched);
        if (!main.find() || !declared.find() || declared.start() > main.start()) {
            return null;
        }
        String declarations = DECLARATIONS.replace("MAP_UNIT", Integer.toString(mapUnit))
                .replace("FRAMES_UNIT", Integer.toString(framesUnit));
        int afterVersion = version.end();
        return patched.substring(0, afterVersion) + "#extension GL_ARB_shading_language_420pack : enable\n"
                + patched.substring(afterVersion, declared.end()) + declarations
                + patched.substring(declared.end(), main.start()) + "\n" + wrappers + patched.substring(main.start());
    }

    /** Where the parenthesis opened at {@code open} closes, or -1. */
    private static int closing(String source, int open) {
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The same samplers serve other textures too, in the shaders of entities or the GUI. The map is for the
     * atlas only: its proportions rule out most others at once, and its size, in the table, the rest.
     */
    private static final String DECLARATIONS = """
            layout(binding = MAP_UNIT) uniform usampler2D tessera_Map;
            layout(binding = FRAMES_UNIT) uniform sampler2D tessera_Frames;
            vec2 tessera_dx;
            vec2 tessera_dy;

            // False outside an animation, and in a texture that is not the atlas. shift: to its frame, and to the next one; next: how much of the next one.
            bool tessera_find(sampler2D atlas, vec2 uv, out vec4 shift, out float next) {
                ivec2 size = textureSize(atlas, 0);
                ivec2 cells = textureSize(tessera_Map, 0);
                shift = vec4(0.0);
                next = 0.0;
                if (size.x * cells.y != size.y * cells.x || size.x < cells.x) {
                    return false;
                }
                uint animation = texelFetch(tessera_Map, clamp(ivec2(uv * vec2(cells)), ivec2(0), cells - 1), 0).r;
                if (animation == 0u) {
                    return false;
                }
                vec4 more = texelFetch(tessera_Frames, ivec2(int(animation) - 1, 1), 0);
                if (more.yz != vec2(size)) {
                    return false;
                }
                shift = texelFetch(tessera_Frames, ivec2(int(animation) - 1, 0), 0);
                next = more.x;
                return true;
            }

            vec4 tessera_texture(sampler2D atlas, vec2 uv, float bias) {
                vec2 dx = dFdx(uv);
                vec2 dy = dFdy(uv);
                vec4 shift;
                float next;
                if (!tessera_find(atlas, uv, shift, next)) {
                    return texture(atlas, uv, bias);
                }
                dx *= exp2(bias);
                dy *= exp2(bias);
                vec4 color = textureGrad(atlas, uv + shift.xy, dx, dy);
                return next > 0.0 ? mix(color, textureGrad(atlas, uv + shift.zw, dx, dy), next) : color;
            }

            vec4 tessera_texture(sampler2D atlas, vec2 uv) {
                return tessera_texture(atlas, uv, 0.0);
            }

            """;

    private static final String WRAPPER = """
            vec4 tessera_FUNCTION(sampler2D atlas, vec2 uv, vec2 pixelSize) {
                tessera_dx = dFdx(uv);
                tessera_dy = dFdy(uv);
                vec4 shift;
                float next;
                if (!tessera_find(atlas, uv, shift, next)) {
                    return FUNCTION(atlas, uv, pixelSize);
                }
                vec4 color = FUNCTION(atlas, uv + shift.xy, pixelSize);
                return next > 0.0 ? mix(color, FUNCTION(atlas, uv + shift.zw, pixelSize), next) : color;
            }

            """;
}
