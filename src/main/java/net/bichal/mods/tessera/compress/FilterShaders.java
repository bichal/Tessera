package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;

/**
 * The texture filters the rewritten shaders have ({@link AnimationShaders}, {@link TextureFiltering}).
 *
 * <p>An atlas cannot simply be given a linear or anisotropic filter, as a texture of its own can: it would blend
 * each sprite's edges with whatever lies next to it. Here a map says which sprite a texel belongs to and where that
 * one ends, and every sample is held far enough inside for its filter not to reach out, on each mip level by itself.
 * The GPU's own bilinear filter does the rest, through a second binding of the atlas with a sampler that has it on: up
 * close, one lookup in the map and one sample per pixel.
 */
final class FilterShaders {

    private FilterShaders() {
    }

    /**
     * What the shaders are compiled with.
     *
     * @param anisotropy samples along the longer axis of a pixel's footprint, at most; 1 for none
     * @param bias       mip levels added to the one a pixel's footprint asks for
     * @param view       what to colour the result by
     * @param blocks     whether to filter the block atlas
     * @param entities   whether to filter the textures of entities, those with mip levels of ours ({@link EntityMipmaps})
     * @param streamed   whether the block atlas may begin at a lower mip level ({@link AtlasStreaming})
     * @param surface    what to do with the faces of blocks ({@link SurfaceShaders})
     */
    record Mode(TextureFilter filter, int anisotropy, float bias, TextureView view, boolean blocks, boolean entities, boolean streamed,
                SurfaceShaders.Surface surface) {

        Mode(TextureFilter filter, int anisotropy, float bias, TextureView view, boolean blocks, boolean entities, boolean streamed) {
            this(filter, anisotropy, bias, view, blocks, entities, streamed, SurfaceShaders.Surface.NONE);
        }

        /** For the block atlas alone. */
        Mode(TextureFilter filter, int anisotropy, float bias, TextureView view) {
            this(filter, anisotropy, bias, view, true, false, false);
        }

        Mode with(TextureFilter other) {
            return new Mode(other, anisotropy, bias, view, blocks, entities, streamed, surface);
        }

        /** What the driver can do of it; null for nothing. */
        Mode where(boolean canStream, boolean canTellEntities, boolean canPlace) {
            return blocks || entities && canTellEntities ? new Mode(filter, anisotropy, bias, view, blocks, entities && canTellEntities,
                    streamed && canStream, canPlace ? surface : SurfaceShaders.Surface.NONE) : null;
        }

        /** Whether its shaders look at where in the world a pixel is. */
        boolean surfaces() {
            return blocks && surface.any();
        }
    }

    static String declarations(Mode mode, AnimationShaders.Setup setup) {
        return "#define TESSERA_FILTER " + mode.filter().ordinal() + "\n"
                + "#define TESSERA_ANISOTROPY " + Math.max(1, mode.anisotropy()) + "\n"
                + "#define TESSERA_BIAS " + mode.bias() + "\n"
                + "#define TESSERA_VIEW " + mode.view().ordinal() + "\n"
                + (mode.blocks() ? "#define TESSERA_STREAMED " + (mode.streamed() ? 1 : 0) + "\n"
                        + "layout(binding = " + setup.spritesUnit() + ") uniform usampler2D tessera_Sprites;\n"
                        + "layout(binding = " + setup.atlasUnit() + ") uniform sampler2D tessera_Atlas;\n"
                        + (mode.streamed() ? "layout(binding = " + setup.detailUnit() + ") uniform usampler2D tessera_Detail;\n"
                        + "layout(binding = " + setup.poolUnit() + ") uniform sampler2D tessera_Pool;\n" : "") + SHARED + FUNCTIONS
                        + (mode.surfaces() ? SurfaceShaders.declarations(mode.surface(), setup.viewUnit(), setup.groundUnit()) : "")
                        : SHARED)
                + (mode.entities() ? ENTITIES : "");
    }

