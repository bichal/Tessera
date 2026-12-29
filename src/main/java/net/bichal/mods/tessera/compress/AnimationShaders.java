package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.config.TextureFilter;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites fragment shaders that sample a texture atlas so that they pick the frame of an animated sprite
 * themselves ({@link ShaderAnimations}), the way game engines play flipbooks: a small map says which
 * animation a texel of the atlas belongs to, a second one where its current frame is, and the coordinate is
 * moved there before the atlas is sampled. Or so that they filter it ({@link FilterShaders}), or both. Text in, text
 * out; what it does not recognise it leaves alone.
 */
public final class AnimationShaders {

    /** The atlas's sampler: in the game's shaders, and in Sodium's for blocks. */
    private static final Pattern SAMPLER = sampler("Sampler0|u_BlockTex");
    /** Where the game has renamed everything, the texture that a shader reads with one of the functions that are replaced here. */
    private static final Pattern SAMPLED = Pattern.compile("\\b(?:texture|sampleNearest|sampleRGSS)\\s*\\(\\s*(_uniform_\\w+)\\s*,");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version[^\\n]*\\n");
    private static final Pattern MAIN = Pattern.compile("(?m)^\\s*void\\s+main\\s*\\(");

    private AnimationShaders() {
    }

    /**
     * What to rewrite a shader for.
     *
     * @param mapUnit     texture unit of the map: which animation each cell of the atlas holds; negative without animations
     * @param framesUnit  texture unit of the table: where each animation's frame is now
     * @param filter      null without filtering
     * @param spritesUnit texture unit of the map of the sprites' edges
     * @param atlasUnit   texture unit of the atlas's second binding
     * @param detailUnit  texture unit of the table of what is in the pool, for a streamed atlas
     * @param poolUnit    texture unit of the pool
     * @param viewUnit    texture unit of the camera ({@link SceneView})
     * @param groundUnit  texture unit of the blocks of the ground ({@link GroundMap})
     * @param movingUnit  texture unit of the texture the frames are in ({@link MovingSprites}); negative when they are in the atlas
     */
    record Setup(int mapUnit, int framesUnit, FilterShaders.Mode filter, int spritesUnit, int atlasUnit, int detailUnit, int poolUnit,
                 int viewUnit, int groundUnit, int movingUnit) {

        Setup(int mapUnit, int framesUnit, FilterShaders.Mode filter, int spritesUnit, int atlasUnit) {
            this(mapUnit, framesUnit, filter, spritesUnit, atlasUnit, -1, -1, -1, -1, -1);
        }

        Setup(int mapUnit, int framesUnit, FilterShaders.Mode filter, int spritesUnit, int atlasUnit, int detailUnit, int poolUnit) {
            this(mapUnit, framesUnit, filter, spritesUnit, atlasUnit, detailUnit, poolUnit, -1, -1, -1);
        }

        boolean animations() {
            return mapUnit >= 0;
        }

        boolean split() {
            return animations() && movingUnit >= 0;
        }
    }

    /** For animations only. */
    static String patch(String source, int mapUnit, int framesUnit) {
        return patch(source, new Setup(mapUnit, framesUnit, null, -1, -1));
    }

    /**
     * @return the source with every use of the atlas's sampler replaced, or null when it has none, or one
     *         that is not understood
     */
    static String patch(String source, Setup setup) {
        return patch(source, setup, null);
    }

    private static Pattern sampler(String names) {
        return Pattern.compile("uniform\\s+sampler2D\\s+(" + names + ")\\s*;[^\\n]*\\n?");
    }

    /** The name of the texture a fragment shader of 26.3 or later reads, or null. */
    static String sampled(String source) {
        Matcher call = SAMPLED.matcher(source);
        return call.find() && sampler(call.group(1)).matcher(source).find() ? call.group(1) : null;
    }

