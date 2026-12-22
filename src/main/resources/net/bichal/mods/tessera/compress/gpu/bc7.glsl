// BC7, one 4x4 block at a time. Tessera's own code; the tables are the BC7 format's.
// With block.glsl.
// Modes tried per block, the smallest RGBA error wins:
//   6  one RGBA line, 4-bit indices                              every block
//   5  RGB line + separate alpha line, 2-bit indices each       blocks with alpha below 255
//   1  two RGB subsets, 6-bit + shared p-bit, 3-bit indices     opaque blocks   } with pairs > 0: in full
//   3  two RGB subsets, 7-bit + unique p-bits, 2-bit indices    opaque blocks   } for the partitions with the
//   7  two RGBA subsets, 5-bit + unique p-bits, 2-bit indices   alpha blocks    } smallest estimated error
//   0  three RGB subsets, 4-bit + unique p-bits, 3-bit indices  opaque blocks   } with triples > 0, likewise
//   2  three RGB subsets, 5-bit, 2-bit indices                  opaque blocks   }
// Lines are fitted by PCA and refined twice by least squares; each texel takes the better of the two indices next
// to where it falls on the line. Opaque blocks always decode to alpha 255, and no texel moves across the cutout
// threshold (alpha 26, Minecraft's 0.1) while one of those indices keeps it on its side; opaque texels in mixed
// blocks are steered to stay at 255. With exactZero, texels that are 0 in every channel decode as 0.

const uint PARTITION2[64] = uint[64](
    0xccccu,0x8888u,0xeeeeu,0xecc8u,0xc880u,0xfeecu,0xfec8u,0xec80u,0xc800u,0xffecu,0xfe80u,0xe800u,0xffe8u,0xff00u,0xfff0u,0xf000u,
    0xf710u,0x008eu,0x7100u,0x08ceu,0x008cu,0x7310u,0x3100u,0x8cceu,0x088cu,0x3110u,0x6666u,0x366cu,0x17e8u,0x0ff0u,0x718eu,0x399cu,
    0xaaaau,0xf0f0u,0x5a5au,0x33ccu,0x3c3cu,0x55aau,0x9696u,0xa55au,0x73ceu,0x13c8u,0x324cu,0x3bdcu,0x6996u,0xc33cu,0x9966u,0x0660u,
    0x0272u,0x04e4u,0x4e40u,0x2720u,0xc936u,0x936cu,0x39c6u,0x639cu,0x9336u,0x9cc6u,0x817eu,0xe718u,0xccf0u,0x0fccu,0x7744u,0xee22u);
const uint ANCHOR2[64] = uint[64](
    15u,15u,15u,15u,15u,15u,15u,15u, 15u,15u,15u,15u,15u,15u,15u,15u, 15u,2u,8u,2u,2u,8u,8u,15u, 2u,8u,2u,2u,8u,8u,2u,2u,
    15u,15u,6u,8u,2u,8u,15u,15u, 2u,8u,2u,2u,2u,15u,15u,6u, 6u,2u,6u,8u,15u,15u,2u,2u, 15u,15u,15u,15u,15u,2u,2u,15u);
// Two bits per texel: which of three subsets it is in.
const uint PARTITION3[64] = uint[64](
    0xaa685050u,0x6a5a5040u,0x5a5a4200u,0x5450a0a8u,0xa5a50000u,0xa0a05050u,0x5555a0a0u,0x5a5a5050u,
    0xaa550000u,0xaa555500u,0xaaaa5500u,0x90909090u,0x94949494u,0xa4a4a4a4u,0xa9a59450u,0x2a0a4250u,
    0xa5945040u,0x0a425054u,0xa5a5a500u,0x55a0a0a0u,0xa8a85454u,0x6a6a4040u,0xa4a45000u,0x1a1a0500u,
    0x0050a4a4u,0xaaa59090u,0x14696914u,0x69691400u,0xa08585a0u,0xaa821414u,0x50a4a450u,0x6a5a0200u,
    0xa9a58000u,0x5090a0a8u,0xa8a09050u,0x24242424u,0x00aa5500u,0x24924924u,0x24499224u,0x50a50a50u,
    0x500aa550u,0xaaaa4444u,0x66660000u,0xa5a0a5a0u,0x50a050a0u,0x69286928u,0x44aaaa44u,0x66666600u,
    0xaa444444u,0x54a854a8u,0x95809580u,0x96969600u,0xa85454a8u,0x80959580u,0xaa141414u,0x96960000u,
    0xaaaa1414u,0xa05050a0u,0xa0a5a5a0u,0x96000000u,0x40804080u,0xa9a8a9a8u,0xaaaaaa44u,0x2a4a5254u);