    /** For both kinds of textures. TESSERA_FILTER is TextureFilter's ordinal: 0 game, 1 smooth, 2 rgss, 3 bilinear, 4 bicubic. */
    private static final String SHARED = """
            // The axes of the ellipse a round pixel covers, from how the coordinate changes across it, in texels. Returns the
            // width a mip level has to have texels for, and how many samples to take along the longer axis for that.
            float tessera_footprint(vec2 dx, vec2 dy, int most, out vec2 axis, out int taps) {
                axis = vec2(0.0);
                taps = 1;
                if (most < 2) {
                    return max(length(dx), length(dy));
                }
                float a = dx.x * dx.x + dy.x * dy.x;
                float b = dx.x * dx.y + dy.x * dy.y;
                float c = dx.y * dx.y + dy.y * dy.y;
                float mean = 0.5 * (a + c);
                float apart = sqrt(0.25 * (a - c) * (a - c) + b * b);
                float longer = sqrt(mean + apart);
                float shorter = sqrt(max(mean - apart, 0.0));
                float ratio = clamp(longer / max(shorter, 1.0), 1.0, float(most));
                vec2 along = a > c ? vec2(apart + 0.5 * (a - c), b) : vec2(b, apart + 0.5 * (c - a));
                axis = along * (longer / max(length(along), 1e-12));
                taps = int(ceil(ratio - 0.05));
                return longer / ratio;
            }

            // Adds a sample up: a colour counts as much as it can be seen.
            void tessera_add(inout vec4 sum, vec4 color, float weight) {
                sum += vec4(color.rgb * color.a, color.a) * weight;
            }

            vec4 tessera_sum(vec4 sum, vec4 otherwise) {
                return sum.a > 0.002 ? vec4(sum.rgb / sum.a, sum.a) : vec4(otherwise.rgb, sum.a);
            }

            vec3 tessera_paint(vec3 color, float lod, int taps) {
            #if TESSERA_VIEW == 1
                vec3 paint = mix(vec3(0.1, 0.8, 0.2), vec3(1.0, 0.9, 0.1), clamp(lod - 1.0, 0.0, 1.0));
                paint = mix(paint, vec3(1.0, 0.5, 0.0), clamp(lod - 2.0, 0.0, 1.0));
                paint = mix(paint, vec3(0.9, 0.05, 0.05), clamp(lod - 3.0, 0.0, 1.0));
                return mix(color, paint, 0.65 * min(lod, 1.0));
            #elif TESSERA_VIEW == 2
                float many = log2(float(taps)) / 4.0;
                return mix(color, mix(vec3(0.1, 0.4, 1.0), vec3(1.0, 0.1, 0.0), many), taps > 1 ? 0.65 : 0.0);
            #else
                return color;
            #endif
            }

            """;

