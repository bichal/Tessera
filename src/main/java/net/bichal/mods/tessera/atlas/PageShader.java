//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import java.util.regex.Pattern;

/** Preserve normalized UVs. Only the writable page's reserved dimensions select the array. */
public final class PageShader {
    private PageShader() {}

    private static final Pattern SAMPLE = Pattern.compile(
            "\\b(texture|texture2D|textureLod|texture2DLod|textureGrad|textureSize|texelFetch)\\s*\\(\\s*"
            + "(Sampler0|u_BlockTex|gbufferModelViewTexture|gtexture|tex|texture|flw_diffuseTex|iris_texture)\\s*,");
    private static final Pattern LEADING = Pattern.compile("(?:[ \\t]*(?:#extension[^\\n]*|//[^\\n]*)?\\r?\\n)*");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version[^\\n]*\\n");

    public static String rewrite(String source) {
        if (source.contains("tesseraPages") || !source.contains("sampler2D")) {
            return source;
        }
        var version = VERSION.matcher(source);
        if (!version.find()) {
            return source;
        }
        var declared = new java.util.HashSet<String>();
        var uniforms = Pattern.compile("\\bsampler2D\\s+(\\w+)").matcher(source);
        while (uniforms.find()) {
            declared.add(uniforms.group(1));
        }
        var calls = SAMPLE.matcher(source);
        String result = calls.replaceAll(match -> !declared.contains(match.group(2)) ? match.group()
                : "tp_" + match.group(1).replace("2D", "")
                + "(" + match.group(2) + ",");
        if (result.equals(source)) {
            return source;
        }
        String header = """
                #extension GL_ARB_shading_language_420pack : require
                layout(binding = UNIT) uniform sampler2DArray tesseraPages;
                const int tp_side = SIDE;
                bool tp_active(sampler2D s) { return textureSize(s,0)==ivec2(tp_side,tp_side-16); }
                ivec2 tp_grid() {
                    int layers = textureSize(tesseraPages,0).z;
                    int cols = int(ceil(sqrt(float(layers+1))));
                    return ivec2(cols, layers/cols+1);
                }
                vec3 tp_coords(vec2 uv) {
                    ivec2 grid = tp_grid();
                    vec2 q = uv*vec2(grid);
                    vec2 cell = clamp(floor(q),vec2(0),vec2(grid-1));
                    return vec3(q-cell,cell.y*float(grid.x)+cell.x-1.0);
                }
                vec2 tp_live(vec2 p) { return p*vec2(1.0,float(tp_side)/float(tp_side-16)); }
                vec4 tp_texture(sampler2D s, vec2 uv) {
                    if (!tp_active(s)) return texture(s,uv);
                    vec3 p = tp_coords(uv);
                    if (p.z<0.0) return texture(s,tp_live(p.xy));
                    return texture(tesseraPages,p);
                }
                vec4 tp_textureLod(sampler2D s, vec2 uv, float lod) {
                    if (!tp_active(s)) return textureLod(s,uv,lod);
                    vec3 p = tp_coords(uv);
                    if (p.z<0.0) return textureLod(s,tp_live(p.xy),lod);
                    return textureLod(tesseraPages,p,lod);
                }
                vec4 tp_textureGrad(sampler2D s, vec2 uv, vec2 dx, vec2 dy) {
                    if (!tp_active(s)) return textureGrad(s,uv,dx,dy);
                    vec3 p = tp_coords(uv);
                    dx *= vec2(tp_grid());
                    dy *= vec2(tp_grid());
                    if (p.z<0.0) return textureGrad(s,tp_live(p.xy),tp_live(dx),tp_live(dy));
                    return textureGrad(tesseraPages,p,dx,dy);
                }
                ivec2 tp_textureSize(sampler2D s, int lod) {
                    if (!tp_active(s)) return textureSize(s,lod);
                    return (tp_grid()*tp_side)>>lod;
                }
                vec4 tp_texelFetch(sampler2D s, ivec2 pos, int lod) {
                    if (!tp_active(s)) return texelFetch(s,pos,lod);
                    int side = tp_side>>lod;
                    ivec2 tile = pos/side;
                    int layer = tile.y*tp_grid().x+tile.x-1;
                    if (layer<0) return texelFetch(s,pos,lod);
                    return texelFetch(tesseraPages,ivec3(pos%side,layer),lod);
                }
                """;
        if (source.matches("(?s).*\\btexture(2D)?\\s*\\(\\s*(u_BlockTex|Sampler0|gtexture|tex|texture|flw_diffuseTex|gbufferModelViewTexture|iris_texture)"
                + "\\s*,[^;]*,[^;]*\\).*") && !source.contains("gl_Position")) {
            header += """
                    vec4 tp_texture(sampler2D s, vec2 uv, float bias) {
                        if (!tp_active(s)) return texture(s,uv,bias);
                        vec3 p = tp_coords(uv);
                        if (p.z<0.0) return texture(s,tp_live(p.xy),bias);
                        return texture(tesseraPages,p,bias);
                    }
                    """;
        }
        // After the extensions that open the shader; one further down may be inside a condition.
        var opening = LEADING.matcher(result).region(version.end(), result.length());
        int insertion = opening.lookingAt() ? opening.end() : version.end();
        return result.substring(0, insertion)
                + header.replace("UNIT", "" + PagedBlocks.UNIT).replace("SIDE", "" + PagedBlocks.SIDE)
                + result.substring(insertion);
    }
}
//?}
