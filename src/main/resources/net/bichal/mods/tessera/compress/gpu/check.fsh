#version 150
// How a block came out: the texture it was made from against the block, as this GPU decodes it.

uniform sampler2D uSource;
uniform sampler2D uDecoded; // the rows of blocks from uFirstRow on
uniform int uLevel;
uniform ivec2 uSize;
uniform int uFirstRow;
uniform int uExact; // 1: every channel of every texel counts, and those that are 0 must stay 0; 2: alpha counts, and colours by it
uniform int uOpaque; // the format has no alpha

out vec4 fragError; // squared error, texels it is over, texels that changed for good, blocks unlike their source

void main() {
    ivec2 corner = (ivec2(gl_FragCoord.xy) + ivec2(0, uFirstRow)) * 4;
    int error = 0, seen = 0, broken = 0;
    float weighed = 0.0;
    for (int i = 0; i < 16; i++) {
        ivec2 at = corner + ivec2(i & 3, i >> 2);
        if (at.x >= uSize.x || at.y >= uSize.y) continue;
        ivec4 a = ivec4(texelFetch(uSource, at, uLevel) * 255.0 + 0.5);
        ivec4 b = ivec4(texelFetch(uDecoded, at - ivec2(0, uFirstRow * 4), 0) * 255.0 + 0.5);
        ivec4 d = a - b;
        if (uExact == 1) {
            if (a == ivec4(0)) {
                if (b != ivec4(0)) broken++;
                continue;
            }
            error += d.x * d.x + d.y * d.y + d.z * d.z + d.w * d.w;
            seen++;
        } else if (uExact == 2) {
            if (a.w == 0 && b.w == 0) continue;
            vec4 off = vec4(vec3(d.xyz) * float(a.w) / 255.0, float(d.w));
            weighed += dot(off, off);
            seen++;
        } else {
            if (uOpaque == 0 && (a.w >= 26) != (b.w >= 26)) broken++; // the game's cutout threshold
            if (a.w == 0) continue;
            error += d.x * d.x + d.y * d.y + d.z * d.z;
            seen++;
        }
    }
    error += int(weighed + 0.5);
    fragError = vec4(float(error), float(seen), float(broken), seen > 0 && error > seen * 12000 ? 1.0 : 0.0);
}
