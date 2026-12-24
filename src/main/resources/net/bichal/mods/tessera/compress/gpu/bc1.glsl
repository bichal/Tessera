// BC1, one 4x4 block at a time, with the cluster fit of squish and icbc: the texels are put in order along
// the block's main axis, and every way of cutting that row into four groups (three with the 3-colour
// palette) gives the best endpoints for it by least squares. Takes the block from px / ipx (0 to 255).
// punch: BC1 with one-bit alpha; texels with alpha 0 become transparent. Otherwise alpha is ignored, and
// texels may use the black of the 3-colour palette.

const int BC1_WORST = 1 << 30;
const float DARK = 32.0;

int pack565(ivec3 c) { return c.x << 11 | c.y << 5 | c.z; }
ivec3 expand565(ivec3 c) { return ivec3(c.x << 3 | c.x >> 2, c.y << 2 | c.y >> 4, c.z << 3 | c.z >> 2); }
ivec3 to565(vec3 v) {
    return clamp(ivec3(floor(v * vec3(31.0, 63.0, 31.0) / 255.0 + 0.5)), ivec3(0), ivec3(31, 63, 31));
}

// The error of a pair of endpoints, and the indices for it. three: the 3-colour palette.
int bc1Error(ivec3 a565, ivec3 b565, bool three, bool punch, out uint indices) {
    ivec3 a = expand565(a565), b = expand565(b565);
    ivec3 palette[4] = ivec3[4](a, b, three ? (a + b) / 2 : (2 * a + b) / 3, three ? ivec3(0) : (a + 2 * b) / 3);
    int colors = three && punch ? 3 : 4;
    int total = 0;
    indices = 0u;
    for (int i = 0; i < 16; i++) {
        if (punch && ipx[i].w == 0) {
            indices |= 3u << uint(2 * i);
            continue;
        }
        int best = BC1_WORST;
        uint index = 0u;
        for (int k = 0; k < colors; k++) {
            ivec3 d = palette[k] - ipx[i].xyz;
            int e = d.x * d.x + d.y * d.y + d.z * d.z;
            if (e < best) { best = e; index = uint(k); }
        }
        total += best;
        indices |= index << uint(2 * i);
    }
    return total;
}

// The order of the endpoints is what says which palette a block has.
uvec2 bc1Block(ivec3 a, ivec3 b, bool three, uint indices) {
    int ca = pack565(a), cb = pack565(b);
    if (three ? ca > cb : ca < cb) {
        int t = ca; ca = cb; cb = t;
        // 4 colours: 0 and 1 change places, and so do 2 and 3; 3 colours: only 0 and 1.
        indices = three ? indices ^ (~indices >> 1 & 0x55555555u) : indices ^ 0x55555555u;
    } else if (ca == cb && !three) {
        indices = 0u; // this palette has 3 colours, but the first is the same
    }
    return uvec2(uint(ca) | uint(cb) << 16u, indices);
}

// Tries a pair and keeps it when it is better.
void bc1Try(vec3 lo, vec3 hi, bool three, bool punch, inout int bestError, inout ivec3 bestA, inout ivec3 bestB,
            inout bool bestThree, inout uint bestIndices) {
    ivec3 a = to565(lo), b = to565(hi);
    uint indices;
    int error = bc1Error(a, b, three, punch, indices);
    if (error < bestError) {
        bestError = error; bestA = a; bestB = b; bestThree = three; bestIndices = indices;
    }
}

// The best endpoints over every way of cutting the row of colours into groups: i texels at the first endpoint,
// j - i and k - j mixed, count - k at the second (three: j - i at the middle and none after). Colours are taken
// relative to the mean: with the squares of whole ones, a float has too few digits left for the small
// differences between good fits.
void clusterFit(vec3 color[16], int count, bool three, out vec3 bestLo, out vec3 bestHi) {
    const vec3 grid = vec3(31.0, 63.0, 31.0) / 255.0;
    vec3 mean = vec3(0.0);
    for (int i = 0; i < count; i++) mean += color[i];
    mean /= float(count);
    vec3 sums[17];
    sums[0] = vec3(0.0);
    for (int i = 0; i < count; i++) sums[i + 1] = sums[i] + (color[i] - mean);
    vec3 whole = sums[count];
    // How much of the first endpoint the mixed groups have.
    float w1 = three ? 0.5 : 2.0 / 3.0, w2 = 1.0 / 3.0;
    float best = 1e30;
    bestLo = color[0];
    bestHi = color[count - 1];
    for (int i = 0; i <= count; i++) {
        for (int j = i; j <= count; j++) {
            for (int k = j; k <= (three ? j : count); k++) {
                float n1 = float(j - i), n2 = float(k - j);
                float aa = float(i) + w1 * w1 * n1 + w2 * w2 * n2;
                float bb = float(count - k) + (1.0 - w1) * (1.0 - w1) * n1 + (1.0 - w2) * (1.0 - w2) * n2;
                float ab = w1 * (1.0 - w1) * n1 + w2 * (1.0 - w2) * n2;
                float det = aa * bb - ab * ab;
                if (det < 1e-4) continue;
                vec3 ax = sums[i] + w1 * (sums[j] - sums[i]) + w2 * (sums[k] - sums[j]);
                vec3 bx = whole - ax;
                vec3 lo = clamp((ax * bb - bx * ab) / det + mean, 0.0, 255.0);
                vec3 hi = clamp((bx * aa - ax * ab) / det + mean, 0.0, 255.0);
                lo = floor(lo * grid + 0.5) / grid - mean;
                hi = floor(hi * grid + 0.5) / grid - mean;
                vec3 e = lo * lo * aa + hi * hi * bb + 2.0 * (lo * hi * ab - lo * ax - hi * bx);
                float sum = e.x + e.y + e.z;
                if (sum < best) { best = sum; bestLo = lo + mean; bestHi = hi + mean; }
            }
        }
    }
}