    /** @param name of the texture; null for one of those that are known */
    static String patch(String source, Setup setup, String name) {
        Pattern declaration = name == null ? SAMPLER : sampler(name);
        Matcher sampler = declaration.matcher(source);
        Matcher version = VERSION.matcher(source);
        if (!sampler.find() || !version.find() || source.contains("tessera_")) {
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
                wrappers.append(assemble(WRAPPER, setup).replace("LEVEL", "1.0").replaceAll("MOVED\\((at\\.\\w+)\\)", "FUNCTION(tessera_Moving, $1, 1.0 / vec2(textureSize(tessera_Moving, 0)))")
                        .replace("FUNCTION", function));
            }
        }
        Matcher main = MAIN.matcher(patched);
        Matcher declared = declaration.matcher(patched);
        if (!main.find() || !declared.find() || declared.start() > main.start()) {
            return null;
        }
        FilterShaders.Mode filter = setup.filter();
        if (filter != null && filter.filter() == TextureFilter.GAME && !used.isEmpty()) {
            // The game's functions smooth the edges between texels themselves.
            filter = filter.with(TextureFilter.SMOOTH);
        }
        String declarations = MIX
                + (!setup.animations() ? "" : ANIMATIONS.replace("MAP_UNIT", Integer.toString(setup.mapUnit()))
                        .replace("FRAMES_UNIT", Integer.toString(setup.framesUnit())))
                + (!setup.split() ? "" : MOVING.replace("MOVING_UNIT", Integer.toString(setup.movingUnit())))
                + (filter == null ? "" : FilterShaders.declarations(filter, setup))
                + (!setup.split() ? "" : SHOWN) + assemble(TEXTURE, setup).replace("LEVEL", "level").replace("MOVED(", "tessera_shown(");
        int afterVersion = version.end();
        return patched.substring(0, afterVersion) + "#extension GL_ARB_shading_language_420pack : enable\n"
                + (filter != null && filter.entities() || setup.split() ? "#extension GL_ARB_texture_query_levels : enable\n" : "")
                + (setup.split() ? "#extension GL_ARB_texture_query_lod : enable\n" : "")
                + patched.substring(afterVersion, declared.end()) + declarations
                + patched.substring(declared.end(), main.start()) + "\n" + wrappers + patched.substring(main.start());
    }

    // ---- vertex shaders ----

    /** The coordinate handed to the fragment shader: the game's, and Sodium's for blocks. */
    private static final Pattern COORDINATE = Pattern.compile("(?m)^\\s*out\\s+vec2\\s+(texCoord0|v_TexCoord|_interface_variable_\\d+)\\s*;");
    private static final Pattern MAIN_START = Pattern.compile("(?m)^\\s*void\\s+main\\s*\\(\\s*(void)?\\s*\\)");
    private static final Pattern PROJECTION = Pattern.compile("\\b(\\w+\\.ProjMat|ProjMat(?!\\s*;)|u_ProjectionMatrix)\\b");

    /**
     * Has a vertex shader note which sprites of the atlas are near, for {@link AtlasStreaming}.
     *
     * @param setup     for a streamed atlas
     * @param imageUnit image unit of the buffer it writes to
     * @return null when it hands on no coordinate that is known
     */
    static String patchVertices(String source, Setup setup, int imageUnit) {
        return patchVertices(source, setup, imageUnit, null);
    }

    /** @param atlas what the fragment shader calls the texture; null for one of the names that are known */
    static String patchVertices(String source, Setup setup, int imageUnit, String atlas) {
        Matcher coordinate = COORDINATE.matcher(source);
        Matcher version = VERSION.matcher(source);
        Matcher main = MAIN_START.matcher(source);
        if (!coordinate.find() || !version.find() || !main.find() || !source.contains("gl_Position") || source.contains("tessera_")) {
            return null;
        }
        String name = coordinate.group(1);
        if (atlas != null && coordinate.find()) {
            return null; // which one?
        }
        String sampler = atlas != null ? atlas : name.equals("texCoord0") ? "Sampler0" : "u_BlockTex";
        boolean declared = sampler(sampler).matcher(source).find();
        Matcher projection = PROJECTION.matcher(source);
        // 1.43 is a field of view of 70 degrees.
        String focal = projection.find() ? projection.group(1) + "[1][1]" : "1.43";
        // Sodium keeps coordinates in 15 bits, rounded: at an edge they may be of the sprite next to it. It has which way is out.
        String inside = source.contains("_vert_tex_diffuse_coord_bias") ? name + " - _vert_tex_diffuse_coord_bias * 4.0e-5" : name;
        return source.substring(0, version.end()) + "#extension GL_ARB_shading_language_420pack : enable\n"
                + "#extension GL_ARB_shader_image_load_store : enable\n"
                + source.substring(version.end(), main.start()) + (declared ? "\n" : "\nuniform sampler2D " + sampler + ";\n")
                + VERTICES.replace("SPRITES_UNIT", Integer.toString(setup.spritesUnit())).replace("ATLAS_UNIT", Integer.toString(setup.atlasUnit()))
                        .replace("DETAIL_UNIT", Integer.toString(setup.detailUnit())).replace("IMAGE_UNIT", Integer.toString(imageUnit))
                        .replace("EXTENT\n", SurfaceShaders.EXTENT)
                + "void tessera_main()" + source.substring(main.end())
                + "\nvoid main() {\n    tessera_main();\n    tessera_want(" + sampler + ", " + inside + ", abs(" + focal + "));\n}\n";
    }

    private static final String VERTICES = """
            layout(binding = SPRITES_UNIT) uniform usampler2D tessera_Sprites;
            layout(binding = ATLAS_UNIT) uniform sampler2D tessera_Atlas;
            layout(binding = DETAIL_UNIT) uniform usampler2D tessera_Detail;
            layout(r32ui, binding = IMAGE_UNIT) uniform uimageBuffer tessera_Wanted;

            EXTENT
            // How near a sprite is where it needs more than the atlas has: from 128 on, or up to there when it only will once the camera
            // has gone on for as many blocks as the lead says.
            void tessera_note(ivec2 cell, uint sprite, float reach, float lead) {
                uvec2 extent = tessera_extent(texelFetch(tessera_Sprites, cell, 0));
                float each = float(max(extent.x, extent.y)) / reach;
                float now = max(abs(gl_Position.w) - 1.5, 0.0) * each;
                float soon = max(abs(gl_Position.w) - 1.5 - lead, 0.0) * each;
                if (soon < 1.0) {
                    imageAtomicMax(tessera_Wanted, int(sprite), now < 1.0 ? uint(127.0 * (1.0 - now)) + 128u : uint(126.0 * (1.0 - soon)) + 1u);
                }
            }

            // Notes the sprite at uv when a texel of the level the atlas begins with would cover more than a pixel here. The first
            // number says how far to look, and above its 16 bits the lead in 16ths of a block: 0 most of the time. A block may be as
            // much closer than its corners as it is long.
            void tessera_want(sampler2D atlas, vec2 uv, float focal) {
                uint asked = imageLoad(tessera_Wanted, 0).r;
                uint reach = asked & 65535u;
                if (reach == 0u || gl_Position.w == 1.0) {
                    return; // the GUI is flat, and small
                }
                ivec2 size = textureSize(atlas, 0);
                ivec2 cells = textureSize(tessera_Detail, 0);
                if (cells.x < 2 || size != textureSize(tessera_Atlas, 0) || cells != textureSize(tessera_Sprites, 0)) {
                    return;
                }
                // Where the game leaves coordinates right on the edge of a sprite, the one it belongs to is on either side.
                vec2 edge = 0.01 / vec2(size);
                uint before = 0u;
                for (int i = 0; i < 4; i++) {
                    vec2 at = uv + edge * vec2((i & 1) == 0 ? 1.0 : -1.0, i < 2 ? 1.0 : -1.0);
                    ivec2 cell = clamp(ivec2(at * vec2(cells)), ivec2(0), cells - 1);
                    uint sprite = texelFetch(tessera_Detail, cell, 0).a;
                    if (sprite != 0u && sprite != before) {
                        before = sprite;
                        tessera_note(cell, sprite, float(reach) * focal, float(asked >> 16u) / 16.0);
                    }
                }
            }

            """;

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
    private static final String ANIMATIONS = """
            layout(binding = MAP_UNIT) uniform usampler2D tessera_Map;
            layout(binding = FRAMES_UNIT) uniform sampler2D tessera_Frames;

            // False outside an animation, and in a texture that is not the atlas. shift: to its frame, and to the next one; next: how much of the next one.
            bool tessera_find(sampler2D atlas, vec2 uv, out vec4 shift, out float next) {
                ivec2 size = textureSize(atlas, 0);
                ivec2 cells = textureSize(tessera_Map, 0);
                shift = vec4(0.0);
                next = 0.0;
                tessera_whole = 1.0;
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
                tessera_whole = more.w;
                return true;
            }

            """;

    /**
     * An animated sprite is somewhere else altogether: at as many texels from where the texture of the moving ones begins as the shift says, more
     * than it is from where the atlas does.
     */
    private static final String MOVING = """
            layout(binding = MOVING_UNIT) uniform sampler2D tessera_Moving;

            // The level that the driver would read of the atlas: 0 also where the game reads it without its smaller versions.
            float tessera_level(sampler2D atlas, vec2 uv) {
            #ifdef GL_ARB_texture_query_lod
                return textureQueryLOD(atlas, uv).x;
            #else
                return 1.0;
            #endif
            }

            // False where nothing moves. at: the frame, and the next one; how fast the coordinate changes is then of that texture too.
            bool tessera_moving(sampler2D atlas, vec2 uv, float level, float bias, out vec4 at, out float next) {
                if (!tessera_find(atlas, uv, at, next)) {
                    return false;
                }
                vec2 scale = vec2(textureSize(atlas, 0)) * tessera_whole / vec2(textureSize(tessera_Moving, 0));
                at += (uv * scale).xyxy;
                scale *= level > 0.0 || tessera_whole > 1.0 ? exp2(bias) : 0.0;
                tessera_dx *= scale;
                tessera_dy *= scale;
                return true;
            }

            """;

    /**
     * Reads the texture of what moves as the game reads its atlas outside of the terrain: the nearest texel, of the two versions around the size it
     * is drawn at. By hand, as that texture has the filter that the functions of the terrain need from 1.21.11 on.
     */
    private static final String SHOWN = """
            vec4 tessera_shown(vec2 at) {
            #ifdef GL_ARB_texture_query_levels
                vec2 size = vec2(textureSize(tessera_Moving, 0));
                vec2 dx = tessera_dx * size;
                vec2 dy = tessera_dy * size;
                float level = min(0.5 * log2(max(max(dot(dx, dx), dot(dy, dy)), 1.0)), float(textureQueryLevels(tessera_Moving) - 1));
                ivec2 texel = ivec2(at * size);
                int above = int(level);
                float part = level - float(above);
                vec4 color = texelFetch(tessera_Moving, texel >> above, above);
                return part > 0.0 ? mix(color, texelFetch(tessera_Moving, texel >> (above + 1), above + 1), part) : color;
            #else
                return textureGrad(tessera_Moving, at, tessera_dx, tessera_dy);
            #endif
            }

            """;

    /** Puts in the lines that find the frame, and those that filter. */
    private static String assemble(String function, Setup setup) {
        boolean surfaces = setup.filter() != null && setup.filter().surfaces();
        return function.replace("FIND", setup.animations() && !setup.split() ? "tessera_find(atlas, uv, shift, next)" : "false")
                .replace("    STILL\n", !setup.split() ? "" : setup.filter() == null ? STILL + LEVEL : LEVEL)
                .replace("UNMOVED", setup.split() && setup.filter() == null ? "still" : "texture(atlas, uv, bias)")
                .replace("    SPLIT\n", !setup.split() ? "" : SPLIT)
                .replace("    FILTER\n", setup.filter() == null || !setup.filter().blocks() ? "" : FILTER
                        .replace("        ENTER\n", surfaces ? SurfaceShaders.ENTER : "").replace("        LEAVE\n", surfaces ? SurfaceShaders.LEAVE : ""))
                .replace("    LOOK\n", surfaces ? SurfaceShaders.LOOK : "")
                .replace("    ENTITY\n", setup.filter() == null || !setup.filter().entities() ? "" : ENTITY);
    }

    private static final String MIX = """
            vec2 tessera_dx;
            vec2 tessera_dy;
            float tessera_whole; // texels of the whole atlas for each that its texture begins with

            // Two frames blended: a colour counts as much as it can be seen.
            vec4 tessera_mix(vec4 one, vec4 other, float part) {
                float alpha = mix(one.a, other.a, part);
                vec3 color = mix(one.rgb * one.a, other.rgb * other.a, part);
                return vec4(alpha > 0.0 ? color / alpha : one.rgb, alpha);
            }

            """;

    /** What asks how the coordinate changes from one pixel to the next comes before the first pixels go another way. */
    private static final String STILL = """
                vec4 still = texture(atlas, uv, bias);
            """;
    private static final String LEVEL = """
                float level = tessera_level(atlas, uv);
            """;

    private static final String SPLIT = """
                vec4 at;
                float other;
                if (tessera_moving(atlas, uv, LEVEL, bias, at, other)) {
                    vec4 now = MOVED(at.xy);
                    return other > 0.0 ? tessera_mix(now, MOVED(at.zw), other) : now;
                }
            """;

    private static final String FILTER = """
                if (tessera_measure(atlas, uv, tessera_dx, tessera_dy, bias)) {
                    ENTER
                    vec4 filtered = tessera_filtered(uv, shift.xy);
                    LEAVE
                    return next > 0.0 ? tessera_mix(filtered, tessera_filtered(uv, shift.zw), next) : filtered;
                }
            """;

    private static final String ENTITY = """
                vec4 entity;
                if (tessera_entity(atlas, uv, bias, entity)) {
                    return entity;
                }
            """;

    private static final String TEXTURE = """
            vec4 tessera_texture(sampler2D atlas, vec2 uv, float bias) {
                tessera_dx = dFdx(uv);
                tessera_dy = dFdy(uv);
                LOOK
                STILL
                SPLIT
                vec4 shift = vec4(0.0);
                float next = 0.0;
                bool moved = FIND;
                FILTER
                ENTITY
                if (!moved) {
                    return UNMOVED;
                }
                vec2 dx = tessera_dx * exp2(bias);
                vec2 dy = tessera_dy * exp2(bias);
                vec4 color = textureGrad(atlas, uv + shift.xy, dx, dy);
                return next > 0.0 ? tessera_mix(color, textureGrad(atlas, uv + shift.zw, dx, dy), next) : color;
            }

            vec4 tessera_texture(sampler2D atlas, vec2 uv) {
                return tessera_texture(atlas, uv, 0.0);
            }

            """;

    private static final String WRAPPER = """
            vec4 tessera_FUNCTION(sampler2D atlas, vec2 uv, vec2 pixelSize) {
                const float bias = 0.0;
                tessera_dx = dFdx(uv);
                tessera_dy = dFdy(uv);
                LOOK
                SPLIT
                vec4 shift = vec4(0.0);
                float next = 0.0;
                bool moved = FIND;
                FILTER
                if (!moved) {
                    return FUNCTION(atlas, uv, pixelSize);
                }
                vec4 color = FUNCTION(atlas, uv + shift.xy, pixelSize);
                return next > 0.0 ? tessera_mix(color, FUNCTION(atlas, uv + shift.zw, pixelSize), next) : color;
            }

            """;
}
