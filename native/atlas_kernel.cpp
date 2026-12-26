// atlas_kernel.cpp

#include "atlas_kernel.h"

#include "parallel.h"

#include <algorithm>
#include <cstring>
#include <limits>
#include <memory>
#include <new>

namespace tessera_atlas {

namespace {

/// Texels worth a thread of their own for work that is little more than a copy.
constexpr uint64_t kTexelsPerThread = 512 * 512;
/// Rows of a mip level handed out at once.
constexpr uint32_t kMipBandRows = 32;

inline uint32_t Load32(const uint8_t* p) {
    uint32_t v;
    std::memcpy(&v, p, 4);
    return v;
}

inline uint64_t Load64(const uint8_t* p) {
    uint64_t v;
    std::memcpy(&v, p, 8);
    return v;
}

/// MurmurHash3_x64_128 (Austin Appleby, public domain), fed 16 bytes at a time.
class Hash128 {
public:
    void Add(uint64_t k1, uint64_t k2) {
        k1 *= kC1;
        k1 = Rotl(k1, 31);
        k1 *= kC2;
        h1_ ^= k1;
        h1_ = Rotl(h1_, 27) + h2_;
        h1_ = h1_ * 5 + 0x52dce729;
        k2 *= kC2;
        k2 = Rotl(k2, 33);
        k2 *= kC1;
        h2_ ^= k2;
        h2_ = Rotl(h2_, 31) + h1_;
        h2_ = h2_ * 5 + 0x38495ab5;
        length_ += 16;
    }

    /// A row of texels, zero-filled to 16 bytes (its width is hashed with the sprite's place).
    void AddRow(const uint8_t* row, size_t bytes) {
        size_t i = 0;
        for (; i + 16 <= bytes; i += 16) {
            Add(Load64(row + i), Load64(row + i + 8));
        }
        if (i < bytes) {
            uint8_t tail[16] = {};
            std::memcpy(tail, row + i, bytes - i);
            Add(Load64(tail), Load64(tail + 8));
        }
    }

    void Finish(uint64_t out[2]) const {
        uint64_t h1 = h1_ ^ length_, h2 = h2_ ^ length_;
        h1 += h2;
        h2 += h1;
        h1 = Mix(h1);
        h2 = Mix(h2);
        h1 += h2;
        h2 += h1;
        out[0] = h1;
        out[1] = h2;
    }

private:
    static constexpr uint64_t kC1 = 0x87c37b91114253d5ull, kC2 = 0x4cf5ad432745937full;

    static uint64_t Rotl(uint64_t v, int by) { return (v << by) | (v >> (64 - by)); }

    static uint64_t Mix(uint64_t k) {
        k ^= k >> 33;
        k *= 0xff51afd7ed558ccdull;
        k ^= k >> 33;
        k *= 0xc4ceb9fe1a85ec53ull;
        k ^= k >> 33;
        return k;
    }