// The texels of the second and third subsets whose index has one bit less: low and high four bits.
const uint ANCHOR3[64] = uint[64](
    243u,131u,143u,63u,248u,243u,63u,143u,248u,248u,246u,246u,246u,245u,243u,131u,
    243u,131u,248u,63u,243u,131u,246u,138u,53u,248u,104u,166u,248u,245u,175u,143u,
    248u,63u,243u,165u,166u,138u,152u,175u,111u,243u,143u,245u,63u,111u,111u,143u,
    243u,63u,245u,245u,245u,248u,245u,250u,245u,250u,248u,253u,63u,252u,243u,131u);
// p-bits, the lowest bit of an endpoint's channels
const int PB_NONE = 0;
const int PB_SHARED = 1; // one per subset
const int PB_UNIQUE = 2; // one per endpoint

// ---- one subset: fit a line, quantize it, pick the indices, refine ----

// Codes of `n` bits, p-bit included, as the 8 bits they stand for.
vec4 expand(ivec4 code, int n) {
    return vec4(code << (8 - n) | code >> (2 * n - 8));
}

// The closest codes to v whose lowest bit is p; any with p < 0.
ivec4 quantize(vec4 v, int n, int p) {
    float top = float((1 << n) - 1);
    if (p < 0) return ivec4(v * (top / 255.0) + 0.5);
    return ivec4(clamp(floor((v * (top / 255.0) - float(p)) * 0.5 + 0.5), 0.0, (top - 1.0) * 0.5)) * 2 + p;
}

float endpointError(vec4 v, vec4 got, float alpha) {
    vec4 d = got - v;
    d.w *= alpha;
    return dot(d, d) + (alpha > 0.0 && v.w > 254.5 && got.w < 255.0 ? 1000.0 : 0.0);
}

// How far the texel c is from step k of `steps` between two ends. share: how much each channel counts.
float stepError(vec4 c, vec4 share, vec4 e0, vec4 e1, float k, float steps) {
    float w = floor(k * 64.0 / steps + 0.5);
    return texelError(c, floor((e0 * (64.0 - w) + e1 * w + 32.0) / 64.0), share);
}

