// A texel of a frame of an animated sprite, blended as the version of the game running does it.

uniform sampler2D uFrames;
uniform int uBlend; // 0: up to 1.21.1, alpha from the first frame; 1: up to 1.21.10; 2: from 1.21.11 on

flat in ivec4 vWhere;
flat in ivec4 vFrom;
flat in vec4 vHow;
flat in ivec2 vWith;

// at: in the sprite's region, padding included, which repeats its edge
ivec4 frameTexel(ivec2 at) {
    at = clamp(at - int(vHow.y), ivec2(0), ivec2(vHow.zw) - 1);
    ivec4 a = ivec4(texelFetch(uFrames, vFrom.xy + at, vWith.y) * 255.0 + 0.5);
    float share = vHow.x;
    if (share < 0.0) return a;
    ivec4 b = ivec4(texelFetch(uFrames, vFrom.zw + at, vWith.y) * 255.0 + 0.5);
    if (uBlend == 0) return ivec4(ivec3(vec3(a.xyz) * (1.0 - share) + vec3(b.xyz) * share + 0.001), a.w);
    if (uBlend == 1) return a + ivec4(floor(share * vec4(b - a) + 0.001));
    return ivec4(vec4(a) * (1.0 - share) + vec4(b) * share + 0.5);
}
