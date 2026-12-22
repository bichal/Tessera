// Draws frames as they are.

out vec4 fragColor;

void main() {
    fragColor = vec4(frameTexel(ivec2(gl_FragCoord.xy) - vWhere.xy)) / 255.0;
}