// effort 0: the ends of the main axis, refined; 1: cluster fit; 2: and the endpoints moved step by step
uvec2 encodeBc1(int effort, bool punch) {
    vec3 color[16];
    int count = 0;
    vec3 mean = vec3(0.0);
    ivec3 low = ivec3(255), high = ivec3(0);
    bool holes = false;
    for (int i = 0; i < 16; i++) {
        if (punch && ipx[i].w == 0) { holes = true; continue; }
        color[count++] = px[i].xyz;
        mean += px[i].xyz;
        low = min(low, ipx[i].xyz);
        high = max(high, ipx[i].xyz);
    }
    if (count == 0) return uvec2(0u, 0xffffffffu);
    mean /= float(count);

    int error = BC1_WORST;
    ivec3 a = ivec3(0), b = ivec3(0);
    bool three = holes;
    uint indices = 0u;
    if (low == high) {
        // One colour: the pair whose mixes come closest in each channel, both ends near it.
        ivec3 base = to565(mean);
        for (int kind = holes ? 1 : 0; kind < 2; kind++) {
            ivec3 bestLo = base, bestHi = base, bestE = ivec3(BC1_WORST);
            for (int i = -3; i <= 3; i++) {
                for (int j = -3; j <= 3; j++) {
                    ivec3 lo = clamp(base + i, ivec3(0), ivec3(31, 63, 31)), hi = clamp(base + j, ivec3(0), ivec3(31, 63, 31));
                    ivec3 elo = expand565(lo), ehi = expand565(hi);
                    ivec3 d = abs((kind == 1 ? (elo + ehi) / 2 : (2 * elo + ehi) / 3) - low);
                    for (int ch = 0; ch < 3; ch++) {
                        if (d[ch] < bestE[ch]) { bestE[ch] = d[ch]; bestLo[ch] = lo[ch]; bestHi[ch] = hi[ch]; }
                    }
                }
            }
            uint tried;
            int e = bc1Error(bestLo, bestHi, kind == 1, punch, tried);
            if (e < error) { error = e; a = bestLo; b = bestHi; three = kind == 1; indices = tried; }
        }
        return bc1Block(a, b, three, indices);
    }

    mat3 cov = mat3(0.0);
    for (int i = 0; i < count; i++) {
        vec3 d = color[i] - mean;
        cov += outerProduct(d, d);
    }
    // From the row of the channel that varies most: the main axis is never at right angles to it.
    vec3 axis = cov[0][0] > max(cov[1][1], cov[2][2]) ? cov[0] : cov[1][1] > cov[2][2] ? cov[1] : cov[2];
    for (int k = 0; k < 8; k++) {
        axis = cov * axis;
        axis /= max(max(abs(axis.x), abs(axis.y)), max(abs(axis.z), 1e-6));
    }
    // In order along the axis.
    float at[16];
    for (int i = 0; i < count; i++) {
        vec3 c = color[i];
        float t = dot(c, axis);
        int j = i;
        while (j > 0 && at[j - 1] > t) { at[j] = at[j - 1]; color[j] = color[j - 1]; j--; }
        at[j] = t;
        color[j] = c;
    }
    if (!holes) bc1Try(color[0], color[count - 1], false, punch, error, a, b, three, indices);
    bc1Try(color[0], color[count - 1], true, punch, error, a, b, three, indices);

    if (effort > 0) {
        vec3 lo, hi;
        if (!holes) {
            clusterFit(color, count, false, lo, hi);
            bc1Try(lo, hi, false, punch, error, a, b, three, indices);
        }
        clusterFit(color, count, true, lo, hi);
        bc1Try(lo, hi, true, punch, error, a, b, three, indices);
        if (!punch) {
            // Dark texels can have the black of the 3-colour palette, and the rest the whole line.
            int bright = 0;
            for (int i = 0; i < count; i++) {
                if (max(max(color[i].x, color[i].y), color[i].z) >= DARK) color[bright++] = color[i];
            }
            if (bright > 0 && bright < count) {
                clusterFit(color, bright, true, lo, hi);
                bc1Try(lo, hi, true, punch, error, a, b, three, indices);
            }
        }
    }
    if (effort > 1) {
        for (int pass = 0; pass < 4 && error > 0; pass++) {
            int before = error;
            for (int m = 0; m < 12; m++) {
                ivec3 move = ivec3(0);
                move[m % 3] = m % 6 < 3 ? 1 : -1;
                ivec3 ta = clamp(m < 6 ? a + move : a, ivec3(0), ivec3(31, 63, 31));
                ivec3 tb = clamp(m < 6 ? b : b + move, ivec3(0), ivec3(31, 63, 31));
                uint tried;
                int e = bc1Error(ta, tb, three, punch, tried);
                if (e < error) { error = e; a = ta; b = tb; indices = tried; }
            }
            if (error == before) break;
        }
    }
    return bc1Block(a, b, three, indices);
}
