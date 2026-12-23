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
     */
    record Mode(TextureFilter filter, int anisotropy, float bias, TextureView view) {
    }

    static String declarations(Mode mode, int spritesUnit, int atlasUnit) {
        return "#define TESSERA_FILTER " + mode.filter().ordinal() + "\n"
                + "#define TESSERA_ANISOTROPY " + Math.max(1, mode.anisotropy()) + "\n"
                + "#define TESSERA_BIAS " + mode.bias() + "\n"
                + "#define TESSERA_VIEW " + mode.view().ordinal() + "\n"
                + "layout(binding = " + spritesUnit + ") uniform usampler2D tessera_Sprites;\n"
                + "layout(binding = " + atlasUnit + ") uniform sampler2D tessera_Atlas;\n" + FUNCTIONS;
    }

    /** TESSERA_FILTER is TextureFilter's ordinal: 0 game, 1 smooth, 2 rgss, 3 bilinear, 4 bicubic. */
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

            // The sprite at uv and the pixel's footprint on it; false in a texture that is not the atlas.
            bool tessera_measure(sampler2D atlas, vec2 uv, vec2 dx, vec2 dy, float bias) {
                ivec2 size = textureSize(atlas, 0);
                ivec2 cells = textureSize(tessera_Sprites, 0);
                if (size != textureSize(tessera_Atlas, 0) || size.x < 2 || size.x * cells.y != size.y * cells.x) {
                    return false;
                }
                uvec4 sprite = texelFetch(tessera_Sprites, clamp(ivec2(uv * vec2(cells)), ivec2(0), cells - 1), 0);
                if (sprite.z == 0u) {
                    return false;
                }
                vec2 extent = vec2(sprite.zw & 8191u);
                float last = float(sprite.z >> 13u);
                tessera_cutout = (sprite.w & 32768u) != 0u;
                tessera_rect = vec4(vec2(sprite.xy), vec2(sprite.xy) + extent);
                tessera_size = vec2(size);
                tessera_dxTexels = dx * tessera_size;
                tessera_dyTexels = dy * tessera_size;
                vec2 across = abs(tessera_dxTexels) + abs(tessera_dyTexels);
                tessera_taps = 1;
                float width = max(length(tessera_dxTexels), length(tessera_dyTexels));
            #if TESSERA_ANISOTROPY > 1
                // The axes of the ellipse a round pixel covers.
                float a = tessera_dxTexels.x * tessera_dxTexels.x + tessera_dyTexels.x * tessera_dyTexels.x;
                float b = tessera_dxTexels.x * tessera_dxTexels.y + tessera_dyTexels.x * tessera_dyTexels.y;
                float c = tessera_dxTexels.y * tessera_dxTexels.y + tessera_dyTexels.y * tessera_dyTexels.y;
                float mean = 0.5 * (a + c);
                float apart = sqrt(0.25 * (a - c) * (a - c) + b * b);
                float longer = sqrt(mean + apart);
                float shorter = sqrt(max(mean - apart, 0.0));
                float ratio = clamp(longer / max(shorter, 1.0), 1.0, float(TESSERA_ANISOTROPY));
                vec2 along = a > c ? vec2(apart + 0.5 * (a - c), b) : vec2(b, apart + 0.5 * (c - a));
                tessera_axis = along * (longer / max(length(along), 1e-12));
                tessera_taps = int(ceil(ratio - 0.05));
                width = longer / ratio;
            #endif
                float lod = log2(max(width, 1e-6)) + bias + TESSERA_BIAS;
            #if TESSERA_FILTER == 2
                if (tessera_taps == 1) {
                    lod -= 1.0; // each of the four stands for half the pixel's width
                    across *= 0.5;
                }
            #endif
                tessera_lod = clamp(lod, 0.0, last);
                tessera_half = 0.5 * min(extent.x, extent.y);
            #if TESSERA_FILTER == 0
                across = 2.0 * across - 1.0; // hard edges up close, and none where the mip levels begin
            #endif
                tessera_soft = clamp(across + tessera_lod, 1e-5, 1.0);
                return true;
            }

            // One mip level, half a texel of it inside the sprite: as far as the GPU's bilinear filter reaches.
            vec4 tessera_level(vec2 at, vec2 shift, float level) {
                float inside = min(0.5 * exp2(level), tessera_half);
                return textureLod(tessera_Atlas, clamp(at, tessera_rect.xy + inside, tessera_rect.zw - inside) / tessera_size + shift, level);
            }

            vec4 tessera_tap(vec2 at, vec2 shift) {
            #if TESSERA_FILTER < 3
                vec2 seam = floor(at + 0.5);
                at = seam + clamp((at - seam) / tessera_soft, -0.5, 0.5);
            #endif
                float level = floor(tessera_lod);
                vec4 color = tessera_level(at, shift, level);
                return tessera_lod > level ? mix(color, tessera_level(at, shift, level + 1.0), tessera_lod - level) : color;
            }

            // Adds a sample up: a colour counts as much as it can be seen.
            void tessera_add(inout vec4 sum, vec4 color, float weight) {
                sum += vec4(color.rgb * color.a, color.a) * weight;
            }

            vec4 tessera_sum(vec4 sum, vec4 otherwise) {
                return sum.a > 0.002 ? vec4(sum.rgb / sum.a, sum.a) : vec4(otherwise.rgb, sum.a);
            }

            #if TESSERA_FILTER == 4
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
                        vec4 color = texelFetch(tessera_Atlas, clamp(corner + ivec2(x, y) - 1, first, final) + move, 0);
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
            #if TESSERA_VIEW == 1
                vec3 paint = mix(vec3(0.1, 0.8, 0.2), vec3(1.0, 0.9, 0.1), clamp(tessera_lod - 1.0, 0.0, 1.0));
                paint = mix(paint, vec3(1.0, 0.5, 0.0), clamp(tessera_lod - 2.0, 0.0, 1.0));
                paint = mix(paint, vec3(0.9, 0.05, 0.05), clamp(tessera_lod - 3.0, 0.0, 1.0));
                color.rgb = mix(color.rgb, paint, 0.65 * min(tessera_lod, 1.0));
            #elif TESSERA_VIEW == 2
                float many = log2(float(tessera_taps)) / 4.0;
                color.rgb = mix(color.rgb, mix(vec3(0.1, 0.4, 1.0), vec3(1.0, 0.1, 0.0), many), tessera_taps > 1 ? 0.65 : 0.0);
            #endif
                return color;
            }

            """;
}
