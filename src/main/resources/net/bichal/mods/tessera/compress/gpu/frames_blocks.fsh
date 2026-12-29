// Encodes frames: the blocks of each one in a run, row after row, over the width of its rectangle.

uniform int uHidden; // as in blocks.fsh
uniform int uEffort;

out uvec4 fragBlock;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy) - vWhere.xy;
    int block = pixel.y * vWhere.z + pixel.x;
    ivec2 corner = ivec2(block % vWith.x, block / vWith.x) * 4;
    ivec4 sum = ivec4(0);
    ivec3 whole = ivec3(0);
    for (int i = 0; i < 16; i++) {
        ipx[i] = frameTexel(corner + ivec2(i & 3, i >> 2));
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