// where: each texel's subset, two bits each. alpha: 1 to fit it too, else 0. n: bits per channel, p-bit included.
// zeroEnd: the first endpoint is 0 in every channel, whatever the fit says. The indices, four bits each, are added
// to idx.
float fitSubset(uint where, uint set, float alpha, bool opaque, bool zeroEnd, int n, int pbits, float steps,
                out uint code0, out uint code1, inout uvec2 idx) {
    vec4 lo, hi;
    fitLine(where, set, alpha, lo, hi);
    if (zeroEnd && dot(lo, vec4(1.0)) > dot(hi, vec4(1.0))) hi = lo;

    float best = WORST;
    uvec2 bestIdx = uvec2(0u);
    code0 = 0u; code1 = 0u;
    for (int pass = 0; pass < 3; pass++) {
        if (zeroEnd) lo = vec4(0.0);
        if (opaque) { lo.w = 255.0; hi.w = 255.0; }
        ivec4 q0 = quantize(lo, n, pbits == PB_NONE ? -1 : 0), q1 = quantize(hi, n, pbits == PB_NONE ? -1 : 0);
        vec4 e0 = expand(q0, n), e1 = expand(q1, n);
        if (pbits != PB_NONE) {
            // The other p-bit, where it is closer.
            ivec4 r0 = quantize(lo, n, 1), r1 = quantize(hi, n, 1);
            vec4 f0 = expand(r0, n), f1 = expand(r1, n);
            float gain0 = endpointError(lo, e0, alpha) - endpointError(lo, f0, alpha);
            float gain1 = endpointError(hi, e1, alpha) - endpointError(hi, f1, alpha);
            if (pbits == PB_SHARED) { gain0 += gain1; gain1 = gain0; }
            if (gain0 > 0.0 && !zeroEnd) { q0 = r0; e0 = f0; }
            if (gain1 > 0.0) { q1 = r1; e1 = f1; }
        }
        vec4 along = e1 - e0;
        float error = 0.0;
        uvec2 tried = uvec2(0u);
        Squares squares = Squares(vec3(0.0), vec3(0.0), vec4(0.0), vec4(0.0));
        for (int i = 0; i < 16; i++) {
            if ((where >> uint(2 * i) & 3u) != set) continue;
            vec4 c = texelAt(i), share = shareOf(c, alpha);
            float t = dot((c - e0) * share, along) / max(dot(along * share, along), 1e-6);
            float k = floor(clamp(t, 0.0, 1.0) * steps), other = min(k + 1.0, steps);
            float e = stepError(c, share, e0, e1, k, steps), f = stepError(c, share, e0, e1, other, steps);
            if (f < e) { e = f; k = other; }
            error += e;
            uint bits = uint(k) << uint(4 * (i & 7));
            if (i < 8) tried.x |= bits; else tried.y |= bits;
            add(squares, c, share, k / steps);
        }
        if (error < best) { best = error; bestIdx = tried; code0 = pack(q0); code1 = pack(q1); }
        if (best == 0.0 || pass == 2) break;
        solve(squares, alpha, lo, hi);
    }
    idx |= bestIdx;
    return best;
}

// ---- which partitions are worth trying ----

// Every texel's subset, two bits each: 0 to 63 have two subsets, 64 to 127 three.
uint subsetsOf(uint partition_) {
    if (partition_ >= 64u) return PARTITION3[partition_ - 64u];
    return spread(PARTITION2[partition_]);
}

// Partitions `first` to `last` by how close their subsets are to lines: those with two subsets, those with three,
// and those with three that mode 0 has.
void rankPartitions(uint first, uint last, out Best pairs, out Best triples, out Best few) {
    pairs = Best(vec4(WORST), vec4(WORST), uvec4(0u), uvec4(0u));
    triples = pairs; few = pairs;
    vec4 allSum = vec4(0.0), allSquares = vec4(0.0);
    vec3 allMixed = vec3(0.0);
    for (int i = 0; i < 16; i++) {
        vec4 c = texelAt(i);
        allSum += c; allSquares += c * c; allMixed += c.xxy * c.yzz;
    }
    for (uint p = first; p < last; p++) {
        uint where = subsetsOf(p);
        // The first subset's sums are what the others leave.
        float n1 = 0.0, n2 = 0.0;
        vec4 sum1 = vec4(0.0), sum2 = vec4(0.0), squares1 = vec4(0.0), squares2 = vec4(0.0);
        vec3 mixed1 = vec3(0.0), mixed2 = vec3(0.0);
        for (int i = 0; i < 16; i++) {
            uint in_ = where >> uint(2 * i) & 3u;
            if (in_ == 0u) continue;
            vec4 c = texelAt(i);
            if (in_ == 1u) { n1 += 1.0; sum1 += c; squares1 += c * c; mixed1 += c.xxy * c.yzz; }
            else { n2 += 1.0; sum2 += c; squares2 += c * c; mixed2 += c.xxy * c.yzz; }
        }
        float score = residual(n1, sum1, squares1, mixed1) + residual(n2, sum2, squares2, mixed2)
                + residual(16.0 - n1 - n2, allSum - sum1 - sum2, allSquares - squares1 - squares2, allMixed - mixed1 - mixed2);
        if (p < 64u) pairs = insert(pairs, score, p); else triples = insert(triples, score, p);
        if (p >= 64u && p < 80u) few = insert(few, score, p);
    }
}