    uint64_t h1_ = 0, h2_ = 0, length_ = 0;
};

inline uint64_t Pair(int32_t a, int32_t b) {
    return static_cast<uint64_t>(static_cast<uint32_t>(a)) | static_cast<uint64_t>(static_cast<uint32_t>(b)) << 32;
}

struct SpriteDigest {
    uint64_t hash[2];
    Alpha alpha;
};

SpriteDigest DigestSprite(const Sprite& s) {
    Hash128 hash;
    hash.Add(Pair(s.x, s.y), Pair(s.width, s.height));
    hash.Add(Pair(s.padding, 0), 0);
    uint32_t all = 0xFFFFFFFFu;  // AND of every texel: alpha 255 throughout or not
    uint32_t blended = 0;        // non-zero once an alpha is neither 0 nor 255
    for (int32_t y = 0; y < s.height; ++y) {
        const uint8_t* row = s.texels + static_cast<size_t>(y) * s.stride * 4u;
        hash.AddRow(row, static_cast<size_t>(s.width) * 4u);
        for (int32_t x = 0; x < s.width; ++x) {
            const uint32_t texel = Load32(row + static_cast<size_t>(x) * 4u);
            all &= texel;
            blended |= ((texel >> 24) + 1u) & 0xFEu;
        }
    }
    SpriteDigest digest;
    hash.Finish(digest.hash);
    digest.alpha = blended != 0 ? kBlended : (all >> 24) == 0xFF ? kOpaque : kBinary;
    return digest;
}

uint64_t TotalTexels(const Sprite* sprites, size_t count) {
    uint64_t texels = 0;
    for (size_t i = 0; i < count; ++i) {
        texels += static_cast<uint64_t>(sprites[i].width) * sprites[i].height;
    }
    return texels;
}

/// Mean of four texels, (sum + 2) / 4 per channel, two channels per pass in 16-bit lanes.
inline uint32_t Average4(uint32_t a, uint32_t b, uint32_t c, uint32_t d) {
    constexpr uint32_t kLanes = 0x00FF00FFu, kRound = 0x00020002u;
    const uint32_t even = (a & kLanes) + (b & kLanes) + (c & kLanes) + (d & kLanes) + kRound;
    const uint32_t odd = ((a >> 8) & kLanes) + ((b >> 8) & kLanes) + ((c >> 8) & kLanes) + ((d >> 8) & kLanes) + kRound;
    return ((even >> 2) & kLanes) | (((odd >> 2) & kLanes) << 8);
}

void DownsampleRow(const uint8_t* row0, const uint8_t* row1, uint32_t width, uint8_t* out, uint32_t out_width) {
    if (width == 1) {
        const uint32_t mean = Average4(Load32(row0), Load32(row0), Load32(row1), Load32(row1));
        std::memcpy(out, &mean, 4);
        return;
    }
    for (uint32_t x = 0; x < out_width; ++x) {
        const size_t sx = static_cast<size_t>(x) * 8u;
        const uint32_t mean = Average4(Load32(row0 + sx), Load32(row0 + sx + 4u),
                                       Load32(row1 + sx), Load32(row1 + sx + 4u));
        std::memcpy(out + static_cast<size_t>(x) * 4u, &mean, 4);
    }
}

}  // namespace

Alpha DigestSprites(const Sprite* sprites, size_t count, uint64_t digest[2]) {
    if (sprites == nullptr || count == 0 || digest == nullptr) {
        return kError;
    }
    std::unique_ptr<SpriteDigest[]> digests(new (std::nothrow) SpriteDigest[count]);
    if (digests == nullptr) {
        return kError;
    }
    tessera::ParallelItems(static_cast<uint32_t>(count), TotalTexels(sprites, count) / kTexelsPerThread + 1,
                           [&](auto next) {
        for (uint32_t i; (i = next()) < count;) {
            digests[i] = DigestSprite(sprites[i]);
        }
    });
    Hash128 hash;
    Alpha alpha = kOpaque;
    for (size_t i = 0; i < count; ++i) {
        hash.Add(digests[i].hash[0], digests[i].hash[1]);
        alpha = std::max(alpha, digests[i].alpha);
    }
    hash.Finish(digest);
    return alpha;
}

void AssembleSprites(const Sprite* sprites, size_t count, uint8_t* atlas, int32_t width, int32_t height) {
    // Each sprite writes its own rectangle, so they can go in any order.
    tessera::ParallelItems(static_cast<uint32_t>(count), TotalTexels(sprites, count) / kTexelsPerThread + 1,
                           [&](auto next) {
        for (uint32_t i; (i = next()) < count;) {
            const Sprite& s = sprites[i];
            const int64_t padded_width = static_cast<int64_t>(s.width) + 2ll * s.padding;
            const int64_t padded_height = static_cast<int64_t>(s.height) + 2ll * s.padding;
            if (s.x < 0 || s.y < 0 || s.x + padded_width > width || s.y + padded_height > height) {
                continue;
            }
            for (int64_t y = 0; y < padded_height; ++y) {
                const int64_t from = std::max<int64_t>(0, std::min<int64_t>(s.height - 1, y - s.padding));
                const uint8_t* row = s.texels + static_cast<size_t>(from) * s.stride * 4u;
                uint8_t* out = atlas + (static_cast<size_t>(s.y + y) * width + s.x) * 4u;
                const uint8_t* last = row + static_cast<size_t>(s.width - 1) * 4u;
                for (int32_t x = 0; x < s.padding; ++x) {
                    std::memcpy(out + static_cast<size_t>(x) * 4u, row, 4);
                    std::memcpy(out + static_cast<size_t>(s.padding + s.width + x) * 4u, last, 4);
                }
                std::memcpy(out + static_cast<size_t>(s.padding) * 4u, row, static_cast<size_t>(s.width) * 4u);
            }
        }
    });
}

uint64_t ChainBytes(uint32_t width, uint32_t height, int levels) {
    uint64_t bytes = 0;
    for (int level = 0; level < levels; ++level) {
        const uint64_t texels = static_cast<uint64_t>(width) * height;
        if (texels > std::numeric_limits<uint64_t>::max() / 4u) {
            return std::numeric_limits<uint64_t>::max();
        }
        const uint64_t level_bytes = texels * 4u;
        if (level_bytes > std::numeric_limits<uint64_t>::max() - bytes) {
            return std::numeric_limits<uint64_t>::max();
        }
        bytes += level_bytes;
        width = std::max(width / 2u, 1u);
        height = std::max(height / 2u, 1u);
    }
    return bytes;
}

void BuildMipChain(uint8_t* chain, uint32_t width, uint32_t height, int levels) {
    uint8_t* in = chain;
    for (int level = 1; level < levels; ++level) {
        const uint32_t out_width = std::max(width / 2u, 1u);
        const uint32_t out_height = std::max(height / 2u, 1u);
        const size_t stride = static_cast<size_t>(width) * 4u;
        uint8_t* out = in + stride * height;
        const uint64_t texels = static_cast<uint64_t>(out_width) * out_height;
        tessera::ParallelItems((out_height + kMipBandRows - 1) / kMipBandRows, texels / kTexelsPerThread + 1,
                               [&](auto next) {
            const uint32_t bands = (out_height + kMipBandRows - 1) / kMipBandRows;
            for (uint32_t band; (band = next()) < bands;) {
                const uint32_t end = std::min(out_height, (band + 1) * kMipBandRows);
                for (uint32_t y = band * kMipBandRows; y < end; ++y) {
                    DownsampleRow(in + std::min(y * 2u, height - 1u) * stride,
                                  in + std::min(y * 2u + 1u, height - 1u) * stride, width,
                                  out + static_cast<size_t>(y) * out_width * 4u, out_width);
                }
            }
        });
        in = out;
        width = out_width;
        height = out_height;
    }
}

void BleedBlock(uint8_t* block, uint32_t width, uint32_t height) {
    uint32_t sum[2][3] = {}; // of the hidden texels, and of the visible ones
    uint32_t visible = 0;
    for (uint32_t y = 0; y < height; ++y) {
        for (uint32_t x = 0; x < width; ++x) {
            const uint8_t* texel = block + (y * 4u + x) * 4u;
            const uint32_t seen = texel[3] != 0;
            sum[seen][0] += texel[0];
            sum[seen][1] += texel[1];
            sum[seen][2] += texel[2];
            visible += seen;
        }
    }
    const uint32_t texels = width * height;
    if (visible == texels) {
        return;
    }
    const uint32_t* from = sum[visible != 0];
    const uint32_t count = visible != 0 ? visible : texels;
    const uint8_t fill[4] = {static_cast<uint8_t>(from[0] / count), static_cast<uint8_t>(from[1] / count),
                             static_cast<uint8_t>(from[2] / count), 0};
    for (uint32_t y = 0; y < height; ++y) {
        for (uint32_t x = 0; x < width; ++x) {
            uint8_t* texel = block + (y * 4u + x) * 4u;
            if (texel[3] == 0) {
                std::memcpy(texel, fill, 4);
            }
        }
    }
}

void BleedImage(uint8_t* rgba8, uint32_t width, uint32_t height) {
    const uint32_t blocks_y = (height + 3u) / 4u;
    const size_t stride = static_cast<size_t>(width) * 4u;
    tessera::ParallelItems(blocks_y, static_cast<uint64_t>(width) * height / kTexelsPerThread + 1, [&](auto next) {
        for (uint32_t by; (by = next()) < blocks_y;) {
            const uint32_t h = std::min(4u, height - by * 4u);
            for (uint32_t x = 0; x < width; x += 4) {
                const uint32_t w = std::min(4u, width - x);
                uint8_t* corner = rgba8 + static_cast<size_t>(by) * 4u * stride + static_cast<size_t>(x) * 4u;
                uint8_t block[64];
                for (uint32_t y = 0; y < h; ++y) {
                    std::memcpy(block + y * 16u, corner + y * stride, w * 4u);
                }
                BleedBlock(block, w, h);
                for (uint32_t y = 0; y < h; ++y) {
                    std::memcpy(corner + y * stride, block + y * 16u, w * 4u);
                }
            }
        }
    });
}

}  // namespace tessera_atlas
