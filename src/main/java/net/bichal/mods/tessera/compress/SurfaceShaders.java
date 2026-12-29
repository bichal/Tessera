package net.bichal.mods.tessera.compress;

/**
 * What the rewritten shaders do with the faces of blocks, on top of {@link FilterShaders}: relief from the texture itself, textures
 * that differ by where their block is, and ground that runs into the ground next to it. All of it is worked out for each pixel from where it
 * is in the world, which follows from the camera ({@link SceneView}) and the pixel's depth: the game's vertices say nothing of it, and
 * neither do Sodium's.
 */
final class SurfaceShaders {

    private SurfaceShaders() {
    }

    /**
     * Bits of a sprite in the map of {@link TextureFiltering}: in its height, and in its corner. One that is varied is square, so that its
     * height gives way to the row of its {@link TexturePatches} in the table of {@link SceneView}.
     */
    static final int RELIEF = 0x4000, VARIED = 0x2000, INVERTED = 0x8000;

    /**
     * What the shaders are compiled with.
     *
     * @param relief   how deep a texture's darkest texels lie, in 32nds of a block; 0 for flat
     * @param outlined whether the outline of a block has relief too
     * @param varied   whether some textures differ from block to block
     * @param blended  whether the ground runs into other ground
     */
    record Surface(int relief, boolean outlined, boolean varied, boolean blended) {

        static final Surface NONE = new Surface(0, false, false, false);

        boolean any() {
            return relief > 0 || varied || blended;
        }

        /** Whether the shaders ask {@link GroundMap} what lies next to a block. */
        boolean surroundings() {
            return relief > 0 && outlined || blended;
        }
    }

    static String declarations(Surface surface, int viewUnit, int groundUnit) {
        return "#define TESSERA_RELIEF " + surface.relief() + "\n"
                + "#define TESSERA_OUTLINED " + (surface.relief() > 0 && surface.outlined() ? 1 : 0) + "\n"
                + "#define TESSERA_VARIED " + (surface.varied() ? 1 : 0) + "\n"
                + "#define TESSERA_BLENDED " + (surface.blended() ? 1 : 0) + "\n"
                + "layout(binding = " + viewUnit + ") uniform sampler2D tessera_View;\n"
                + (surface.surroundings() ? "layout(binding = " + groundUnit + ") uniform usampler2D tessera_Ground;\n" : "")
                + FUNCTIONS;
    }

    /** The size of a sprite of the map. */
    static final String EXTENT = """
            uvec2 tessera_extent(uvec4 sprite) {
                return uvec2(sprite.z, (sprite.w & BIT_VARIED) != 0u ? sprite.z : sprite.w) & 8191u;
            }

            """.replace("BIT_VARIED", VARIED + "u");

    /** Before the atlas is measured, as derivatives need every pixel to come by. */
    static final String LOOK = "    tessera_look();\n";
    /** Once it is measured. */
    static final String ENTER = "        uv = moved ? uv : tessera_enter(uv);\n";
    static final String LEAVE = "        filtered = moved ? filtered : tessera_leave(filtered);\n";