// ---- all of it ----

struct Kind {
    int sets, n, pbits; // n: bits per channel, p-bit included
    uint indexBits;
    float alpha;
};

Kind kindOf(int mode) {
    if (mode == 6) return Kind(1, 8, PB_UNIQUE, 4u, 1.0);
    if (mode == 5) return Kind(1, 7, PB_NONE, 2u, 0.0);
    if (mode == 1) return Kind(2, 7, PB_SHARED, 3u, 0.0);
    if (mode == 3) return Kind(2, 8, PB_UNIQUE, 2u, 0.0);
    if (mode == 7) return Kind(2, 6, PB_UNIQUE, 2u, 1.0);
    if (mode == 0) return Kind(3, 5, PB_UNIQUE, 3u, 0.0);
    return Kind(3, 5, PB_NONE, 2u, 0.0);
}

// Alpha on its own, between the smallest and the largest: the error, and two bits of index per texel.
float separateAlpha(float least, float most, out uint indices) {
    float error = 0.0;
    indices = 0u;
    for (int i = 0; i < 16; i++) {
        vec4 c = texelAt(i);
        float k = floor(clamp((c.w - least) / max(most - least, 1.0), 0.0, 1.0) * 3.0), other = min(k + 1.0, 3.0);
        vec4 only = vec4(0.0, 0.0, 0.0, 1.0);
        float e = stepError(c * only, only, only * least, only * most, k, 3.0);
        float f = stepError(c * only, only, only * least, only * most, other, 3.0);
        error += min(e, f);
        indices |= uint(f < e ? other : k) << uint(2 * i);
    }
    return error;
}

