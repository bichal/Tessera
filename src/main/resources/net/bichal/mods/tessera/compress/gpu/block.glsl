// What the BC7 and ASTC encoders share. They take a 4x4 block from ipx (RGBA, 0 to 255) and need GLSL 1.50 and
// nothing else, so they run in a fragment shader on any GPU the game runs on, and in a compute shader.
//
// They are written for how GPUs work. Texels, indices and endpoints are packed in a few integers, as arrays that are
// read at an index only known at run time leave the registers for memory, tens of times slower. And each has one loop
// over everything it tries, with one call to the function that fits a line: compilers put a copy of a function
// wherever it is called and unroll what they can, and a driver took a minute for a version with four calls.

const float CUTOUT = 26.0;
const float CROSS_PENALTY = 1048576.0;
// An opaque texel that comes back below 255 shows on translucent render types; worth some colour error.
const float OPAQUE_PENALTY = 256.0;
const float ZERO_PENALTY = 4194304.0;
const float WORST = 1e30;
// What the colour of a texel with alpha 0 counts for, next to one that can be seen. Not nothing: filtering mixes
// it into the edges of what can.
const float HIDDEN_SHARE = 0.125;

bool exactZero = false; // texels that are 0 in every channel have to decode as 0

uint texels[16]; // RGBA8

vec4 texelAt(int i) {
    uint t = texels[i];
    return vec4(float(t & 255u), float(t >> 8u & 255u), float(t >> 16u & 255u), float(t >> 24u));
}

// Sixteen bits with a 0 before each: which of two subsets each texel is in, two bits each.
uint spread(uint x) {
    x = (x | x << 8u) & 0x00ff00ffu;
    x = (x | x << 4u) & 0x0f0f0f0fu;
    x = (x | x << 2u) & 0x33333333u;
    return (x | x << 1u) & 0x55555555u;
}

// How much each channel of a texel counts. alpha: 1 when its alpha does, else 0.
vec4 shareOf(vec4 c, float alpha) {
    return vec4(vec3(c.w == 0.0 && !exactZero ? HIDDEN_SHARE : 1.0), alpha);
}

// How far a texel is from what it decodes to.
float texelError(vec4 c, vec4 got, vec4 share) {
    vec4 d = got - c;
    float e = dot(d * d, share);
    if (share.w > 0.0) {
        if ((got.w >= CUTOUT) != (c.w >= CUTOUT)) e += CROSS_PENALTY;
        if (c.w == 255.0 && got.w < 255.0) e += OPAQUE_PENALTY;
    }
    if (exactZero && c == vec4(0.0) && dot(got, vec4(1.0, 1.0, 1.0, share.w)) > 0.0) e += ZERO_PENALTY;
    return e;
}

// The line closest to the texels of a subset, from the first of them along it to the last.
// where: each texel's subset, two bits each.
void fitLine(uint where, uint set, float alpha, out vec4 lo, out vec4 hi) {
    vec4 sum = vec4(0.0), total = vec4(1e-6);
    for (int i = 0; i < 16; i++) {
        if ((where >> uint(2 * i) & 3u) != set) continue;
        vec4 c = texelAt(i), share = shareOf(c, alpha);
        sum += c * share;
        total += share;
    }
    vec4 mean = sum / total;
    mat4 cov = mat4(0.0);
    for (int i = 0; i < 16; i++) {
        if ((where >> uint(2 * i) & 3u) != set) continue;
        vec4 c = texelAt(i), d = (c - mean) * shareOf(c, alpha);
        cov += outerProduct(d, d);
    }
    // From the row of the channel that varies most: the main axis is never at right angles to it.
    vec4 axis = max(cov[0][0], cov[1][1]) > max(cov[2][2], cov[3][3]) ? (cov[0][0] > cov[1][1] ? cov[0] : cov[1])
            : (cov[2][2] > cov[3][3] ? cov[2] : cov[3]);
    axis = cov * axis; axis /= max(length(axis), 1e-9);
    axis = cov * axis; axis /= max(length(axis), 1e-9);
    axis = cov * axis; axis /= max(length(axis), 1e-9);
    axis = cov * axis; axis /= max(length(axis), 1e-9);
    vec2 reach = vec2(0.0);
    for (int i = 0; i < 16; i++) {
        if ((where >> uint(2 * i) & 3u) != set) continue;
        vec4 c = texelAt(i);
        float t = dot((c - mean) * shareOf(c, alpha), axis);
        reach = vec2(min(reach.x, t), max(reach.y, t));
    }
    lo = clamp(mean + axis * reach.x, 0.0, 255.0);
    hi = clamp(mean + axis * reach.y, 0.0, 255.0);
}

// The sums for the ends of a line that suit the indices chosen best.
struct Squares {
    vec3 color, plain; // of v*v, v*w and w*w, w being how far along the line a texel is and v the rest: for colour and for alpha
    vec4 x0, x1;
};

void add(inout Squares s, vec4 c, vec4 share, float w) {
    float v = 1.0 - w;
    vec3 products = vec3(v * v, v * w, w * w);
    s.color += products * share.x;
    s.plain += products;
    s.x0 += v * share * c; s.x1 += w * share * c;
}