    private static final String FUNCTIONS = """
            // The sprite's edges and all other places are in texels of level 0.
            vec4 tessera_rect;
            vec2 tessera_size;
            vec2 tessera_soft;   // how much of a texel its blend into the next one takes, 1 for all of it
            vec2 tessera_dxTexels;
            vec2 tessera_dyTexels;
            vec2 tessera_axis;   // the longer axis of the pixel's footprint
            float tessera_lod;
            float tessera_half;  // of the sprite's shorter side
            int tessera_taps;
            bool tessera_cutout; // only has opaque and invisible texels
            float tessera_first;  // the mip level the atlas's texture begins with
            float tessera_least;  // the finest one there is of this sprite: before the first, those are in the pool
            float tessera_unit;   // a texel of that one, or of the next coarser
            float tessera_asked;  // the one it would take
            float tessera_last;   // the coarsest one
            uvec4 tessera_sprite; // as it is in the map
            #if TESSERA_STREAMED
            vec2 tessera_tile;    // where in the pool
            #endif

            EXTENT
            // The sprite at uv and the pixel's footprint on it; false in a texture that is not the atlas.
            bool tessera_measure(sampler2D atlas, vec2 uv, vec2 dx, vec2 dy, float bias) {
                ivec2 size = textureSize(atlas, 0);
                ivec2 cells = textureSize(tessera_Sprites, 0);
                if (size != textureSize(tessera_Atlas, 0) || size.x < 2 || size.x * cells.y != size.y * cells.x) {
                    return false;
                }
                ivec2 cell = clamp(ivec2(uv * vec2(cells)), ivec2(0), cells - 1);
                uvec4 sprite = texelFetch(tessera_Sprites, cell, 0);
                if (sprite.z == 0u) {
                    return false;
                }
                vec2 extent = vec2(tessera_extent(sprite));
                float last = float(sprite.z >> 13u);
                tessera_last = last;
                tessera_sprite = sprite;
                tessera_cutout = (sprite.w & 32768u) != 0u;
                tessera_rect.xy = vec2(sprite.xy & 32767u);
                tessera_rect.zw = tessera_rect.xy + extent;
                tessera_first = 0.0;
                tessera_least = 0.0;
            #if TESSERA_STREAMED
                if (textureSize(tessera_Detail, 0) == cells) {
                    uvec4 detail = texelFetch(tessera_Detail, cell, 0);
                    tessera_first = float(detail.z >> 8u);
                    tessera_least = float(detail.z & 255u) / 32.0;
                    tessera_tile = vec2(int(detail.x) - 1, int(detail.y)) * STREAM_UNIT;
                }
            #endif
                tessera_unit = exp2(floor(tessera_least));
                tessera_size = vec2(size) * exp2(tessera_first);
                tessera_dxTexels = dx * tessera_size;
                tessera_dyTexels = dy * tessera_size;
                vec2 across = abs(tessera_dxTexels) + abs(tessera_dyTexels);
                float width = tessera_footprint(tessera_dxTexels, tessera_dyTexels, TESSERA_ANISOTROPY, tessera_axis, tessera_taps);
                float lod = log2(max(width, 1e-6)) + bias + TESSERA_BIAS;
            #if TESSERA_FILTER == 2
                if (tessera_taps == 1) {
                    lod -= 1.0; // each of the four stands for half the pixel's width
                    across *= 0.5;
                }
            #endif
                tessera_asked = lod;
                tessera_lod = clamp(lod, tessera_least, last);
                across /= tessera_unit;
                tessera_half = 0.5 * min(extent.x, extent.y);
            #if TESSERA_FILTER == 0
                across = 2.0 * across - 1.0; // hard edges up close, and none where the mip levels begin
            #endif
                tessera_soft = clamp(across + tessera_lod - floor(tessera_least), 1e-5, 1.0);
                return true;
            }

            // One mip level, half a texel of it inside the sprite: as far as the GPU's bilinear filter reaches.
            vec4 tessera_level(vec2 at, vec2 shift, float level) {
                float inside = min(0.5 * exp2(level), tessera_half);
                at = clamp(at, tessera_rect.xy + inside, tessera_rect.zw - inside);
            #if TESSERA_STREAMED
                if (level < tessera_first) {
                    return textureLod(tessera_Pool, (tessera_tile + at - tessera_rect.xy) / vec2(textureSize(tessera_Pool, 0)), level);
                }
            #endif
                return textureLod(tessera_Atlas, at / tessera_size + shift, level - tessera_first);
            }

            vec4 tessera_tap(vec2 at, vec2 shift) {
            #if TESSERA_FILTER < 3
                at /= tessera_unit;
                vec2 seam = floor(at + 0.5);
                at = (seam + clamp((at - seam) / tessera_soft, -0.5, 0.5)) * tessera_unit;
            #endif
                float level = floor(tessera_lod);
                vec4 color = tessera_level(at, shift, level);
                return tessera_lod > level ? mix(color, tessera_level(at, shift, level + 1.0), tessera_lod - level) : color;
            }

            #if TESSERA_FILTER == 4
            // A texel of the first level, which has to be there.
            vec4 tessera_fetch(ivec2 at, ivec2 move) {
            #if TESSERA_STREAMED
                if (tessera_first > 0.0) {
                    return texelFetch(tessera_Pool, ivec2(tessera_tile) + at - ivec2(tessera_rect.xy), 0);
                }
            #endif
                return texelFetch(tessera_Atlas, at + move, 0);
            }

            vec4 tessera_curve(float t) {
                return 0.5 * vec4(((2.0 - t) * t - 1.0) * t, (3.0 * t - 5.0) * t * t + 2.0, ((4.0 - 3.0 * t) * t + 1.0) * t, (t - 1.0) * t * t);
            }

            vec4 tessera_bicubic(vec2 at, vec2 shift) {
                ivec2 corner = ivec2(floor(at - 0.5));
                vec2 part = at - 0.5 - vec2(corner);
                vec4 columns = tessera_curve(part.x);
                vec4 rows = tessera_curve(part.y);
                ivec2 first = ivec2(tessera_rect.xy);
                ivec2 final = ivec2(tessera_rect.zw) - 1;
                ivec2 move = ivec2(floor(shift * tessera_size + 0.5));
                vec4 sum = vec4(0.0);
                vec4 least = vec4(1.0);
                vec4 most = vec4(0.0);
                for (int y = 0; y < 4; y++) {
                    for (int x = 0; x < 4; x++) {
                        vec4 color = tessera_fetch(clamp(corner + ivec2(x, y) - 1, first, final), move);
                        tessera_add(sum, color, columns[x] * rows[y]);
                        if ((x == 1 || x == 2) && (y == 1 || y == 2)) {
                            least = min(least, color);
                            most = max(most, color);
                        }
                    }
                }
                return clamp(tessera_sum(sum, least), least, most); // without halos
            }
            #endif

            vec4 tessera_samples(vec2 uv, vec2 shift) {
                vec2 at = uv * tessera_size;
            #if TESSERA_ANISOTROPY > 1
                if (tessera_taps > 1) {
                    vec4 sum = vec4(0.0);
                    vec4 color = vec4(0.0);
                    float part = 1.0 / float(tessera_taps);
                    for (int i = 0; i < tessera_taps; i++) {
                        color = tessera_tap(at + tessera_axis * ((float(i) + 0.5) * part - 0.5), shift);
                        tessera_add(sum, color, part);
                    }
                    return tessera_sum(sum, color);
                }
            #endif
            #if TESSERA_FILTER == 2
                vec4 sum = vec4(0.0);
                vec4 one = tessera_tap(at + 0.125 * tessera_dxTexels + 0.375 * tessera_dyTexels, shift);
                tessera_add(sum, one, 0.25);
                tessera_add(sum, tessera_tap(at + 0.375 * tessera_dxTexels - 0.125 * tessera_dyTexels, shift), 0.25);
                tessera_add(sum, tessera_tap(at - 0.125 * tessera_dxTexels - 0.375 * tessera_dyTexels, shift), 0.25);
                tessera_add(sum, tessera_tap(at - 0.375 * tessera_dxTexels + 0.125 * tessera_dyTexels, shift), 0.25);
                return tessera_sum(sum, one);
            #else
            #if TESSERA_FILTER == 4
                if (tessera_lod == 0.0 && max(tessera_soft.x, tessera_soft.y) < 1.0) {
                    return tessera_bicubic(at, shift);
                }
            #endif
                return tessera_tap(at, shift);
            #endif
            }

            // The atlas at uv as measured, moved by shift: to a frame of an animation. A cutout texture is drawn or not
            // where half of it is there: some of the game's shaders draw what has a tenth of alpha, for unfiltered ones.
            vec4 tessera_filtered(vec2 uv, vec2 shift) {
                vec4 color = tessera_samples(uv, shift);
                if (tessera_cutout) {
                    color.a = color.a < 0.5 ? 0.0 : 1.0;
                }
                color.rgb = tessera_paint(color.rgb, tessera_lod, tessera_taps);
            #if TESSERA_VIEW == 3
                // Where the atlas itself does not have the detail: green when the pool does, red when it does not.
                if (tessera_asked < tessera_first) {
                    color.rgb = mix(color.rgb, tessera_least < tessera_first ? vec3(0.1, 0.9, 0.2) : vec3(1.0, 0.1, 0.0), 0.5);
                }
            #endif
                return color;
            }

            """.replace("STREAM_UNIT", AtlasStreaming.UNIT + ".0").replace("EXTENT\n", SurfaceShaders.EXTENT);