// effort: how many partitions are tried in full, 0 to 8: with two subsets, and 16 times how many with three
uvec4 encodeBc7(uint effort) {
    float least, most;
    uint zeros;
    readBlock(least, most, zeros);
    bool opaque = least == 255.0;
    int pairs = int(min(effort & 15u, 8u)), triples = opaque ? int(min(effort >> 4u, 8u)) : 0;
    int pairJobs = opaque ? 2 * pairs : pairs, jobs = 2 + pairJobs + 2 * triples;

    float bestError = WORST;
    int bestMode = 6;
    uint bestPartition = 0u, bestAlphas = 0u;
    uvec3 bestLo = uvec3(0u), bestHi = uvec3(0u);
    uvec2 bestIdx = uvec2(0u);
    Best two, three, few;
    for (int job = 0; job < jobs && bestError > 0.0; job++) {
        int mode, k = job - 2;
        uint partition_ = 0u;
        if (job == 0) {
            mode = 6;
        } else if (job == 1) {
            if (opaque) continue;
            mode = 5;
        } else {
            if (job == 2) rankPartitions(pairs > 0 ? 0u : 64u, triples > 0 ? 128u : 64u, two, three, few);
            if (k < pairJobs) {
                mode = opaque ? ((k & 1) == 0 ? 1 : 3) : 7;
                partition_ = pick(two, opaque ? k >> 1 : k);
            } else {
                k -= pairJobs;
                mode = (k & 1) == 0 ? 0 : 2;
                partition_ = mode == 0 ? pick(few, k >> 1) : pick(three, k >> 1);
            }
        }
        Kind kind = kindOf(mode);
        uint where = kind.sets == 1 ? 0u : subsetsOf(partition_), alphas = 0u;
        float error = mode == 5 ? separateAlpha(least, most, alphas) : 0.0;
        uvec3 lo = uvec3(0u), hi = uvec3(0u);
        uvec2 idx = uvec2(0u);
        for (int set = 0; set < kind.sets && error < bestError; set++) {
            uint a, b;
            error += fitSubset(where, uint(set), kind.alpha, opaque, anyIn(zeros, where, uint(set)), kind.n, kind.pbits,
                    float((1u << kind.indexBits) - 1u), a, b, idx);
            if (set == 0) { lo.x = a; hi.x = b; } else if (set == 1) { lo.y = a; hi.y = b; } else { lo.z = a; hi.z = b; }
        }
        if (error < bestError) {
            bestError = error; bestMode = mode; bestPartition = partition_; bestAlphas = alphas;
            bestLo = lo; bestHi = hi; bestIdx = idx;
        }
    }

    Kind kind = kindOf(bestMode);
    uint where = kind.sets == 1 ? 0u : subsetsOf(bestPartition), top = (1u << kind.indexBits) - 1u, which = bestPartition & 63u;
    // Each subset has a texel whose index has one bit less, so that it must be in the lower half: where it is not,
    // the subset's line is turned around.
    uvec3 anchors = uvec3(0u, kind.sets == 2 ? ANCHOR2[which] : ANCHOR3[which] & 15u, kind.sets == 3 ? ANCHOR3[which] >> 4u : 0u);
    bvec3 turn = bvec3(indexAt(bestIdx, 0u) > top >> 1u, kind.sets > 1 && indexAt(bestIdx, anchors.y) > top >> 1u,
            kind.sets > 2 && indexAt(bestIdx, anchors.z) > top >> 1u);
    uvec3 lo = uvec3(turn.x ? bestHi.x : bestLo.x, turn.y ? bestHi.y : bestLo.y, turn.z ? bestHi.z : bestLo.z);
    uvec3 hi = uvec3(turn.x ? bestLo.x : bestHi.x, turn.y ? bestLo.y : bestHi.y, turn.z ? bestLo.z : bestHi.z);
    bool turnAlpha = bestMode == 5 && (bestAlphas & 2u) != 0u;
    bits = uvec4(0u); bitAt = 0u;
    put(1u << uint(bestMode), uint(bestMode + 1));
    if (bestMode == 5) put(0u, 2u); // no channel rotation
    if (kind.sets > 1) put(which, bestMode == 0 ? 4u : 6u);
    uint pbit = kind.pbits == PB_NONE ? 0u : 1u, size = uint(kind.n) - pbit, keep = (1u << size) - 1u;
    for (uint ch = 0u; ch < (kind.alpha > 0.0 ? 4u : 3u); ch++) {
        for (int set = 0; set < kind.sets; set++) {
            uint a = set == 0 ? lo.x : (set == 1 ? lo.y : lo.z), b = set == 0 ? hi.x : (set == 1 ? hi.y : hi.z);
            put(a >> (8u * ch + pbit) & keep | (b >> (8u * ch + pbit) & keep) << size, 2u * size);
        }
    }
    if (bestMode == 5) put(uint(turnAlpha ? most : least) | uint(turnAlpha ? least : most) << 8u, 16u);
    for (int set = 0; set < kind.sets && pbit == 1u; set++) {
        uint a = set == 0 ? lo.x : (set == 1 ? lo.y : lo.z), b = set == 0 ? hi.x : (set == 1 ? hi.y : hi.z);
        put(kind.pbits == PB_SHARED ? a & 1u : (a & 1u) | (b & 1u) << 1u, kind.pbits == PB_SHARED ? 1u : 2u);
    }
    for (uint i = 0u; i < 16u; i++) {
        uint in_ = where >> (2u * i) & 3u, index = indexAt(bestIdx, i);
        if (in_ == 0u ? turn.x : (in_ == 1u ? turn.y : turn.z)) index = top - index;
        bool anchor = i == 0u || kind.sets > 1 && i == anchors.y || kind.sets > 2 && i == anchors.z;
        put(index, anchor ? kind.indexBits - 1u : kind.indexBits);
    }
    if (bestMode == 5) {
        uint indices = turnAlpha ? ~bestAlphas : bestAlphas;
        put(indices & 1u, 1u);
        put(indices >> 2u & 32767u, 15u);
        put(indices >> 17u, 15u);
    }
    return bits;
}
