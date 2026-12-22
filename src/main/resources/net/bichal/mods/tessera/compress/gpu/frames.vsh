#version 150
// Rectangles over a target, one per instance, each drawing a frame of an animated sprite. Four texels each:
//   where: x, y, width, height in the target
//   from: x, y of the frame, and of the one to blend it with
//   how: share of the second frame, or -1 for the first alone; padding; the sprite's width and height
//   with what: blocks per row; mip level the frames are read from

uniform sampler2D uQuads;
uniform int uFirstQuad;
uniform int uFirstRow; // the row of the target the first one stands for
uniform vec2 uTarget;  // its size

flat out ivec4 vWhere;
flat out ivec4 vFrom;
flat out vec4 vHow;
flat out ivec2 vWith;

vec4 quad(int texel) {
    int at = (gl_InstanceID + uFirstQuad) * 4 + texel, wide = textureSize(uQuads, 0).x;
    return texelFetch(uQuads, ivec2(at % wide, at / wide), 0);
}

void main() {
    vWhere = ivec4(quad(0)) - ivec4(0, uFirstRow, 0, 0);
    vFrom = ivec4(quad(1));
    vHow = quad(2);
    vWith = ivec2(quad(3).xy);
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    gl_Position = vec4((vec2(vWhere.xy) + corner * vec2(vWhere.zw)) / uTarget * 2.0 - 1.0, 0.0, 1.0);
}