    /**
     * Textures of entities are whole ones, bound by the game with a sampler of its own, which on some versions has no
     * mip levels: every texel is fetched by itself, which no sampler has a say in. The last level is a mark.
     */
    private static final String ENTITIES = """
            // Four texels of a level blended, at a place in texels of the first one.
            vec4 tessera_entityLevel(sampler2D image, vec2 at, int level, float soft) {
                ivec2 size = textureSize(image, level);
                at /= exp2(float(level));
                vec2 seam = floor(at + 0.5);
                vec2 part = clamp((at - seam) / soft, -0.5, 0.5) + 0.5;
                ivec2 corner = ivec2(seam) - 1;
                ivec2 low = corner - size * ivec2(floor((vec2(corner) + 0.5) / vec2(size))); // the texture repeats
                ivec2 high = (low + 1) % size;
                vec4 one = texelFetch(image, low, level);
                vec4 sum = vec4(0.0);
                tessera_add(sum, one, (1.0 - part.x) * (1.0 - part.y));
                tessera_add(sum, texelFetch(image, ivec2(high.x, low.y), level), part.x * (1.0 - part.y));
                tessera_add(sum, texelFetch(image, ivec2(low.x, high.y), level), (1.0 - part.x) * part.y);
                tessera_add(sum, texelFetch(image, high, level), part.x * part.y);
                return sum;
            }

            vec4 tessera_entityTap(sampler2D image, vec2 at, float lod, float soft) {
                int level = int(lod);
                vec4 color = tessera_entityLevel(image, at, level, level > 0 ? 1.0 : soft);
                return lod > float(level) ? mix(color, tessera_entityLevel(image, at, level + 1, 1.0), lod - float(level)) : color;
            }

            // False for a texture without mip levels of ours.
            bool tessera_entity(sampler2D image, vec2 uv, float bias, out vec4 color) {
                int levels = textureQueryLevels(image);
                color = vec4(0.0);
                if (levels < 2) {
                    return false;
                }
                vec4 mark = texelFetch(image, ivec2(0), levels - 1) * 255.0;
                if (any(greaterThan(abs(mark.rga - vec3(MARK_RED, MARK_GREEN, 255.0)), vec3(3.0)))) {
                    return false;
                }
                vec2 size = vec2(textureSize(image, 0));
                vec2 dx = tessera_dx * size;
                vec2 dy = tessera_dy * size;
                vec2 axis;
                int taps;
                float width = tessera_footprint(dx, dy, min(TESSERA_ANISOTROPY, 4), axis, taps);
                float lod = clamp(log2(max(width, 1e-6)) + bias + TESSERA_BIAS, 0.0, float(levels - 2));
                vec2 across = abs(dx) + abs(dy);
            #if TESSERA_FILTER == 0
                across = 2.0 * across - 1.0;
            #elif TESSERA_FILTER > 2
                across = vec2(1.0);
            #endif
                float soft = clamp(max(across.x, across.y) + lod, 1e-5, 1.0);
                vec4 sum = vec4(0.0);
                for (int i = 0; i < taps; i++) {
                    sum += tessera_entityTap(image, uv * size + axis * ((float(i) + 0.5) / float(taps) - 0.5), lod, soft);
                }
                sum /= float(taps);
                color = sum.a > 0.002 ? vec4(sum.rgb / sum.a, sum.a) : vec4(0.0);
                color.rgb = tessera_paint(color.rgb, lod, taps);
                if (mark.b > 128.0) {
                    // Nothing at all where it is not drawn: the game adds the colour of glowing eyes whatever their alpha.
                    color = color.a < 0.5 ? vec4(0.0) : vec4(color.rgb, 1.0);
                }
                return true;
            }

            """.replace("MARK_RED", EntityMipmaps.MARK_RED + ".0").replace("MARK_GREEN", EntityMipmaps.MARK_GREEN + ".0");
}
