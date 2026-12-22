// ASTC 4x4, one block at a time, for the GPUs without BC7: Apple's and other ARM ones. Tessera's own code; the
// tables come from the format's formulas. With block.glsl.
// Kinds of block tried, the smallest error wins:
//   opaque blocks: an RGB line, 192 levels per endpoint channel, 16 weights; or two RGB lines, each for its part
//   of the block, 40 levels, 4 weights
//   the others: an RGBA line, 192 levels, 8 weights; an RGB line and alpha apart, 48 levels, 4 weights each; or two
//   RGBA lines, each for its part of the block, 16 levels, 4 weights
// Texels do not cross the cutout threshold while one of the two weights next to where they fall on the line keeps
// them on their side, and with exactZero those that are 0 in every channel decode as 0.

// Five base-3 digits as eight bits, four entries to a uint.
const uint TRITS[61] = uint[61](
    0x04020100u,0x09080605u,0x1211100au,0x18161514u,0x07031a19u,0x1b17130bu,0x200e0d0cu,0x25242221u,
    0x2a292826u,0x34323130u,0x39383635u,0x2b27233au,0x2c3b3733u,0x41402e2du,0x46454442u,0x504a4948u,
    0x55545251u,0x5a595856u,0x534b4743u,0x4d4c5b57u,0x8281804eu,0x88868584u,0x91908a89u,0x96959492u,
    0x839a9998u,0x97938b87u,0x8e8d8c9bu,0xa4a2a1a0u,0xa9a8a6a5u,0xb2b1b0aau,0xb8b6b5b4u,0xa7a3bab9u,
    0xbbb7b3abu,0xc0aeadacu,0xc5c4c2c1u,0xcac9c8c6u,0xd4d2d1d0u,0xd9d8d6d5u,0xcbc7c3dau,0xccdbd7d3u,
    0x6160cecdu,0x66656462u,0x706a6968u,0x75747271u,0x7a797876u,0x736b6763u,0x6d6c7b77u,0xe2e1e06eu,
    0xe8e6e5e4u,0xf1f0eae9u,0xf6f5f4f2u,0xe3faf9f8u,0xf7f3ebe7u,0xeeedecfbu,0x3c1e1d1cu,0x5d5c3e3du,
    0x9e9d9c5eu,0xdcbebdbcu,0x3f1fdeddu,0xdfbf9f5fu,0x007e7d7cu);
// Three base-5 digits as seven bits, four entries to a uint.
const uint QUINTS[32] = uint[32](
    0x03020100u,0x0a090804u,0x11100c0bu,0x18141312u,0x1c1b1a19u,0x1d150d05u,0x22212006u,0x29282423u,
    0x302c2b2au,0x34333231u,0x3b3a3938u,0x352d253cu,0x41400e3du,0x48444342u,0x4c4b4a49u,0x53525150u,
    0x5a595854u,0x4d455c5bu,0x60165d55u,0x64636261u,0x6b6a6968u,0x7271706cu,0x79787473u,0x657c7b7au,
    0x1e7d756du,0x47466766u,0x4e6f6e26u,0x77762e4fu,0x7e365756u,0x3e5f5e7fu,0x3f372f27u,0x00000007u);
// The endpoint code for each 8-bit value: the base-3 (or base-5) digit above its six, four or three bits.
const uint QUANT_192[64] = uint[64](
    0x80804000u,0x82824202u,0x84844404u,0x86864606u,0x88884808u,0x8a8a4a0au,0x8c8c4c0cu,0x8e8e4e0eu,
    0x90905010u,0x92925212u,0x94945414u,0x96965616u,0x98985818u,0x9a9a5a1au,0x9c9c5c1cu,0x9e9e5e1eu,
    0xa0a06020u,0xa2a26222u,0xa4a46424u,0xa6a66626u,0xa8a86828u,0xaaaa6a2au,0xacac6c2cu,0xaeae6e2eu,
    0xb0b07030u,0xb2b27232u,0xb4b47434u,0xb6b67636u,0xb8b87838u,0xbaba7a3au,0xbcbc7c3cu,0xbebe7e3eu,
    0x3f7fbfbfu,0x3d7dbd3fu,0x3b7bbb3du,0x3979b93bu,0x3777b739u,0x3575b537u,0x3373b335u,0x3171b133u,
    0x2f6faf31u,0x2d6dad2fu,0x2b6bab2du,0x2969a92bu,0x2767a729u,0x2565a527u,0x2363a325u,0x2161a123u,
    0x1f5f9f21u,0x1d5d9d1fu,0x1b5b9b1du,0x1959991bu,0x17579719u,0x15559517u,0x13539315u,0x11519113u,
    0x0f4f8f11u,0x0d4d8d0fu,0x0b4b8b0du,0x0949890bu,0x07478709u,0x05458507u,0x03438305u,0x01418103u);