// An end stays where the indices do not determine it.
void solve(Squares s, float alpha, inout vec4 lo, inout vec4 hi) {
    float det = s.color.x * s.color.z - s.color.y * s.color.y;
    if (abs(det) > 1e-3) {
        lo.xyz = clamp((s.color.z * s.x0.xyz - s.color.y * s.x1.xyz) / det, 0.0, 255.0);
        hi.xyz = clamp((s.color.x * s.x1.xyz - s.color.y * s.x0.xyz) / det, 0.0, 255.0);
    }
    det = s.plain.x * s.plain.z - s.plain.y * s.plain.y;
    if (alpha > 0.0 && abs(det) > 1e-3) {
        lo.w = clamp((s.plain.z * s.x0.w - s.plain.y * s.x1.w) / det, 0.0, 255.0);
        hi.w = clamp((s.plain.x * s.x1.w - s.plain.y * s.x0.w) / det, 0.0, 255.0);
    }
}

uint pack(ivec4 code) { return uint(code.x | code.y << 8 | code.z << 16) | uint(code.w) << 24u; }

// Packs the block, and says how far its alpha goes and which texels have to stay 0, one in two bits each.
void readBlock(out float least, out float most, out uint zeros) {
    least = 255.0; most = 0.0; zeros = 0u;
    for (int i = 0; i < 16; i++) {
        texels[i] = pack(ipx[i]);
        least = min(least, float(ipx[i].w)); most = max(most, float(ipx[i].w));
        if (exactZero && ipx[i] == ivec4(0)) zeros |= 1u << uint(2 * i);
    }
}

// Whether any of those texels is in this subset.
bool anyIn(uint which, uint where, uint set) {
    uint same = ~(where ^ set * 0x55555555u);
    return (same & same >> 1u & which) != 0u;
}

// ---- which ways of cutting the block in subsets are worth trying ----

// What is left of a subset's variance once its main axis is taken out, from its sums: count, texels, and
// the products of their channels (xx, yy, zz, ww and xy, xz, yz; alpha's cross products are left out).
float residual(float n, vec4 sum, vec4 squares, vec3 mixed) {
    if (n < 2.0) return 0.0;
    vec4 mean = sum / n;
    vec4 variance = max(squares - sum * mean, 0.0);
    vec3 covary = mixed - vec3(sum.x * mean.y, sum.x * mean.z, sum.y * mean.z);
    mat3 cov = mat3(variance.x, covary.x, covary.y, covary.x, variance.y, covary.z, covary.y, covary.z, variance.z);
    vec3 axis = variance.x > max(variance.y, variance.z) ? cov[0] : variance.y > variance.z ? cov[1] : cov[2]; // as above
    axis = cov * axis; axis /= max(max(abs(axis.x), abs(axis.y)), max(abs(axis.z), 1e-6));
    axis = cov * axis; axis /= max(max(abs(axis.x), abs(axis.y)), max(abs(axis.z), 1e-6));
    axis = cov * axis;
    float len = dot(axis, axis);
    float along = len > 1e-9 ? dot(axis, cov * axis) / len : 0.0;
    return max(variance.x + variance.y + variance.z - along, 0.0) + variance.w;
}

// Eight scores in order, the best first, and whose they are. Each step either keeps its own, takes the one before
// it, or takes the new one.
struct Best {
    vec4 score, more;
    uvec4 who, others;
};

Best insert(Best b, float score, uint who) {
    bvec4 before = lessThan(vec4(score), b.score), rest = lessThan(vec4(score), b.more);
    Best r;
    r.score = vec4(before.x ? score : b.score.x, before.x ? b.score.x : (before.y ? score : b.score.y),
            before.y ? b.score.y : (before.z ? score : b.score.z), before.z ? b.score.z : (before.w ? score : b.score.w));
    r.who = uvec4(before.x ? who : b.who.x, before.x ? b.who.x : (before.y ? who : b.who.y),
            before.y ? b.who.y : (before.z ? who : b.who.z), before.z ? b.who.z : (before.w ? who : b.who.w));
    r.more = vec4(before.w ? b.score.w : (rest.x ? score : b.more.x), rest.x ? b.more.x : (rest.y ? score : b.more.y),
            rest.y ? b.more.y : (rest.z ? score : b.more.z), rest.z ? b.more.z : (rest.w ? score : b.more.w));
    r.others = uvec4(before.w ? b.who.w : (rest.x ? who : b.others.x), rest.x ? b.others.x : (rest.y ? who : b.others.y),
            rest.y ? b.others.y : (rest.z ? who : b.others.z), rest.z ? b.others.z : (rest.w ? who : b.others.w));
    return r;
}

uint pick(Best b, int k) {
    uvec4 half_ = k < 4 ? b.who : b.others;
    k &= 3;
    return k == 0 ? half_.x : (k == 1 ? half_.y : (k == 2 ? half_.z : half_.w));
}

// ---- the block's bits ----

uvec4 bits;
uint bitAt;

void put(uint value, uint count) {
    uint word = bitAt >> 5u, shift = bitAt & 31u;
    uint low = value << shift, high = shift + count > 32u ? value >> (32u - shift) : 0u;
    if (word == 0u) { bits.x |= low; bits.y |= high; }
    else if (word == 1u) { bits.y |= low; bits.z |= high; }
    else if (word == 2u) { bits.z |= low; bits.w |= high; }
    else bits.w |= low;
    bitAt += count;
}

// Indices are four bits each, whatever they need.
uint indexAt(uvec2 idx, uint i) { return (i < 8u ? idx.x : idx.y) >> (4u * (i & 7u)) & 15u; }
