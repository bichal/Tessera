// frame_kernel.cpp
//
// Built without -ffast-math and without FMA contraction (see CMakeLists.txt): every blend has to round as
// the Java code it stands in for.

#include "frame_kernel.h"

#include "parallel.h"

#include <cmath>
#include <cstring>

namespace tessera_frames {

namespace {

/// Texels worth a thread of their own.
constexpr uint64_t kTexelsPerThread = 128 * 1024;

inline uint32_t Load32(const uint8_t* p) {
    uint32_t v;
    std::memcpy(&v, p, 4);
    return v;
}

struct MixDouble {
    double d;
    explicit MixDouble(double weight) : d(1.0 - weight) {}

    uint32_t operator()(uint32_t a, uint32_t b) const {
        uint32_t out = a & 0xFF000000u;
        for (int shift = 0; shift <= 16; shift += 8) {
            const int channel = static_cast<int>(d * static_cast<double>((a >> shift) & 0xFF)
                                                 + (1.0 - d) * static_cast<double>((b >> shift) & 0xFF));
            out |= static_cast<uint32_t>(channel & 0xFF) << shift;
        }
        return out;
    }
};

struct LerpFloat {
    float weight;
    explicit LerpFloat(double w) : weight(static_cast<float>(w)) {}

    uint32_t operator()(uint32_t a, uint32_t b) const {
        uint32_t out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            const int from = static_cast<int>((a >> shift) & 0xFF), to = static_cast<int>((b >> shift) & 0xFF);
            const int channel = from + static_cast<int>(std::floor(weight * static_cast<float>(to - from)));
            out |= static_cast<uint32_t>(channel & 0xFF) << shift;
        }
        return out;
    }
};

struct Shader {
    float weight, rest;
    explicit Shader(double w) : weight(static_cast<float>(w)), rest(1.0F - weight) {}

    uint32_t operator()(uint32_t a, uint32_t b) const {
        uint32_t out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            const float from = static_cast<float>((a >> shift) & 0xFF) / 255.0F;
            const float to = static_cast<float>((b >> shift) & 0xFF) / 255.0F;
            const float value = (from * rest + to * weight) * 255.0F;
            // Math.round(float): floor(value + 1/2), exact.
            const int channel = static_cast<int>(std::floor(static_cast<double>(value) + 0.5));
            out |= static_cast<uint32_t>(channel < 0 ? 0 : channel > 255 ? 255 : channel) << shift;
        }
        return out;
    }
};

inline const uint8_t* Texels(const Region& r, int32_t x, int32_t y) {
    return r.image + (static_cast<size_t>(y) * r.stride + x) * 4u;
}

void CopyFrame(const Region& r, const Frame& f, uint8_t* out) {
    for (int32_t y = 0; y < r.height; ++y) {
        const uint8_t* from = Texels(r, f.x, f.y + r.map_y[y]);
        for (int32_t x = 0; x < r.width; ++x, out += 4) {
            std::memcpy(out, from + static_cast<size_t>(r.map_x[x]) * 4u, 4);
        }
    }
}

template <class Mix>
void BlendFrame(const Region& r, const Frame& f, uint8_t* out) {
    const Mix mix(f.weight);
    for (int32_t y = 0; y < r.height; ++y) {
        const uint8_t* a = Texels(r, f.x, f.y + r.map_y[y]);
        const uint8_t* b = Texels(r, f.next_x, f.next_y + r.map_y[y]);
        for (int32_t x = 0; x < r.width; ++x, out += 4) {
            const size_t at = static_cast<size_t>(r.map_x[x]) * 4u;
            const uint32_t from = Load32(a + at), to = Load32(b + at);
            const uint32_t texel = mix(from, to);
            std::memcpy(out, &texel, 4);
        }
    }
}

/// SplitMix64's finalizer, as AnimationFrames.mix.
inline uint64_t Mix64(uint64_t z) {
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return z ^ (z >> 31);
}

uint64_t ContentHash(const uint8_t* rgba, size_t bytes, uint64_t seed) {
    uint64_t hash = seed;
    size_t i = 0;
    for (; i + 8 <= bytes; i += 8) {
        uint64_t word;
        std::memcpy(&word, rgba + i, 8);
        hash = Mix64(hash ^ word);
    }
    for (; i < bytes; ++i) {
        hash = Mix64(hash ^ rgba[i]);
    }
    return hash;
}

}  // namespace

void BuildFrames(const Region& region, const Frame* frames, size_t count, Blend blend, uint64_t seed,
                 uint8_t* out, uint64_t* hashes) {
    const size_t bytes = static_cast<size_t>(region.width) * region.height * 4u;
    tessera::ParallelItems(static_cast<uint32_t>(count), count * (bytes / 4u) / kTexelsPerThread + 1, [&](auto next) {
        for (uint32_t i; (i = next()) < count;) {
            uint8_t* frame = out + i * bytes;
            const double w = frames[i].weight;
            if (!std::isfinite(w) || w < 0.0) {
                CopyFrame(region, frames[i], frame);
            } else if (blend == kMixDouble) {
                BlendFrame<MixDouble>(region, frames[i], frame);
            } else if (blend == kLerpFloat) {
                BlendFrame<LerpFloat>(region, frames[i], frame);
            } else {
                BlendFrame<Shader>(region, frames[i], frame);
            }
            hashes[i] = ContentHash(frame, bytes, seed);
        }
    });
}

}  // namespace tessera_frames