const uint QUANT_48[64] = uint[64](
    0x40000000u,0x40404040u,0x80808040u,0x02028080u,0x42020202u,0x42424242u,0x82828242u,0x04048282u,
    0x04040404u,0x44444444u,0x84848444u,0x06068484u,0x06060606u,0x46464646u,0x86868646u,0x08868686u,
    0x08080808u,0x48484848u,0x88884848u,0x0a888888u,0x0a0a0a0au,0x4a4a4a4au,0x8a8a4a4au,0x0c8a8a8au,
    0x0c0c0c0cu,0x4c4c4c0cu,0x8c8c4c4cu,0x0e8c8c8cu,0x0e0e0e0eu,0x4e4e4e0eu,0x8e8e4e4eu,0x8e8e8e8eu,
    0x8f8f8f8fu,0x4f4f8f8fu,0x4f4f4f4fu,0x0f0f0f0fu,0x8d8d8d0fu,0x4d4d8d8du,0x4d4d4d4du,0x0d0d0d0du,
    0x8b8b8b0du,0x4b8b8b8bu,0x4b4b4b4bu,0x0b0b0b0bu,0x8989890bu,0x49898989u,0x49494949u,0x09090909u,
    0x87870909u,0x47878787u,0x47474747u,0x07070747u,0x85850707u,0x45858585u,0x45454545u,0x05050545u,
    0x83830505u,0x83838383u,0x43434343u,0x03030343u,0x81810303u,0x81818181u,0x41414141u,0x01010141u);

const uint QUANT_40[64] = uint[64](
    0x00000000u,0x08080808u,0x10100808u,0x10101010u,0x18181810u,0x20181818u,0x20202020u,0x02022020u,
    0x02020202u,0x0a0a0a0au,0x120a0a0au,0x12121212u,0x1a1a1a12u,0x1a1a1a1au,0x22222222u,0x04042222u,
    0x04040404u,0x0c0c0c04u,0x140c0c0cu,0x14141414u,0x1c1c1414u,0x1c1c1c1cu,0x24242424u,0x06242424u,
    0x06060606u,0x0e0e0e06u,0x0e0e0e0eu,0x16161616u,0x1e1e1616u,0x1e1e1e1eu,0x2626261eu,0x26262626u,
    0x27272727u,0x27272727u,0x1f1f1f1fu,0x17171f1fu,0x17171717u,0x0f0f0f17u,0x070f0f0fu,0x07070707u,
    0x25250707u,0x25252525u,0x1d1d1d1du,0x151d1d1du,0x15151515u,0x0d0d0d15u,0x0d0d0d0du,0x05050505u,
    0x23230505u,0x23232323u,0x1b1b1b23u,0x131b1b1bu,0x13131313u,0x0b0b1313u,0x0b0b0b0bu,0x03030303u,
    0x21030303u,0x21212121u,0x19191921u,0x19191919u,0x11111111u,0x09091111u,0x09090909u,0x01010109u);
// Ways of cutting a block in two: which texels the second part has, and above that the number the format has for
// it. Those closest to BC7's 64; 30 are the same.
const uint SHAPES[64] = uint[64](
    0x001cccccu,0x00148888u,0x00101111u,0x001decc8u,0x005b377fu,0x0009feecu,0x006b0137u,0x0048137fu,
    0x0095c800u,0x00cc0013u,0x0032fe80u,0x007217ffu,0x01f00017u,0x001100ffu,0x004efff0u,0x00270fffu,
    0x03e100efu,0x00fcff71u,0x033c8effu,0x002b08ceu,0x009c008cu,0x00747310u,0x00d2ceffu,0x01dc7331u,
    0x0111088cu,0x02acceefu,0x01676666u,0x009fcd93u,0x0031e813u,0x00f6f00fu,0x0125708eu,0x00634666u,
    0x00c35555u,0x02b60f0fu,0x03c6ed81u,0x000ec933u,0x03aac3f1u,0x0223a245u,0x0382e868u,0x02c9dbb7u,
    0x01558811u,0x00ae1348u,0x0149cdfbu,0x02da3ffcu,0x032b4892u,0x012e3c03u,0x02d76489u,0x00900240u,
    0x01460070u,0x004c00ecu,0x01a20ec0u,0x028fdddfu,0x020c36c9u,0x03be836cu,0x02d4c4f9u,0x00739ceeu,
    0x01d7ecc9u,0x01deccc6u,0x00177ec1u,0x00cf00f7u,0x0242310fu,0x03c40fc8u,0x0019888bu,0x00e711fdu);


