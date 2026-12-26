// bc7_colour.cpp
//
// Pixel art is the hardest there is for BC7: the 16 texels of a block share one, two or three straight lines through
// the colours, and a single grey pebble in brown dirt lies on none of them. What the encoders then choose has a small
// squared error and the wrong hue. This search is slower than they are and only meant for those blocks. For every mode
// and the partitions that promise the most, it fits the lines to the texels, picks each texel's place on them
// and rounds the ends, all by ColourError; the best few are then improved step by step.

#include "bc7_colour.h"

#include "bc7f_bridge.h"
#include "basisu_transcoder.h"
#include "basisu_transcoder_internal.h"
#include "basisu_transcoder_uastc.h"

#include <algorithm>
#include <cfloat>
#include <cmath>
#include <cstring>

namespace tessera_bc7 {

namespace {

constexpr float kColourAxes = 2.0f;
constexpr float kHidden = 0.25f;
constexpr float kHopeless = 2.0f;

/// OKLab's axes at mid grey, as weights of R, G and B: lightness, green to red, blue to yellow; then alpha.
constexpr float kAxes[4][4] = {
    {0.2545f, 0.652f, 0.0935f, 0},
    {0.340f * kColourAxes, -0.465f * kColourAxes, 0.125f * kColourAxes, 0},
    {0.105f * kColourAxes, 0.319f * kColourAxes, -0.424f * kColourAxes, 0},
    {0, 0, 0, 1},
};

struct Vec {
    float v[4];
};

inline Vec operator+(const Vec& a, const Vec& b) {
    return {{a.v[0] + b.v[0], a.v[1] + b.v[1], a.v[2] + b.v[2], a.v[3] + b.v[3]}};
}

inline float DistanceSquared(const Vec& a, const Vec& b) {
    const float x = a.v[0] - b.v[0], y = a.v[1] - b.v[1], z = a.v[2] - b.v[2], w = a.v[3] - b.v[3];
    return x * x + y * y + z * z + w * w;
}

/// What the channels in `mask` of an RGBA colour add to its place in the space errors are measured in.
template <class T>
inline Vec Seen(const T* rgba, uint32_t mask = 15) {
    Vec out = {{0, 0, 0, 0}};
    for (int c = 0; c < 4; c++) {
        if (mask >> c & 1) {
            for (int a = 0; a < 4; a++) {
                out.v[a] += kAxes[a][c] * static_cast<float>(rgba[c]);
            }
        }
    }
    return out;
}

struct Mode {
    int subsets;
    int partitions;
    int index_bits;
    int colour_bits;
    int alpha_bits;   ///< 0: every texel is opaque
    int p_bits;       ///< 0: none, 1: one for both ends of a line, 2: one for each
};

constexpr Mode kModes[8] = {
    {3, 16, 3, 4, 0, 2}, {2, 64, 3, 6, 0, 1}, {3, 64, 2, 5, 0, 0}, {2, 64, 2, 7, 0, 2},
    {1, 1, 0, 5, 6, 0},  {1, 1, 0, 7, 8, 0},  {1, 1, 4, 7, 7, 2},  {2, 64, 2, 5, 5, 2},
};

constexpr int kWeights2[4] = {0, 21, 43, 64};
constexpr int kWeights3[8] = {0, 9, 18, 27, 37, 46, 55, 64};
constexpr int kWeights4[16] = {0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64};

inline const int* Weights(int bits) {
    return bits == 2 ? kWeights2 : bits == 3 ? kWeights3 : kWeights4;
}

/// An endpoint of `bits` bits, the p-bit included, as the GPU widens it.
inline int Expand(int value, int bits) {
    return bits >= 8 ? value : value << (8 - bits) | value >> (2 * bits - 8);
}

/// The texels of one block, or of one subset of it.
struct Texels {
    int count;
    float rgba[16][4];
    Vec seen[16];
    float weight[16];
    uint8_t place[16];
};

/// One line: its two ends as they are stored, and where each texel lies on it.
struct Line {
    int end[2][4];
    int p[2];
    uint8_t index[16];
    uint8_t scalar_index[16];
    float error;
};

/// How a line is stored. `scalar` is the channel with indices of its own (modes 4 and 5), or -1.
struct Format {
    int bits[4];
    int p_bits;
    int index_bits;
    int scalar;
    int scalar_bits;
};

inline int Widened(const Format& f, const Line& line, int end, int c) {
    if (f.bits[c] == 0) {
        return 255;
    }
    return f.p_bits ? Expand(line.end[end][c] << 1 | line.p[end], f.bits[c] + 1) : Expand(line.end[end][c], f.bits[c]);
}

/// Gives each texel the place on the line that is closest to it, and the line the error that leaves.
/// Stops early, with an error of at least `limit`.
void Assign(const Format& f, const Texels& t, Line& line, float limit) {
    // Every colour a texel can have, an axis at a time so that the compiler compares four at once. The GPU rounds them to
    // whole numbers; that is left out here, as what is written in the end is measured as it decodes.
    const int steps = 1 << f.index_bits, scalar_steps = f.scalar < 0 ? 1 : 1 << f.scalar_bits;
    const uint32_t vector = f.scalar < 0 ? 15u : 15u & ~(1u << f.scalar);
    int ends[2][4];
    for (int c = 0; c < 4; c++) {
        ends[0][c] = Widened(f, line, 0, c);
        ends[1][c] = Widened(f, line, 1, c);
    }
    const Vec from = Seen(ends[0], vector), to = Seen(ends[1], vector);
    alignas(16) float colours[4][32];
    for (int a = 0; a < 4; a++) {
        for (int i = 0; i < steps; i++) {
            colours[a][i] = from.v[a] + (to.v[a] - from.v[a]) * static_cast<float>(Weights(f.index_bits)[i]) * (1.0f / 64.0f);
        }
    }
    if (f.scalar >= 0) {
        const Vec low = Seen(ends[0], 1u << f.scalar), high = Seen(ends[1], 1u << f.scalar);
        for (int a = 0; a < 4; a++) {
            for (int s = scalar_steps - 1; s >= 0; s--) {
                const float offset = low.v[a] + (high.v[a] - low.v[a]) * static_cast<float>(Weights(f.scalar_bits)[s]) * (1.0f / 64.0f);
                for (int i = 0; i < steps; i++) {
                    colours[a][s * steps + i] = colours[a][i] + offset;
                }
            }
        }
    }
    const int all = steps * scalar_steps;
    float total = 0;
    for (int i = 0; i < t.count && total < limit; i++) {
        alignas(16) float distance[32];
        const float x = t.seen[i].v[0], y = t.seen[i].v[1], z = t.seen[i].v[2], w = t.seen[i].v[3];
        for (int k = 0; k < all; k++) {
            const float dx = colours[0][k] - x, dy = colours[1][k] - y, dz = colours[2][k] - z, dw = colours[3][k] - w;
            distance[k] = dx * dx + dy * dy + dz * dz + dw * dw;
        }
        int best = 0;
        for (int k = 1; k < all; k++) {
            best = distance[k] < distance[best] ? k : best;
        }
        line.index[i] = static_cast<uint8_t>(best % steps);
        line.scalar_index[i] = static_cast<uint8_t>(best / steps);
        total += distance[best] * t.weight[i];
    }
    line.error = total;
}

/// The ends that fit the texels best where `line` has them now, unrounded: least squares, a channel at a time.
void Ends(const Format& f, const Texels& t, const Line& line, float ends[2][4]) {
    for (int c = 0; c < 4; c++) {
        const bool scalar = c == f.scalar;
        const int* weights = Weights(scalar ? f.scalar_bits : f.index_bits);
        float aa = 0, ab = 0, bb = 0, ax = 0, bx = 0, sum = 0, total = 0;
        for (int i = 0; i < t.count; i++) {
            const float b = static_cast<float>(weights[scalar ? line.scalar_index[i] : line.index[i]]) / 64.0f, a = 1 - b;
            const float w = t.weight[i], x = t.rgba[i][c];
            aa += w * a * a;
            ab += w * a * b;
            bb += w * b * b;
            ax += w * a * x;
            bx += w * b * x;
            sum += w * x;
            total += w;
        }
        const float det = aa * bb - ab * ab;
        if (det > 1e-4f * total) {
            ends[0][c] = std::min(255.0f, std::max(0.0f, (bb * ax - ab * bx) / det));
            ends[1][c] = std::min(255.0f, std::max(0.0f, (aa * bx - ab * ax) / det));
        } else {
            ends[0][c] = ends[1][c] = sum / total;
        }
    }
}

/// Rounds the ends every way the p-bits allow and keeps the closest in `best`.
bool Round(const Format& f, const Texels& t, const float ends[2][4], Line& best) {
    bool better = false;
    for (int p = 0; p < (f.p_bits == 0 ? 1 : f.p_bits == 1 ? 2 : 4); p++) {
        Line line;
        line.p[0] = p & 1;
        line.p[1] = f.p_bits == 1 ? p & 1 : p >> 1;
        for (int e = 0; e < 2; e++) {
            for (int c = 0; c < 4; c++) {
                const int bits = f.bits[c], most = (1 << bits) - 1;
                const float x = ends[e][c];
                int q = 0;
                if (bits != 0) {
                    const float scaled = f.p_bits
                        ? (x * static_cast<float>((2 << bits) - 1) / 255.0f - static_cast<float>(line.p[e])) * 0.5f
                        : x * static_cast<float>(most) / 255.0f;
                    q = std::min(most, std::max(0, static_cast<int>(scaled + 0.5f)));
                }
                line.end[e][c] = q;
            }
        }
        Assign(f, t, line, best.error);
        if (line.error < best.error) {
            best = line;
            better = true;
        }
    }
    return better;
}

/// What a subset's squared distances to its mean are made of: moments of a texel, upper triangle.
struct Moments {
    float weight;
    float sum[4];
    float square[4][4];
};

inline void Add(Moments& m, const Vec& x, float weight) {
    m.weight += weight;
    for (int a = 0; a < 4; a++) {
        const float wx = weight * x.v[a];
        m.sum[a] += wx;
        for (int b = 0; b < 4; b++) {
            m.square[a][b] += wx * x.v[b];
        }
    }
}

/// Direction in which texels lie, seen from their mean, and how much is left beside that line.
float Direction(const Moments& m, Vec& axis) {
    axis = {{0, 0, 0, 0}};
    if (!(m.weight > 0)) {
        return 0;
    }
    float cov[4][4];
    int widest = 0;
    for (int a = 0; a < 4; a++) {
        for (int b = 0; b < 4; b++) {
            cov[a][b] = m.square[a][b] - m.sum[a] * m.sum[b] / m.weight;
        }
        widest = cov[a][a] > cov[widest][widest] ? a : widest;
    }
    const float trace = cov[0][0] + cov[1][1] + cov[2][2] + cov[3][3];
    if (!(trace > 1e-2f)) {
        return 0;
    }
    float along = 0;
    std::memcpy(axis.v, cov[widest], sizeof(axis.v));
    for (int pass = 0; pass < 5; pass++) {
        const float norm_sq = axis.v[0] * axis.v[0] + axis.v[1] * axis.v[1] + axis.v[2] * axis.v[2] + axis.v[3] * axis.v[3];
        if (!(norm_sq > 1e-12f)) {
            break;
        }
        const float scale = 1 / std::sqrt(norm_sq);
        for (float& a : axis.v) {
            a *= scale;
        }
        Vec next = {{0, 0, 0, 0}};
        for (int a = 0; a < 4; a++) {
            for (int b = 0; b < 4; b++) {
                next.v[b] += cov[a][b] * axis.v[a];
            }
        }
        along = next.v[0] * axis.v[0] + next.v[1] * axis.v[1] + next.v[2] * axis.v[2] + next.v[3] * axis.v[3];
        axis = next;
    }
    const float residual = trace - along;
    return residual > 0.0f && residual <= trace ? residual : 0.0f;
}

/// Fits a line to the texels: from the direction they lie in, then ends and places in turns. A line that starts at
/// kHopeless times `limit` is left as it is.
void Fit(const Format& f, const Texels& t, float limit, Line& best) {
    best.error = FLT_MAX;
    Line line = {};
    // Without the channel that has indices of its own, if one does.
    Vec seen[16], axis;
    Moments moments = {};
    for (int i = 0; i < t.count; i++) {
        seen[i] = f.scalar < 0 ? t.seen[i] : Seen(t.rgba[i], 15u & ~(1u << f.scalar));
        Add(moments, seen[i], t.weight[i]);
    }
    Direction(moments, axis);
    float at[16], low = FLT_MAX, high = -FLT_MAX, scalar_low = 255, scalar_high = 0;
    for (int i = 0; i < t.count; i++) {
        at[i] = seen[i].v[0] * axis.v[0] + seen[i].v[1] * axis.v[1] + seen[i].v[2] * axis.v[2] + seen[i].v[3] * axis.v[3];
        low = std::min(low, at[i]);
        high = std::max(high, at[i]);
        if (f.scalar >= 0) {
            scalar_low = std::min(scalar_low, t.rgba[i][f.scalar]);
            scalar_high = std::max(scalar_high, t.rgba[i][f.scalar]);
        }
    }
    auto nearest = [](float from, float to, float x, int bits) {
        if (!(to > from)) {
            return 0;
        }
        const float w = (x - from) / (to - from) * static_cast<float>((1 << bits) - 1);
        return std::min((1 << bits) - 1, std::max(0, static_cast<int>(w + 0.5f)));
    };
    for (int i = 0; i < t.count; i++) {
        line.index[i] = static_cast<uint8_t>(nearest(low, high, at[i], f.index_bits));
        line.scalar_index[i] = f.scalar < 0 ? 0 : static_cast<uint8_t>(nearest(scalar_low, scalar_high, t.rgba[i][f.scalar], f.scalar_bits));
    }
    for (int pass = 0; pass < 4 && best.error > 0; pass++) {
        float ends[2][4];
        Ends(f, t, pass == 0 ? line : best, ends);
        if (!Round(f, t, ends, best) || best.error > limit * kHopeless) {
            break;
        }
    }
}

/// Moves the ends of a fitted line a step at a time as long as it helps. Where an end only has 4 or 5 bits a channel,
/// rounding each on its own changes the hue; together they can be chosen to keep it.
void Polish(const Format& f, const Texels& t, Line& best) {
    bool improved = true;
    for (int pass = 0; improved && best.error > 0 && pass < 6; pass++) {
        improved = false;
        auto attempt = [&](Line& line) {
            Assign(f, t, line, best.error);
            if (line.error < best.error) {
                best = line;
                improved = true;
            }
        };
        for (int e = 0; e < 2; e++) {
            for (int c = 0; c < 4; c++) {
                for (int step = -1; step <= 1; step += 2) {
                    const int moved = best.end[e][c] + step;
                    if (f.bits[c] == 0 || moved < 0 || moved >= 1 << f.bits[c]) {
                        continue;
                    }
                    Line line = best;
                    line.end[e][c] = moved;
                    attempt(line);
                    // Two channels at once keep a hue that one alone would leave.
                    for (int d = c + 1; d < 4; d++) {
                        for (int other = -1; other <= 1; other += 2) {
                            const int also = best.end[e][d] + other, first = best.end[e][c] + step;
                            if (f.bits[d] == 0 || also < 0 || also >= 1 << f.bits[d] || first < 0 || first >= 1 << f.bits[c]) {
                                continue;
                            }
                            line = best;
                            line.end[e][c] = first;
                            line.end[e][d] = also;
                            attempt(line);
                        }
                    }
                }
            }
        }
        for (int e = 0; e < f.p_bits; e++) {
            Line line = best;
            line.p[e] ^= 1;
            if (f.p_bits == 1) {
                line.p[1] = line.p[0];
            }
            attempt(line);
        }
        float ends[2][4];
        Ends(f, t, best, ends);
        improved |= Round(f, t, ends, best);
    }
}

/// One way to encode the block.
struct Candidate {
    int mode;
    int partition;
    int rotation;
    int selector;     ///< mode 4: 1 when the colours have the finer indices
    Line lines[3];
    float error;
};

inline const uint8_t* Partition(int subsets, int partition) {
    static constexpr uint8_t kWhole[16] = {};
    return subsets == 1 ? kWhole : &(subsets == 2 ? basist::g_bc7_partition2 : basist::g_bc7_partition3)[partition * 16];
}

void Split(const Texels& block, int subsets, int partition, Texels* parts) {
    for (int s = 0; s < subsets; s++) {
        parts[s].count = 0;
    }
    const uint8_t* subset = Partition(subsets, partition);
    for (int i = 0; i < 16; i++) {
        Texels& part = parts[subset[i]];
        const int n = part.count++;
        std::memcpy(part.rgba[n], block.rgba[i], sizeof(part.rgba[n]));
        part.seen[n] = block.seen[i];
        part.weight[n] = block.weight[i];
        part.place[n] = static_cast<uint8_t>(i);
    }
}

Format FormatOf(const Candidate& c) {
    const Mode& m = kModes[c.mode];
    Format f = {{m.colour_bits, m.colour_bits, m.colour_bits, m.alpha_bits}, m.p_bits, m.index_bits, -1, 0};
    if (c.mode == 4 || c.mode == 5) {
        f.index_bits = c.mode == 4 && c.selector ? 3 : 2;
        f.scalar_bits = c.mode == 4 && !c.selector ? 3 : 2;
        f.scalar = c.rotation == 0 ? 3 : c.rotation - 1;
        if (c.rotation != 0) {
            std::swap(f.bits[3], f.bits[f.scalar]);
        }
    }
    return f;
}

void Write(const Candidate& c, const Texels& block, uint8_t* out) {
    Texels parts[3];
    Split(block, kModes[c.mode].subsets, c.partition, parts);
    basist::bc7_optimization_results r;
    std::memset(&r, 0, sizeof(r));
    r.m_mode = static_cast<uint32_t>(c.mode);
    r.m_partition = static_cast<uint32_t>(c.partition);
    r.m_rotation = static_cast<uint32_t>(c.rotation);
    r.m_index_selector = static_cast<uint32_t>(c.selector);
    for (int s = 0; s < kModes[c.mode].subsets; s++) {
        const Line& line = c.lines[s];
        for (int i = 0; i < parts[s].count; i++) {
            r.m_selectors[parts[s].place[i]] = line.index[i];
            r.m_alpha_selectors[parts[s].place[i]] = line.scalar_index[i];
        }
        for (int channel = 0; channel < 4; channel++) {
            const int stored = c.rotation == 0 ? channel : channel == 3 ? c.rotation - 1 : channel == c.rotation - 1 ? 3 : channel;
            r.m_low[s].m_c[stored] = static_cast<uint8_t>(line.end[0][channel]);
            r.m_high[s].m_c[stored] = static_cast<uint8_t>(line.end[1][channel]);
        }
        r.m_pbits[s][0] = static_cast<uint32_t>(line.p[0]);
        r.m_pbits[s][1] = static_cast<uint32_t>(line.p[1]);
    }
    basist::encode_bc7_block(out, &r);
}

void Read(const uint8_t* rgba_block, Texels& block, bool& opaque) {
    block.count = 16;
    opaque = true;
    for (int i = 0; i < 16; i++) {
        const uint8_t* texel = rgba_block + i * 4;
        for (int c = 0; c < 4; c++) {
            block.rgba[i][c] = texel[c];
        }
        block.seen[i] = Seen(texel);
        block.weight[i] = texel[3] == 0 ? kHidden : 1.0f;
        block.place[i] = static_cast<uint8_t>(i);
        opaque &= texel[3] == 255;
    }
}

/// False when the bits are not a valid block. `lost` counts the opaque texels that do not decode to 255 and the
/// transparent ones that do not to 0.
bool Measure(const uint8_t* encoded, const Texels& block, float& error, int& lost) {
    basist::color_rgba decoded[16];
    if (!basist::bc7u::unpack_bc7(encoded, decoded)) {
        return false;
    }
    error = 0;
    lost = 0;
    for (int i = 0; i < 16; i++) {
        const int rgba[4] = {decoded[i][0], decoded[i][1], decoded[i][2], decoded[i][3]};
        error += DistanceSquared(Seen(rgba), block.seen[i]) * block.weight[i];
        const int alpha = static_cast<int>(block.rgba[i][3]);
        lost += (alpha == 0 || alpha == 255) && rgba[3] != alpha;
    }
    error /= 16;
    return true;
}

}  // namespace

float ColourError(const uint8_t* encoded, const uint8_t* rgba_block) {
    tessera_bc7f::EnsureTables();
    Texels block;
    bool opaque;
    Read(rgba_block, block, opaque);
    float error;
    int lost;
    return Measure(encoded, block, error, lost) ? error : FLT_MAX;
}

float ImproveColours(uint8_t* encoded, const uint8_t* rgba_block, float error, int partitions) {
    tessera_bc7f::EnsureTables();
    Texels block;
    bool opaque;
    Read(rgba_block, block, opaque);

    constexpr int kKept = 3;
    Candidate kept[kKept];
    int count = 0;
    auto consider = [&](const Candidate& c) {
        int at = count < kKept ? count++ : kKept;
        while (at > 0 && kept[at - 1].error > c.error) {
            if (at < kKept) {
                kept[at] = kept[at - 1];
            }
            at--;
        }
        if (at < kKept) {
            kept[at] = c;
        }
    };
    auto fit = [&](Candidate& c, const Texels* parts) {
        const Format f = FormatOf(c);
        c.error = 0;
        for (int s = 0; s < kModes[c.mode].subsets; s++) {
            Fit(f, parts[s], count < kKept ? FLT_MAX : kept[kKept - 1].error - c.error, c.lines[s]);
            c.error += c.lines[s].error;
            if (count == kKept && c.error >= kept[kKept - 1].error) {
                return;
            }
        }
        consider(c);
    };

    Candidate c;
    std::memset(&c, 0, sizeof(c));
    c.mode = 6;
    fit(c, &block);
    for (c.mode = 4; c.mode <= 5; c.mode++) {
        for (c.rotation = opaque ? 1 : 0; c.rotation < 4; c.rotation++) {
            for (c.selector = 0; c.selector < (c.mode == 4 ? 2 : 1); c.selector++) {
                fit(c, &block);
            }
        }
    }
    c.rotation = 0;
    c.selector = 0;
    for (int subsets = 2; subsets <= (opaque ? 3 : 2); subsets++) {
        // How much no line can get right with each partition: what decides which are worth fitting.
        float beside[64];
        Texels parts[3];
        for (int p = 0; p < 64; p++) {
            const uint8_t* subset = Partition(subsets, p);
            Moments moments[3] = {};
            for (int i = 0; i < 16; i++) {
                Add(moments[subset[i]], block.seen[i], block.weight[i]);
            }
            beside[p] = 0;
            for (int s = 0; s < subsets; s++) {
                Vec axis;
                beside[p] += Direction(moments[s], axis);
            }
        }
        for (int mode = 0; mode < 8; mode++) {
            const Mode& m = kModes[mode];
            if (m.subsets != subsets || (m.alpha_bits == 0) != opaque) {
                continue;
            }
            int order[64];
            for (int p = 0; p < m.partitions; p++) {
                order[p] = p;
            }
            const int tried = std::min(partitions, m.partitions);
            std::partial_sort(order, order + tried, order + m.partitions, [&](int a, int b) {
                return beside[a] != beside[b] ? beside[a] < beside[b] : a < b;
            });
            c.mode = mode;
            for (int i = 0; i < tried; i++) {
                c.partition = order[i];
                Split(block, subsets, c.partition, parts);
                fit(c, parts);
            }
            c.partition = 0;
        }
    }

    float current;
    int lost;
    if (!Measure(encoded, block, current, lost)) {
        current = FLT_MAX;
        lost = 16;
    }
    error = std::min(error, current);
    for (int i = 0; i < count; i++) {
        Candidate& candidate = kept[i];
        Texels parts[3];
        Split(block, kModes[candidate.mode].subsets, candidate.partition, parts);
        const Format f = FormatOf(candidate);
        for (int s = 0; s < kModes[candidate.mode].subsets; s++) {
            Polish(f, parts[s], candidate.lines[s]);
        }
        uint8_t alternative[16];
        Write(candidate, block, alternative);
        float alternative_error;
        int alternative_lost;
        if (Measure(alternative, block, alternative_error, alternative_lost) && alternative_error < error && alternative_lost <= lost) {
            std::memcpy(encoded, alternative, 16);
            error = alternative_error;
            lost = alternative_lost;
        }
    }
    return error;
}

}  // namespace tessera_bc7