    private static final String FUNCTIONS = """
            bool tessera_inWorld;
            vec3 tessera_ray;      // from the eye to the pixel, any length
            vec3 tessera_place;    // the pixel, from the camera
            vec3 tessera_px;       // to the next pixel, and the one above
            vec3 tessera_py;
            vec3 tessera_normal;
            ivec3 tessera_block;
            vec2 tessera_onBlock;  // where on the block's top, from 0 to 1
            float tessera_shade;
            bool tessera_onGround;
            vec3 tessera_right;    // the way to the next block along the sprite, and down it
            vec3 tessera_under;
            bool tessera_loose;    // whether the sprite differs from block to block

            // Where in the world the pixel is. Not in the GUI, which is flat, nor in the hand, drawn when the world is done.
            void tessera_look() {
                vec4 right = texelFetch(tessera_View, ivec2(0, 0), 0);
                vec4 up = texelFetch(tessera_View, ivec2(1, 0), 0);
                vec4 ahead = texelFetch(tessera_View, ivec2(2, 0), 0);
                vec4 eye = texelFetch(tessera_View, ivec2(3, 0), 0);
                vec2 screen = gl_FragCoord.xy * vec2(up.w, ahead.w) * 2.0 - 1.0;
                tessera_inWorld = right.w > 0.0 && gl_FragCoord.w != 1.0 && gl_FragCoord.w > 0.0;
                tessera_ray = screen.x * right.xyz + screen.y * up.xyz + ahead.xyz;
                tessera_place = eye.xyz + tessera_ray / max(gl_FragCoord.w, 1e-6);
                tessera_px = dFdx(tessera_place);
                tessera_py = dFdy(tessera_place);
                tessera_shade = 1.0;
                tessera_onGround = false;
                tessera_loose = false;
            }

            float tessera_light(vec3 color) {
                return dot(color, vec3(0.299, 0.587, 0.114));
            }

            #if TESSERA_VARIED
            // Where to read a varied sprite for a place on the face, both in its texels. TexturePatches has cut out of it, for the middle of
            // a block and for a corner, what shows it shifted there, one of four ways. Which one, the block or the corner decides.
            vec2 tessera_varied(vec2 place, float size, uint sprite, vec3 right, vec3 under) {
                int row = 1 + int(sprite & 8191u);
                float cells = min(size, PATCH_CELLS);
                vec2 at = place / size;
                vec2 cell = floor(fract(at) * cells);
                vec2 off = abs(cell + 0.5 - 0.5 * cells);
                bool middle = off.x + off.y < 0.5 * cells;
                vec2 site = floor(middle ? at : at + 0.5);
                ivec3 where = ((tessera_block + ivec3(round(site.x * right + site.y * under))) & 65535) * ivec3(73856093, 19349663, 83492791);
                uint chance = (uint(where.x ^ where.y ^ where.z) + (middle ? 0u : 1540483477u)) * 2654435769u;
                chance = (chance ^ chance >> 15u) * 2246822519u;
                int way = int(chance >> 30u);
                int index = int(cell.y * cells + cell.x) * PATCH_WAYS + way;
                uint bits = uint(texelFetch(tessera_View, ivec2(index >> 6, row), 0)[index >> 4 & 3]);
                if ((bits >> uint(index & 15) & 1u) == 0u) {
                    return place;
                }
                float shift = texelFetch(tessera_View, ivec2(PATCH_SHIFTS + (middle ? 0 : 1), row), 0)[way];
                return place + vec2(mod(shift, 64.0), floor(shift / 64.0)) * (size / cells);
            }
            #endif

            #if TESSERA_OUTLINED || TESSERA_BLENDED
            uvec2 tessera_ground(ivec3 block) {
                if (textureSize(tessera_Ground, 0).x < GROUND_ACROSS) {
                    return uvec2(0u);
                }
                ivec3 section = block >> 4 & ivec3(7, 3, 7);
                ivec3 inside = block & 15;
                int slot = (section.y * 8 + section.z) * 8 + section.x;
                int at = (inside.z * 16 + inside.y) * 16 + inside.x;
                return texelFetch(tessera_Ground, ivec2(slot & 15, slot >> 4) * 64 + ivec2(at & 63, at >> 6), 0).xy;
            }
            #endif

            #if TESSERA_RELIEF > 0
            #if TESSERA_OUTLINED
            bool tessera_outlined;  // whether what is next to the block is known

            // Whether the ray has come out at the side of its block and into the open: there the block ends, and what is behind it is seen.
            bool tessera_gone(vec2 at, vec2 size) {
                vec2 over = floor(at / size);
                if (!tessera_outlined || over == vec2(0.0)) {
                    return false;
                }
                ivec3 next = tessera_block + ivec3(round(over.x * tessera_right + over.y * tessera_under));
                return (tessera_ground(next).y & OPEN) != 0u;
            }
            #endif

            // How high a place on the sprite lies, from 0 to 1: by how light it is next to the whole sprite.
            float tessera_height(vec2 place, float unit, float level, float mean, float sense) {
                vec2 at = place * unit;
                vec2 size = tessera_rect.zw - tessera_rect.xy;
            #if TESSERA_VARIED
                if (tessera_loose) {
                    at = tessera_varied(at, size.x, tessera_sprite.w, tessera_right, tessera_under);
                }
            #endif
                at = mod(at, size);
                float light = tessera_light(tessera_level(tessera_rect.xy + at, vec2(0.0), level).rgb);
                return clamp(0.6 + sense * (light / mean - 1.0), 0.0, 1.0);
            }

            // Follows the ray from where it enters the face, cell by cell, until it meets one. Each is a column of its own height, so that
            // pixel art stays pixel art. uphill and downhill: how the coordinate in texels changes along the world.
            vec2 tessera_carve(vec2 at, vec2 size, vec3 along, vec3 down, bool inverted, bool whole) {
                float level = max(ceil(log2(max(size.x, size.y) / 32.0)), max(floor(tessera_least), 0.0));
                float unit = exp2(level);
                float texel = sqrt(max(length(tessera_dxTexels) * length(tessera_dyTexels), 1e-12)) / unit;
                float near = 1.0 - smoothstep(0.3, 0.8, texel);
                if (near <= 0.0 || unit * 4.0 > min(size.x, size.y)) {
                    return at;
                }
                float mean = max(tessera_light(tessera_level(0.5 * (tessera_rect.xy + tessera_rect.zw), vec2(0.0), tessera_last).rgb), 0.04);
                float sense = inverted ? -1.3 : 1.3;
                vec3 view = normalize(tessera_ray);
                float steep = max(-dot(view, tessera_normal), 0.1);
                vec2 slope = vec2(dot(along, view), dot(down, view)) * (float(TESSERA_RELIEF) / 32.0 * near / (steep * unit));
                vec2 from = at / unit;
                if (level > max(floor(tessera_least), 0.0) || level >= 1.0) {
                    // Finer than pixel art: a smooth surface, the ray going down in steps, and between the last two by how far each was off.
                    float steps = clamp(ceil(max(abs(slope.x), abs(slope.y)) * 3.0), 4.0, 32.0);
                    float above = 0.0;
                    float deep = 0.0;
                    float high = 1.0;
                    for (float i = 0.0; i <= steps; i += 1.0) {
                        deep = i / steps;
                        high = tessera_height(from + slope * deep, unit, level, mean, sense);
                        float under = deep - (1.0 - high);
                        if (under >= 0.0) {
                            deep -= (under / max(under + above, 1e-5)) * (i > 0.0 ? 1.0 / steps : 0.0);
                            break;
                        }
                        above = -under;
                    }
                    tessera_shade = mix(1.0, 0.7 + 0.5 * high, near);
                    vec2 found = (from + slope * deep) * unit;
            #if TESSERA_OUTLINED
                    if (whole && tessera_gone(found, size)) {
                        discard;
                    }
            #endif
                    return tessera_loose ? found : whole ? mod(found, size) : clamp(found, vec2(0.02), size - 0.02);
                }
                vec2 cell = floor(from);
                vec2 toward = sign(slope);
                vec2 each = 1.0 / max(abs(slope), vec2(1e-6));       // of the depth, from one cell to the next
                vec2 next = (cell + max(toward, 0.0) - from) * toward * each;
                next = mix(next, vec2(1e6), equal(toward, vec2(0.0)));
                float depth = 0.0;
                float wall = 0.0;
                float height = 1.0;
                for (int i = 0; i < 40; i++) {
            #if TESSERA_OUTLINED
                    if (whole && tessera_gone((cell + 0.5) * unit, size)) {
                        discard;
                    }
            #endif
                    height = tessera_height(cell + 0.5, unit, level, mean, sense);
                    if (depth > 1.02 - height) {
                        break; // it is behind the wall of this one
                    }
                    wall = 0.0;
                    float out_ = min(next.x, next.y);
                    if (1.0 - height <= out_) {
                        depth = 1.0 - height;
                        break;
                    }
                    depth = out_;
                    if (next.x < next.y) {
                        cell.x += toward.x;
                        next.x += each.x;
                        wall = 1.0;
                    } else {
                        cell.y += toward.y;
                        next.y += each.y;
                        wall = 2.0;
                    }
                }
                vec2 hit = clamp(from + slope * depth, cell + 0.02, cell + 0.98);
                hit = wall == 1.0 ? vec2(cell.x + 0.5, hit.y) : wall == 2.0 ? vec2(hit.x, cell.y + 0.5) : hit;
                tessera_shade = mix(1.0, wall > 0.0 ? (wall == 1.0 ? 0.72 : 0.64) : 0.76 + 0.4 * height, near);
                hit *= unit;
                // On a whole face what goes over the edge goes on at the other side, as on the next block.
                return tessera_loose ? hit : whole ? mod(hit, size) : clamp(hit, vec2(0.02), size - 0.02);
            }
            #endif

            // The coordinate to read instead of uv, once the sprite there is known.
            vec2 tessera_enter(vec2 uv) {
                if (!tessera_inWorld) {
                    return uv;
                }
                vec3 area = cross(tessera_px, tessera_py);
                float square = dot(area, area);
                if (square <= 0.0) {
                    return uv;
                }
                tessera_normal = area / sqrt(square) * (dot(area, tessera_ray) > 0.0 ? -1.0 : 1.0);
                vec3 toX = cross(tessera_py, area) / square;
                vec3 toY = cross(area, tessera_px) / square;
                // How the coordinate changes along the world, in texels per block.
                vec3 along = tessera_dxTexels.x * toX + tessera_dyTexels.x * toY;
                vec3 down = tessera_dxTexels.y * toX + tessera_dyTexels.y * toY;
                vec2 size = tessera_rect.zw - tessera_rect.xy;
                vec2 at = uv * tessera_size - tessera_rect.xy;
                float wide = dot(along, along);
                float high = dot(down, down);
                vec3 way = abs(tessera_normal);
                // The face of a block, with the whole sprite over it: not an item, a mob or a slanted model.
                bool whole = abs(sqrt(wide) / size.x - 1.0) < 0.08 && abs(sqrt(high) / size.y - 1.0) < 0.08
                        && max(way.x, max(way.y, way.z)) > 0.995;
                vec4 part = texelFetch(tessera_View, ivec2(4, 0), 0);
                if (whole) {
                    vec4 base = texelFetch(tessera_View, ivec2(5, 0), 0);
                    vec3 middle = tessera_place - along * ((at.x - 0.5 * size.x) / wide) - down * ((at.y - 0.5 * size.y) / high);
                    tessera_block = (ivec3(floor(middle + part.xyz - 0.25 * tessera_normal)) + ivec3(base.xyz)) & 65535;
                    vec3 on = tessera_place + part.xyz;
                    tessera_onBlock = fract(on.xz);
                    tessera_onGround = max(abs(tessera_place.x), abs(tessera_place.z)) < 54.0 && abs(tessera_place.y) < 23.0 && tessera_normal.y > 0.995 && abs(fract(on.y + 0.5) - 0.5) < 0.004;
            #if TESSERA_VARIED
                    if ((tessera_sprite.w & BIT_VARIED) != 0u) {
                        // Laid over the world anew, the same way up on every block, as the game turns some at random.
                        tessera_loose = true;
                        vec3 to = sign(tessera_normal);
                        tessera_right = way.y > 0.5 ? vec3(1.0, 0.0, 0.0) : way.z > 0.5 ? vec3(to.z, 0.0, 0.0) : vec3(0.0, 0.0, -to.x);
                        tessera_under = way.y > 0.5 ? vec3(0.0, 0.0, to.y) : vec3(0.0, -1.0, 0.0);
                        vec3 inside = on - floor(middle + part.xyz - 0.25 * tessera_normal) - 0.5;
                        at = (vec2(dot(inside, tessera_right), dot(inside, tessera_under)) + 0.5) * size;
                        mat2 turned = mat2(dot(along, tessera_right) / wide, dot(along, tessera_under) / wide,
                                dot(down, tessera_right) / high, dot(down, tessera_under) / high) * size.x;
                        tessera_dxTexels = turned * tessera_dxTexels;
                        tessera_dyTexels = turned * tessera_dyTexels;
                        tessera_axis = turned * tessera_axis;
                        tessera_soft = clamp(abs(turned * tessera_soft), 1e-5, 1.0);
                        along = tessera_right * size.x;
                        down = tessera_under * size.y;
                    }
            #endif
                }
            #if TESSERA_RELIEF > 0
                // Its texels are as long as they are wide, or it is seen through something that is not a block.
                if ((tessera_sprite.w & BIT_RELIEF) != 0u && wide > 0.0 && high > 0.0 && wide < 4.0 * high && high < 4.0 * wide) {
            #if TESSERA_OUTLINED
                    tessera_outlined = whole && part.w > 0.0 && max(abs(tessera_place.x), abs(tessera_place.z)) < 54.0 && abs(tessera_place.y) < 23.0;
            #endif
                    tessera_right = along / size.x;
                    tessera_under = down / size.y;
                    at = tessera_carve(at, size, along, down, (tessera_sprite.x & BIT_INVERTED) != 0u, whole);
                }
            #endif
            #if TESSERA_VARIED
                if (tessera_loose) {
                    at = mod(tessera_varied(at, size.x, tessera_sprite.w, tessera_right, tessera_under), size);
                }
            #endif
                return (tessera_rect.xy + at) / tessera_size;
            }

            #if TESSERA_BLENDED
            vec3 tessera_unpacked(uint color) {
                return vec3(color & 255u, color >> 8u & 255u, color >> 16u & 255u) / 255.0;
            }

            // The colour of another block's top here, and in alpha how high it lies; 0 for none.
            vec4 tessera_other(uvec2 ground, vec2 on, float lod) {
                int cells = textureSize(tessera_Sprites, 0).x;
                int index = int(ground.x) - 1;
                uvec4 sprite = texelFetch(tessera_Sprites, ivec2(index % cells, index / cells), 0);
                vec2 size = vec2(tessera_extent(sprite));
                vec2 at = floor(on * size) + 0.5;
            #if TESSERA_VARIED
                if ((sprite.w & BIT_VARIED) != 0u) {
                    at = mod(tessera_varied(at, size.x, sprite.w, vec3(1.0, 0.0, 0.0), vec3(0.0, 0.0, 1.0)), size);
                }
            #endif
                at += vec2(sprite.xy & 32767u);
                float last = float(sprite.z >> 13u);
                float least = tessera_first;
                vec3 color = textureLod(tessera_Atlas, at / tessera_size, max(min(lod, last) - least, 0.0)).rgb;
                float mean = tessera_light(textureLod(tessera_Atlas, (vec2(sprite.xy & 32767u) + 0.5 * size) / tessera_size, last - least).rgb);
                return vec4(color * tessera_unpacked(ground.y), 0.5 + (tessera_light(color) / max(mean, 0.04) - 1.0));
            }
            #endif

            // What has been read, with all that goes over it.
            vec4 tessera_leave(vec4 color) {
            #if TESSERA_BLENDED
                vec2 grid = tessera_rect.zw - tessera_rect.xy;
                float reach = 0.4 * clamp(3.5 - tessera_lod + max(log2(grid.x / 16.0), 0.0), 0.0, 1.0);
                if (tessera_onGround && reach > 0.0) {
                    uvec2 own = tessera_ground(tessera_block);
                    if (own.x != 0u) {
                        vec2 on = (floor(tessera_onBlock * grid) + 0.5) / grid;
                        vec3 tint = max(tessera_unpacked(own.y), vec3(0.02));
                        float mean = tessera_light(tessera_level(0.5 * (tessera_rect.xy + tessera_rect.zw), vec2(0.0), tessera_last).rgb);
                        float highest = 0.5 + (tessera_light(color.rgb) / max(mean, 0.04) - 1.0);
                        for (int i = 0; i < 2; i++) {
                            ivec3 side = ivec3(0);
                            float place = i == 0 ? on.x : on.y;
                            side[i * 2] = place < 0.5 ? -1 : 1;
                            float far = (place < 0.5 ? place : 1.0 - place) / reach;
                            uvec2 ground = far < 1.0 ? tessera_ground(tessera_block + side) : uvec2(0u);
                            if (ground.x != 0u && ground.x != own.x) {
                                // Both sides ask the same: which of the two is higher, less the further it has come. So they meet at the edge.
                                vec4 other = tessera_other(ground, on, tessera_lod);
                                float height = other.a - far;
                                if (height > highest) {
                                    highest = height;
                                    color.rgb = other.rgb / tint;
                                }
                            }
                        }
                    }
                }
            #endif
                color.rgb *= tessera_shade;
                return color;
            }

            """.replace("BIT_VARIED", VARIED + "u").replace("BIT_RELIEF", RELIEF + "u").replace("BIT_INVERTED", INVERTED + "u").replace("OPEN)", GroundMap.OPEN + "u)").replace("GROUND_ACROSS", Integer.toString(GroundMap.ACROSS * GroundMap.SQUARE))
            .replace("PATCH_CELLS", TexturePatches.CELLS + ".0").replace("PATCH_WAYS", TexturePatches.WAYS + "")
            .replace("PATCH_SHIFTS", (TexturePatches.FLOATS / 4 - 2) + "");
}