// Levels per endpoint channel
const int L48 = 0, L192 = 1, L40 = 2, L16 = 3;

uint codeOf(float value, int levels) {
    uint v = uint(value + 0.5);
    if (levels == L16) return (v + 8u) / 17u;
    uint four = levels == L192 ? QUANT_192[v >> 2u] : (levels == L48 ? QUANT_48[v >> 2u] : QUANT_40[v >> 2u]);
    return four >> (8u * (v & 3u)) & 255u;
}

ivec4 codesOf(vec4 v, int levels) {
    return ivec4(uvec4(codeOf(v.x, levels), codeOf(v.y, levels), codeOf(v.z, levels), codeOf(v.w, levels)));
}

// The values that codes decode to.
vec4 valuesOf(ivec4 code, int levels) {
    if (levels == L16) return vec4(code * 17);
    ivec4 digit, b, a = -(code & 1);
    int scale;
    if (levels == L192) {
        digit = code >> 6; scale = 5; b = (code >> 1 & 31) << 4 | (code >> 5 & 1);
    } else if (levels == L48) {
        digit = code >> 6; scale = 22; b = (code >> 1 & 7) << 6 | (code >> 1 & 7);
    } else {
        digit = code >> 3; scale = 26; b = (code >> 1 & 3) << 7 | (code >> 1 & 3) << 1 | (code >> 2 & 1);
    }
    ivec4 t = (digit * scale + b) ^ (a & 511);
    return vec4((a & 128) | t >> 2);
}

// How far the texel c is from weight k of steps + 1 between two ends.
float stepError(vec4 c, vec4 share, vec4 e0, vec4 e1, float k, float steps) {
    float w = steps == 15.0 ? k * 4.0 + floor(k * 0.25) : (steps == 7.0 ? k * 9.0 : k * 21.0);
    if (w > 32.0) w += 1.0;
    vec4 got = floor(floor((e0 * 257.0 * (64.0 - w) + e1 * 257.0 * w + 32.0) / 64.0) / 256.0);
    return texelError(c, got, share);
}

// where: each texel's part of the block, two bits each. alpha: 1 to fit it too, else 0. zeroEnd: the first endpoint
// is 0 in every channel, whatever the fit says. The weights, four bits each, are added to idx.
float fitPart(uint where, uint set, float alpha, bool zeroEnd, int levels, float steps, out uint code0, out uint code1,
              inout uvec2 idx) {
    vec4 lo, hi;
    fitLine(where, set, alpha, lo, hi);
    if (zeroEnd && dot(lo, vec4(1.0)) > dot(hi, vec4(1.0))) hi = lo;
    float best = WORST;
    uvec2 bestIdx = uvec2(0u);
    code0 = 0u; code1 = 0u;
    for (int pass = 0; pass < 3; pass++) {
        if (zeroEnd) lo = vec4(0.0);
        ivec4 q0 = codesOf(lo, levels), q1 = codesOf(hi, levels);
        vec4 e0 = valuesOf(q0, levels), e1 = valuesOf(q1, levels), along = e1 - e0;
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
            uint bits_ = uint(k) << uint(4 * (i & 7));
            if (i < 8) tried.x |= bits_; else tried.y |= bits_;
            add(squares, c, share, k / steps);
        }
        if (error < best) { best = error; bestIdx = tried; code0 = pack(q0); code1 = pack(q1); }
        if (best == 0.0 || pass == 2) break;
        solve(squares, alpha, lo, hi);
    }
    idx |= bestIdx;
    return best;
}

