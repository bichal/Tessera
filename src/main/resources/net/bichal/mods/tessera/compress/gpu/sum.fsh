#version 150
// Adds up 8x8 texels.

uniform sampler2D uSource;
uniform ivec2 uSize;

out vec4 fragSum;

void main() {
    ivec2 corner = ivec2(gl_FragCoord.xy) * 8;
    fragSum = vec4(0.0);
    for (int y = 0; y < 8; y++) {
        for (int x = 0; x < 8; x++) {
            ivec2 at = corner + ivec2(x, y);
            if (at.x < uSize.x && at.y < uSize.y) fragSum += texelFetch(uSource, at, 0);
        }
    }
}
