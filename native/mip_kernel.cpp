// mip_kernel.cpp

#include "mip_kernel.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>
#include <memory>
#include <new>

#if defined(__SSE2__) || defined(_M_X64)
#define TESSERA_MIPS_SSE
#include <emmintrin.h>
#endif

namespace tessera_mips {

namespace {

/// Below this much alpha a texel's colour is all rounding: it counts as invisible.
constexpr float kInvisible = 1.0f / 512.0f;

/// The texel at `i` of a line of `n`, mirrored at both ends, so that every texel counts the same overall.
inline int Mirror(int i, int n) {
    const int64_t period = 2LL * n;
    int64_t m = static_cast<int64_t>(i) % period;
    if (m < 0) {
        m += period;
    }
    return static_cast<int>(m < n ? m : period - 1 - m);
}

/// Four floats at once. Each lane does what the plain loop does, in the same order.
#ifdef TESSERA_MIPS_SSE
struct Texel {
    __m128 v;
    static Texel Load(const float* p) { return {_mm_loadu_ps(p)}; }
    static Texel All(float f) { return {_mm_set1_ps(f)}; }
    void Store(float* p) const { _mm_storeu_ps(p, v); }
    Texel operator+(Texel o) const { return {_mm_add_ps(v, o.v)}; }
    Texel operator*(Texel o) const { return {_mm_mul_ps(v, o.v)}; }
};
#else
struct Texel {
    float v[4];
    static Texel Load(const float* p) { return {{p[0], p[1], p[2], p[3]}}; }
    static Texel All(float f) { return {{f, f, f, f}}; }
    void Store(float* p) const { std::memcpy(p, v, sizeof(v)); }
    Texel operator+(Texel o) const { return {{v[0] + o.v[0], v[1] + o.v[1], v[2] + o.v[2], v[3] + o.v[3]}}; }
    Texel operator*(Texel o) const { return {{v[0] * o.v[0], v[1] * o.v[1], v[2] * o.v[2], v[3] * o.v[3]}}; }
};
#endif

/// Halves a level. RGBA floats, colours multiplied by alpha; `rows` holds half its width by all its height.
void Halve(const float* src, int width, int height, const Options& options, float* rows, float* dst) {
    const int w = width / 2, h = height / 2, taps = options.taps;
    Texel weights[kMaxTaps];
    for (int t = 0; t < taps; ++t) {
        weights[t] = Texel::All(options.weights[t]);
    }
    for (int y = 0; y < height; ++y) {
        const float* line = src + static_cast<size_t>(y) * width * 4u;
        float* out = rows + static_cast<size_t>(y) * w * 4u;
        for (int x = 0; x < w; ++x) {
            // Mirrored only near the ends.
            const bool inside = 2 * x >= taps - 1 && 2 * x + taps < width;
            Texel sum = Texel::All(0.0f);
            for (int t = 0; t < taps; ++t) {
                const size_t left = static_cast<size_t>(inside ? 2 * x - t : Mirror(2 * x - t, width));
                const size_t right = static_cast<size_t>(inside ? 2 * x + 1 + t : Mirror(2 * x + 1 + t, width));
                sum = sum + weights[t] * (Texel::Load(line + left * 4u) + Texel::Load(line + right * 4u));
            }
            sum.Store(out + static_cast<size_t>(x) * 4u);
        }
    }
    const size_t row_floats = static_cast<size_t>(w) * 4u;
    for (int y = 0; y < h; ++y) {
        float* out = dst + static_cast<size_t>(y) * row_floats;
        const float* above[kMaxTaps];
        const float* below[kMaxTaps];
        for (int t = 0; t < taps; ++t) {
            above[t] = rows + static_cast<size_t>(Mirror(2 * y - t, height)) * row_floats;
            below[t] = rows + static_cast<size_t>(Mirror(2 * y + 1 + t, height)) * row_floats;
        }
        for (size_t i = 0; i < row_floats; i += 4u) {
            Texel sum = Texel::All(0.0f);
            for (int t = 0; t < taps; ++t) {
                sum = sum + weights[t] * (Texel::Load(above[t] + i) + Texel::Load(below[t] + i));
            }
            float texel[4];
            sum.Store(texel);
            // A filter with negative parts overshoots at edges.
            const float raw = std::isfinite(texel[3]) ? std::max(texel[3], 0.0f) : 0.0f;
            const float alpha = std::min(raw, 1.0f);
            const float scale = raw > 1.0f ? 1.0f / raw : 1.0f; // the colour itself stays
            for (int c = 0; c < 3; ++c) {
                const float v = std::isfinite(texel[c]) ? texel[c] * scale : 0.0f;
                out[i + c] = std::min(std::max(v, 0.0f), alpha);
            }
            out[i + 3] = alpha;
        }
    }
}

inline uint8_t Encode(float value, const Tables& tables) {
    if (!std::isfinite(value)) {
        return 0;
    }
    const float clamped = std::min(std::max(value, 0.0f), 1.0f);
    const int idx = std::min(kEncodeSteps - 1, std::max(0, static_cast<int>(clamped * static_cast<float>(kEncodeSteps - 1) + 0.5f)));
    return tables.encoded[idx];
}

/// The alpha from which on a texel is to be drawn, so that as many of `texels` are as `covered` out of
/// `texels << shift` were at the base.
int CoverageThreshold(const uint32_t histogram[256], uint64_t covered, int shift) {
    int best = 128;
    uint64_t least = ~0ull, drawn = 0;
    for (int alpha = 255; alpha > 0; --alpha) {
        if (histogram[alpha] == 0) {
            continue;
        }
        drawn += histogram[alpha];
        const uint64_t here = drawn << shift;
        const uint64_t off = here > covered ? here - covered : covered - here;
        if (off <= least) {
            least = off;
            best = alpha;
        }
    }
    // None at all may be closest: what is left then stays under one half.
    return covered < least ? 256 : best;
}

}  // namespace

bool FilterSprite(const Image& image, const Options& options, const Tables& tables) {
    if (image.levels == nullptr || options.weights == nullptr || tables.linear == nullptr || tables.encoded == nullptr
        || image.level_count < 2 || image.level_count > kMaxLevels
        || options.taps < 1 || options.taps > kMaxTaps
        || image.width <= 0 || image.height <= 0 || image.frame_width <= 0 || image.frame_height <= 0
        || image.frame_width > image.width || image.frame_height > image.height) {
        return false;
    }
    const int unit = 1 << (image.level_count - 1);
    if (image.width % unit != 0 || image.height % unit != 0
        || image.frame_width % unit != 0 || image.frame_height % unit != 0) {
        return false;
    }
    for (int i = 0; i < image.level_count; ++i) {
        if (image.levels[i] == nullptr) {
            return false;
        }
    }
    for (int t = 0; t < options.taps; ++t) {
        if (!std::isfinite(options.weights[t])) {
            return false;
        }
    }
    for (int i = 0; i < 256; ++i) {
        if (!std::isfinite(tables.linear[i])) {
            return false;
        }
    }
    const int fw = image.frame_width, fh = image.frame_height, last = image.level_count - 1;
    const uint64_t frame_texels = static_cast<uint64_t>(fw) * static_cast<uint64_t>(fh);
    if (frame_texels > (std::numeric_limits<size_t>::max() - 16u) / (8u * sizeof(float))) {
        return false;
    }
    const size_t base = static_cast<size_t>(frame_texels * 4u);
    // Every level's floats one after the other (less than 4/3 of the base), then the rows of a pass.
    std::unique_ptr<float[]> memory(new (std::nothrow) float[base + base / 2 + base / 2 + 16]);
    if (memory == nullptr) {
        return false;
    }
    float* rows = memory.get() + base + base / 2;

    bool cutout = options.keep_coverage;
    if (cutout) {
        const size_t texels = static_cast<size_t>(image.width) * image.height;
        bool invisible = false;
        for (size_t i = 0; i < texels && cutout; ++i) {
            const uint8_t alpha = image.levels[0][i * 4 + 3];
            invisible |= alpha == 0;
            cutout = alpha == 0 || alpha == 255;
        }
        cutout = cutout && invisible;
    }

    for (int top = 0; top <= image.height - fh; top += fh) {
        for (int left = 0; left <= image.width - fw; left += fw) {
            float* level = memory.get();
            uint64_t covered = 0;
            const size_t fw_floats = static_cast<size_t>(fw) * 4u;
            for (int y = 0; y < fh; ++y) {
                const uint8_t* in = image.levels[0] + (static_cast<size_t>(top + y) * image.width + left) * 4u;
                float* out = level + static_cast<size_t>(y) * fw_floats;
                for (size_t x = 0; x < fw_floats; x += 4u) {
                    const float alpha = static_cast<float>(in[x + 3]) * (1.0f / 255.0f);
                    out[x] = tables.linear[in[x]] * alpha;
                    out[x + 1] = tables.linear[in[x + 1]] * alpha;
                    out[x + 2] = tables.linear[in[x + 2]] * alpha;
                    out[x + 3] = alpha;
                    covered += in[x + 3] >= 128;
                }
            }
            for (int l = 1; l <= last; ++l) {
                const int w = fw >> l, h = fh >> l, stride = image.width >> l;
                const size_t w_floats = static_cast<size_t>(w) * 4u;
                float* next = level + static_cast<size_t>(w) * h * 16u;
                Halve(level, w * 2, h * 2, options, rows, next);
                level = next;
                uint8_t* corner = image.levels[l] + (static_cast<size_t>(top >> l) * stride + (left >> l)) * 4u;
                uint32_t histogram[256] = {};
                for (int y = 0; y < h; ++y) {
                    const float* in = level + static_cast<size_t>(y) * w_floats;
                    uint8_t* out = corner + static_cast<size_t>(y) * stride * 4u;
                    for (size_t x = 0; x < w_floats; x += 4u) {
                        const float alpha = in[x + 3];
                        const int stored = std::min(255, std::max(0, static_cast<int>(alpha * 255.0f + 0.5f)));
                        ++histogram[stored];
                        if (alpha >= kInvisible) {
                            const float scale = 1.0f / alpha;
                            for (int c = 0; c < 3; ++c) {
                                out[x + c] = Encode(std::min(in[x + c] * scale, 1.0f), tables);
                            }
                        }
                        out[x + 3] = static_cast<uint8_t>(stored);
                    }
                }
                if (cutout) {
                    // Moves the threshold to one half, where the game's shaders have it.
                    const int threshold = CoverageThreshold(histogram, covered, 2 * l);
                    uint8_t scaled[256];
                    for (int a = 0; a < 256; ++a) {
                        const int value = (a * 128 + threshold / 2) / threshold;
                        scaled[a] = static_cast<uint8_t>(a >= threshold ? std::min(std::max(value, 128), 255)
                                                                        : std::min(value, 127));
                    }
                    for (int y = 0; y < h; ++y) {
                        uint8_t* out = corner + static_cast<size_t>(y) * stride * 4u;
                        for (size_t x = 3; x < w_floats; x += 4u) {
                            out[x] = scaled[out[x]];
                        }
                    }
                }
            }
            // Invisible texels take the colour around them, which bilinear filtering and block compression
            // both let through: that of the level above, from the smallest one down.
            uint8_t around[3] = {0, 0, 0};
            {
                const size_t texels = static_cast<size_t>(fw >> last) * (fh >> last);
                float sum[4] = {0, 0, 0, 0};
                for (size_t i = 0; i < texels * 4; i += 4) {
                    for (int c = 0; c < 4; ++c) {
                        sum[c] += level[i + c];
                    }
                }
                if (sum[3] >= kInvisible) {
                    for (int c = 0; c < 3; ++c) {
                        around[c] = Encode(std::min(sum[c] / sum[3], 1.0f), tables);
                    }
                }
            }
            for (int l = last;; --l) {
                const int w = fw >> l, h = fh >> l, stride = image.width >> l;
                uint8_t* corner = image.levels[l] + (static_cast<size_t>(top >> l) * stride + (left >> l)) * 4u;
                for (int y = 0; y < h; ++y) {
                    uint8_t* out = corner + static_cast<size_t>(y) * stride * 4u;
                    const uint8_t* above = nullptr;
                    if (l < last) {
                        above = image.levels[l + 1]
                                + (static_cast<size_t>((top >> (l + 1)) + y / 2) * (image.width >> (l + 1)) + (left >> (l + 1))) * 4u;
                    }
                    for (int x = 0; x < w; ++x) {
                        const size_t bx = static_cast<size_t>(x) * 4u;
                        const bool invisible = l == 0 ? out[bx + 3] == 0
                                                      : level[(static_cast<size_t>(y) * w + x) * 4u + 3] < kInvisible;
                        if (invisible) {
                            std::memcpy(out + bx, above == nullptr ? around : above + static_cast<size_t>(x / 2) * 4u, 3);
                        }
                    }
                }
                if (l == 0 || (l == 1 && !options.fill_base)) {
                    break;
                }
                level -= static_cast<size_t>(w) * h * 16u; // the level twice its size, before it
            }
        }
    }
    return true;
}

}  // namespace tessera_mips