// The shapes whose two parts are closest to lines.
Best rankShapes() {
    Best best = Best(vec4(WORST), vec4(WORST), uvec4(0u), uvec4(0u));
    vec4 allSum = vec4(0.0), allSquares = vec4(0.0);
    vec3 allMixed = vec3(0.0);
    for (int i = 0; i < 16; i++) {
        vec4 c = texelAt(i);
        allSum += c; allSquares += c * c; allMixed += c.xxy * c.yzz;
    }
    for (int k = 0; k < 64; k++) {
        uint shape = SHAPES[k];
        float n = 0.0;
        vec4 sum = vec4(0.0), squares = vec4(0.0);
        vec3 mixed = vec3(0.0);
        for (int i = 0; i < 16; i++) {
            if ((shape >> uint(i) & 1u) == 0u) continue;
            vec4 c = texelAt(i);
            n += 1.0; sum += c; squares += c * c; mixed += c.xxy * c.yzz;
        }
        best = insert(best, residual(n, sum, squares, mixed)
                + residual(16.0 - n, allSum - sum, allSquares - squares, allMixed - mixed), shape);
    }
    return best;
}

// Alpha on its own, 48 levels and four weights; the ends in the top byte of lo and hi, the weights two bits each.
float separateAlpha(float least, float most, out uint lo, out uint hi, out uint weights) {
    uint a = codeOf(least, L48), b = codeOf(most, L48);
    vec4 only = vec4(0.0, 0.0, 0.0, 1.0);
    vec4 e0 = only * valuesOf(ivec4(int(a)), L48), e1 = only * valuesOf(ivec4(int(b)), L48);
    float error = 0.0;
    weights = 0u;
    for (int i = 0; i < 16; i++) {
        vec4 c = texelAt(i) * only;
        float k = floor(clamp((c.w - e0.w) / max(e1.w - e0.w, 1.0), 0.0, 1.0) * 3.0), other = min(k + 1.0, 3.0);
        float e = stepError(c, only, e0, e1, k, 3.0), f = stepError(c, only, e0, e1, other, 3.0);
        error += min(e, f);
        weights |= uint(f < e ? other : k) << uint(2 * i);
    }
    lo = a << 24u; hi = b << 24u;
    return error;
}

uint reversed(uint v) {
    v = (v >> 1u & 0x55555555u) | (v & 0x55555555u) << 1u;
    v = (v >> 2u & 0x33333333u) | (v & 0x33333333u) << 2u;
    v = (v >> 4u & 0x0f0f0f0fu) | (v & 0x0f0f0f0fu) << 4u;
    v = (v >> 8u & 0x00ff00ffu) | (v & 0x00ff00ffu) << 8u;
    return v >> 16u | v << 16u;
}

// The k-th endpoint code of a block: a channel's two ends, then the next channel's.
uint endAt(uvec2 lo, uvec2 hi, int k, int perPart) {
    bool second = k >= perPart;
    k -= second ? perPart : 0;
    uint ends = (k & 1) == 0 ? (second ? lo.y : lo.x) : (second ? hi.y : hi.x);
    return ends >> uint(8 * (k >> 1)) & 255u;
}

float brightness(uint code, int levels) {
    return dot(valuesOf(ivec4(uvec4(code, code >> 8u, code >> 16u, 0u) & 255u), levels), vec4(1.0, 1.0, 1.0, 0.0));
}

