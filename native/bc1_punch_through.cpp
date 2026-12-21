// bc1_punch_through.cpp
//
// Built without -ffast-math and without FMA contraction (see CMakeLists.txt), so that it fits every block as
// Bc1PunchThrough.java does.

#include "bc1_punch_through.h"

#include "parallel.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <limits>

namespace tessera_bc1 {

namespace {

constexpr int kTexels = 16;
/// Texels with alpha below this are transparent (the input is expected to be 0 or 255 only).
constexpr int kAlphaThreshold = 128;
constexpr uint64_t kBlocksPerThread = 8192;

/// Math.round: floor(value + 1/2), without the rounding of that addition.
int64_t Round(double value) {
    const double floor = std::floor(value);
    return static_cast<int64_t>(floor) + (value - floor >= 0.5 ? 1 : 0);
}

int Quantize(int value, int bits) {
    return static_cast<int>(Round(static_cast<double>(static_cast<float>(value) * static_cast<float>((1 << bits) - 1) / 255.0F)));
}

int Pack565(double r, double g, double b) {
    auto clamp = [](double value) { return static_cast<int>(std::max<int64_t>(0, std::min<int64_t>(255, Round(value)))); };
    return Quantize(clamp(r), 5) << 11 | Quantize(clamp(g), 6) << 5 | Quantize(clamp(b), 5);
}

struct Rgb {
    int r, g, b;
};

Rgb Expand(int packed) {
    const int r = (packed >> 11) & 0x1F, g = (packed >> 5) & 0x3F, b = packed & 0x1F;
    return {r << 3 | r >> 2, g << 2 | g >> 4, b << 3 | b >> 2};
}

int Distance(const Rgb& a, const Rgb& b) {
    const int r = a.r - b.r, g = a.g - b.g, bl = a.b - b.b;
    return r * r + g * g + bl * bl;
}

/// The four colours of a block as a decoder with one-bit alpha reads it (index 3 is black in 3-colour mode).
void Palette(int c0, int c1, Rgb palette[4]) {
    const Rgb a = Expand(c0), b = Expand(c1);
    palette[0] = a;
    palette[1] = b;
    if (c0 > c1) {
        palette[2] = {(2 * a.r + b.r) / 3, (2 * a.g + b.g) / 3, (2 * a.b + b.b) / 3};
        palette[3] = {(a.r + 2 * b.r) / 3, (a.g + 2 * b.g) / 3, (a.b + 2 * b.b) / 3};
    } else {
        palette[2] = {(a.r + b.r) / 2, (a.g + b.g) / 2, (a.b + b.b) / 2};
        palette[3] = {0, 0, 0};
    }
}

struct Block {
    Rgb texels[kTexels];
    bool visible[kTexels];
    int visible_count;
};

struct Encoded {
    int c0, c1;
    uint32_t indices;
};

/// Orders the endpoints for the mode and picks each texel's index; returns the squared error.
int64_t Assign(const Block& block, int high, int low, bool four_colour, Encoded& out) {
    int e0, e1;
    if (four_colour) {
        e0 = std::max(high, low);
        e1 = std::min(high, low);
        if (e0 == e1) {
            // Equal endpoints would select 3-colour mode: nudge one so c0 > c1 holds.
            if (e0 == 0) {
                e0 = 1;
            } else {
                e1 = e0 - 1;
            }
        }
    } else {
        e0 = std::min(high, low);
        e1 = std::max(high, low);
    }
    Rgb palette[4];
    Palette(e0, e1, palette);
    const int choices = four_colour ? 4 : 3;
    int64_t error = 0;
    uint32_t indices = 0;
    for (int i = 0; i < kTexels; ++i) {
        if (!block.visible[i]) {
            indices |= 3u << (i * 2);
            continue;
        }
        int best = 0, best_distance = std::numeric_limits<int>::max();
        for (int index = 0; index < choices; ++index) {
            const int distance = Distance(block.texels[i], palette[index]);
            if (distance < best_distance) {
                best_distance = distance;
                best = index;
            }
        }
        indices |= static_cast<uint32_t>(best) << (i * 2);
        error += best_distance;
    }
    out = {e0, e1, indices};
    return error;
}

/// Least-squares endpoints for the indices just chosen; false when they do not determine both.
bool Refine(const Block& block, const Encoded& chosen, bool four_colour, int& high, int& low) {
    static constexpr double kFour[4] = {1.0, 0.0, 2.0 / 3.0, 1.0 / 3.0}, kThree[4] = {1.0, 0.0, 0.5, 0.5};
    double aa = 0, ab = 0, bb = 0, a[3] = {0, 0, 0}, b[3] = {0, 0, 0};
    for (int i = 0; i < kTexels; ++i) {
        if (!block.visible[i]) {
            continue;
        }
        const double w = (four_colour ? kFour : kThree)[(chosen.indices >> (i * 2)) & 3], v = 1.0 - w;
        const double texel[3] = {static_cast<double>(block.texels[i].r), static_cast<double>(block.texels[i].g),
                                 static_cast<double>(block.texels[i].b)};
        aa += w * w;
        ab += w * v;
        bb += v * v;
        for (int c = 0; c < 3; ++c) {
            a[c] += w * texel[c];
            b[c] += v * texel[c];
        }
    }
    const double determinant = aa * bb - ab * ab;
    if (std::fabs(determinant) < 1e-9) {
        return false;
    }
    const double inverse = 1.0 / determinant;
    double first[3], second[3];
    for (int c = 0; c < 3; ++c) {
        first[c] = (a[c] * bb - b[c] * ab) * inverse;
        second[c] = (b[c] * aa - a[c] * ab) * inverse;
    }
    high = Pack565(first[0], first[1], first[2]);
    low = Pack565(second[0], second[1], second[2]);
    return true;
}

/// Endpoint fit over the visible texels, in 4-colour or 3-colour (+ transparent) mode.
Encoded Fit(const Block& block, bool four_colour) {
    double mean[3] = {0, 0, 0};
    for (int i = 0; i < kTexels; ++i) {
        if (block.visible[i]) {
            mean[0] += block.texels[i].r;
            mean[1] += block.texels[i].g;
            mean[2] += block.texels[i].b;
        }
    }
    for (double& m : mean) {
        m /= block.visible_count;
    }
    double crr = 0, crg = 0, crb = 0, cgg = 0, cgb = 0, cbb = 0;
    for (int i = 0; i < kTexels; ++i) {
        if (block.visible[i]) {
            const double r = block.texels[i].r - mean[0], g = block.texels[i].g - mean[1], b = block.texels[i].b - mean[2];
            crr += r * r;
            crg += r * g;
            crb += r * b;
            cgg += g * g;
            cgb += g * b;
            cbb += b * b;
        }
    }
    // Principal axis by power iteration, started on the channel that varies most.
    double ar = 0, ag = 0, ab = 0;
    if (crr >= cgg && crr >= cbb) {
        ar = 1;
    } else if (cgg >= cbb) {
        ag = 1;
    } else {
        ab = 1;
    }
    for (int iteration = 0; iteration < 8; ++iteration) {
        const double nr = crr * ar + crg * ag + crb * ab;
        const double ng = crg * ar + cgg * ag + cgb * ab;
        const double nb = crb * ar + cgb * ag + cbb * ab;
        const double length = std::sqrt(nr * nr + ng * ng + nb * nb);
        if (length < 1e-9) {
            break;
        }
        ar = nr / length;
        ag = ng / length;
        ab = nb / length;
    }
    double least = std::numeric_limits<double>::max(), most = -least;
    for (int i = 0; i < kTexels; ++i) {
        if (block.visible[i]) {
            const double t = (block.texels[i].r - mean[0]) * ar + (block.texels[i].g - mean[1]) * ag
                    + (block.texels[i].b - mean[2]) * ab;
            least = std::min(least, t);
            most = std::max(most, t);
        }
    }
    int high = Pack565(mean[0] + ar * most, mean[1] + ag * most, mean[2] + ab * most);
    int low = Pack565(mean[0] + ar * least, mean[1] + ag * least, mean[2] + ab * least);

    Encoded best = {0, 0, 0};
    int64_t best_error = std::numeric_limits<int64_t>::max();
    for (int pass = 0; pass < 2; ++pass) {
        Encoded candidate;
        const int64_t error = Assign(block, high, low, four_colour, candidate);
        if (error < best_error) {
            best_error = error;
            best = candidate;
        }
        if (error == 0 || !Refine(block, candidate, four_colour, high, low)) {
            break;
        }
    }
    return best;
}

void Read(const uint8_t* rgba8, uint32_t width, uint32_t height, uint32_t bx, uint32_t by, Block& block) {
    block.visible_count = 0;
    for (uint32_t i = 0; i < kTexels; ++i) {
        const uint32_t x = std::min(bx * 4u + i % 4u, width - 1u), y = std::min(by * 4u + i / 4u, height - 1u);
        const uint8_t* texel = rgba8 + (static_cast<uint64_t>(y) * width + x) * 4u;
        block.texels[i] = {texel[0], texel[1], texel[2]};
        block.visible[i] = texel[3] >= kAlphaThreshold;
        block.visible_count += block.visible[i];
    }
}

/// Whether any texel has index 3: both bits of a pair set.
bool UsesIndex3(uint32_t indices) {
    return (indices & (indices >> 1) & 0x55555555u) != 0;
}

}  // namespace

double PunchThrough(const uint8_t* rgba8, uint32_t width, uint32_t height, uint8_t* blocks) {
    const uint32_t blocks_x = (width + 3u) / 4u, blocks_y = (height + 3u) / 4u;
    std::atomic<int64_t> squared_error{0}, visible_texels{0};
    tessera::ParallelItems(blocks_y, static_cast<uint64_t>(blocks_x) * blocks_y / kBlocksPerThread + 1, [&](auto next) {
        int64_t error = 0, texels = 0;
        for (uint32_t by; (by = next()) < blocks_y;) {
            for (uint32_t bx = 0; bx < blocks_x; ++bx) {
                uint8_t* bytes = blocks + (static_cast<uint64_t>(by) * blocks_x + bx) * 8u;
                Block block;
                Read(rgba8, width, height, bx, by, block);
                Encoded e = {bytes[0] | bytes[1] << 8, bytes[2] | bytes[3] << 8,
                             static_cast<uint32_t>(bytes[4]) | static_cast<uint32_t>(bytes[5]) << 8
                                     | static_cast<uint32_t>(bytes[6]) << 16 | static_cast<uint32_t>(bytes[7]) << 24};
                if (block.visible_count == 0) {
                    e = {0, 0, 0xFFFFFFFFu};  // 3-colour mode, every texel transparent black
                } else if (block.visible_count < kTexels) {
                    e = Fit(block, false);
                } else if (e.c0 <= e.c1 && UsesIndex3(e.indices)) {
                    e = Fit(block, true);
                }
                bytes[0] = static_cast<uint8_t>(e.c0);
                bytes[1] = static_cast<uint8_t>(e.c0 >> 8);
                bytes[2] = static_cast<uint8_t>(e.c1);
                bytes[3] = static_cast<uint8_t>(e.c1 >> 8);
                for (int i = 0; i < 4; ++i) {
                    bytes[4 + i] = static_cast<uint8_t>(e.indices >> (i * 8));
                }
                if (block.visible_count > 0) {
                    Rgb palette[4];
                    Palette(e.c0, e.c1, palette);
                    for (int i = 0; i < kTexels; ++i) {
                        if (block.visible[i]) {
                            error += Distance(block.texels[i], palette[(e.indices >> (i * 2)) & 3]);
                        }
                    }
                    texels += block.visible_count;
                }
            }
        }
        squared_error += error;
        visible_texels += texels;
    });
    const int64_t error = squared_error, texels = visible_texels;
    if (texels == 0 || error == 0) {
        return std::numeric_limits<double>::infinity();
    }
    return 10.0 * std::log10(255.0 * 255.0 / (static_cast<double>(error) / (static_cast<double>(texels) * 3.0)));
}

}  // namespace tessera_bc1
