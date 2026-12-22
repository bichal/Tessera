// Alpha of the texels under some rectangles of a texture: only those that are what is asked for are drawn, and an
// occlusion query says whether there was any.

uniform sampler2D uFrames; // the texture; named as where the other programs with rectangles read from
uniform int uFirstRow;
uniform int uAsk; // 0: a texel that is not opaque; 1: one that is neither opaque nor empty

out vec4 fragNothing;

void main() {
    int alpha = int(texelFetch(uFrames, ivec2(gl_FragCoord.xy) + ivec2(0, uFirstRow), 0).w * 255.0 + 0.5);
    if (alpha == 255 || uAsk == 1 && alpha == 0) discard;
    fragNothing = vec4(0.0);
}
