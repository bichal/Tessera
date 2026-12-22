// Encodes one mip level of a texture: each fragment is a 4x4 block, its colour the block's bytes.

uniform sampler2D uSource;
uniform int uLevel;
uniform ivec2 uSize;     // of the level, in texels
uniform int uFirstRow;   // the row of blocks the first row of fragments stands for
uniform int uHidden;     // texels with alpha 0: 0 as they are, 1 take their block's visible colour (or, without one, its mean), 2 those that are 0 stay 0
uniform int uEffort;

out uvec4 fragBlock;

void main() {
    ivec2 corner = (ivec2(gl_FragCoord.xy) + ivec2(0, uFirstRow)) * 4;
    ivec4 sum = ivec4(0);
    ivec3 whole = ivec3(0);
    for (int i = 0; i < 16; i++) {
        ivec2 at = min(corner + ivec2(i & 3, i >> 2), uSize - 1); // a block over the edge repeats the last texels
        ipx[i] = ivec4(texelFetch(uSource, at, uLevel) * 255.0 + 0.5);
        whole += ipx[i].xyz;
        if (ipx[i].w != 0) sum += ivec4(ipx[i].xyz, 1);
    }
    for (int i = 0; i < 16; i++) {
        if (uHidden == 1 && ipx[i].w == 0) ipx[i] = sum.w > 0 ? ivec4(sum.xyz / sum.w, 0) : ivec4(whole / 16, 0);
        px[i] = vec4(ipx[i]);
    }
    exactZero = uHidden == 2;
    fragBlock = encodeBlock(uEffort);
}