// effort: how many shapes with two parts are tried in full, 0 to 8
uvec4 encodeAstc(int effort) {
    float least, most;
    uint zeros;
    readBlock(least, most, zeros);
    bool opaque = least == 255.0;
    int single = opaque ? 1 : 2, jobs = single + min(effort, 8);

    float bestError = WORST;
    int bestJob = 0;
    uint bestShape = 0u, bestAlphas = 0u;
    uvec2 bestLo = uvec2(0u), bestHi = uvec2(0u), bestIdx = uvec2(0u);
    Best shapes;
    for (int job = 0; job < jobs && bestError > (job < single ? 0.0 : 16.0); job++) {
        bool apart = job == 1 && !opaque, pair = job >= single;
        if (job == single) shapes = rankShapes();
        uint shape = pair ? pick(shapes, job - single) : 0u, alphas = 0u;
        uvec2 lo = uvec2(0u), hi = uvec2(0u), idx = uvec2(0u);
        uint alphaLo = 0u, alphaHi = 0u;
        float error = apart ? separateAlpha(least, most, alphaLo, alphaHi, alphas) : 0.0;
        int levels = pair ? (opaque ? L40 : L16) : (apart ? L48 : L192);
        float steps = pair || apart ? 3.0 : (opaque ? 15.0 : 7.0);
        uint where = spread(shape & 65535u);
        for (int set = 0; set < (pair ? 2 : 1) && error < bestError; set++) {
            uint a, b;
            error += fitPart(where, uint(set), opaque || apart ? 0.0 : 1.0, anyIn(zeros, where, uint(set)), levels, steps, a, b, idx);
            if (set == 0) { lo.x = a; hi.x = b; } else { lo.y = a; hi.y = b; }
        }
        if (apart) { lo.x = (lo.x & 0xffffffu) | alphaLo; hi.x = (hi.x & 0xffffffu) | alphaHi; }
        if (error < bestError) {
            bestError = error; bestJob = job; bestShape = shape; bestAlphas = alphas;
            bestLo = lo; bestHi = hi; bestIdx = idx;
        }
    }

    bool apart = bestJob == 1 && !opaque, pair = bestJob >= single;
    int levels = pair ? (opaque ? L40 : L16) : (apart ? L48 : L192);
    uint top = pair || apart ? 3u : (opaque ? 15u : 7u), count = top == 3u ? 2u : (top == 7u ? 3u : 4u);
    // Ends in the other order would mean another way of reading them.
    bvec2 turn = bvec2(brightness(bestHi.x, levels) < brightness(bestLo.x, levels),
            pair && brightness(bestHi.y, levels) < brightness(bestLo.y, levels));
    uvec2 lo = uvec2(turn.x ? bestHi.x : bestLo.x, turn.y ? bestHi.y : bestLo.y);
    uvec2 hi = uvec2(turn.x ? bestLo.x : bestHi.x, turn.y ? bestLo.y : bestHi.y);

    // The weights go from the last bit of the block backwards.
    bits = uvec4(0u); bitAt = 0u;
    for (uint i = 0u; i < 16u; i++) {
        bool turned = (bestShape >> i & 1u) == 0u ? turn.x : turn.y;
        uint k = indexAt(bestIdx, i), alpha = bestAlphas >> (2u * i) & 3u;
        put(turned ? top - k : k, count);
        if (apart) put(turned ? 3u - alpha : alpha, 2u);
    }
    uvec4 weights = uvec4(reversed(bits.w), reversed(bits.z), reversed(bits.y), reversed(bits.x));

    bits = uvec4(0u); bitAt = 0u;
    int perPart = opaque ? 6 : 8, ends = pair ? 2 * perPart : perPart;
    uint kind = opaque ? 8u : 12u; // RGB or RGBA ends
    // A 4x4 grid of weights, of two, three or four bits; bit 10 says that alpha has its own.
    uint grid = apart ? 0x442u : (count == 2u ? 0x042u : (count == 3u ? 0x053u : 0x242u));
    if (pair) {
        put(grid | 1u << 11u | (bestShape >> 16u) << 13u, 23u); // two parts, and the shape
        put(kind << 2u, 6u);
    } else {
        put(grid | kind << 13u, 17u);
    }
    if (levels == L16) {
        for (int k = 0; k < ends; k++) put(endAt(lo, hi, k, perPart), 4u);
    } else if (levels == L40) {
        // Three at a time: three bits each, with the seven of their base-5 digits between.
        for (int k = 0; k < ends; k += 3) {
            uint a = endAt(lo, hi, k, perPart), b = endAt(lo, hi, k + 1, perPart), c = endAt(lo, hi, k + 2, perPart);
            uint number = (c >> 3u) * 25u + (b >> 3u) * 5u + (a >> 3u);
            uint q = QUINTS[number >> 2u] >> (8u * (number & 3u)) & 255u;
            put((a & 7u) | (q & 7u) << 3u | (b & 7u) << 6u | (q >> 3u & 3u) << 9u | (c & 7u) << 11u | (q >> 5u & 3u) << 14u, 16u);
        }
    } else {
        // Five at a time: each one's bits, with those of their base-3 digits, eight in all, between.
        uint size = levels == L192 ? 6u : 4u;
        for (int first = 0; first < ends; first += 5) {
            uint number = 0u;
            for (int k = 4; k >= 0; k--) number = number * 3u + (first + k < ends ? endAt(lo, hi, first + k, perPart) >> 6u : 0u);
            uint t = TRITS[number >> 2u] >> (8u * (number & 3u)) & 255u;
            for (int k = 0; k < 5 && first + k < ends; k++) {
                put(endAt(lo, hi, first + k, perPart) & ((1u << size) - 1u), size);
                uint taken = k == 2 || k == 4 ? 1u : 2u; // T's bits 0-1, 2-3, 4, 5-6 and 7
                put(t & ((1u << taken) - 1u), taken);
                t >>= taken;
            }
        }
    }
    if (apart) { bitAt = 62u; put(3u, 2u); } // the second plane is alpha's
    return bits | weights;
}
