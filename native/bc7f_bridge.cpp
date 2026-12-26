// bc7f_bridge.cpp

#include "bc7f_bridge.h"

#include "basisu_transcoder.h"
#include "basisu_transcoder_internal.h"

#include <cstring>
#include <mutex>

namespace tessera_bc7f {

namespace {

using namespace basist::bc7f;

// No p-bit optimisation on mode 6: with it, opaque texels can come back with alpha 254, which
// shows on translucent render types. Without it the visible error is the same (within 0.05 dB on
// the vanilla atlases) and opaque alpha stays 255.
constexpr uint32_t kPartial = cPackBC7FlagDefaultPartiallyAnalytical & ~cPackBC7FlagPBitOptMode6;
constexpr uint32_t kFull = cPackBC7FlagDefaultNonAnalytical & ~cPackBC7FlagPBitOptMode6;

void ToPixels(basist::color_rgba* pixels, const uint8_t* rgba_block) {
    for (int i = 0; i < 16; i++) {
        pixels[i].set(rgba_block[i * 4], rgba_block[i * 4 + 1], rgba_block[i * 4 + 2], rgba_block[i * 4 + 3]);
    }
}

}  // namespace

namespace {

/// The endpoints that come closest to each value in a block of one colour, as uastc_init() of Basis Universal finds them.
void InitSolidColours() {
    const int weight = static_cast<int>(basist::g_bc7_weights2[basist::BC7ENC_MODE_5_OPTIMAL_INDEX]);
    for (int c = 0; c < 256; c++) {
        basist::endpoint_err best = {UINT16_MAX, 0, 0};
        for (int l = 0; l < 128 && best.m_error != 0; l++) {
            const int low = (l << 1) | (l >> 6);
            for (int h = 0; h < 128 && best.m_error != 0; h++) {
                const int high = (h << 1) | (h >> 6);
                const int error = ((low * (64 - weight) + high * weight + 32) >> 6) - c;
                if (error * error < best.m_error) {
                    best = {static_cast<uint16_t>(error * error), static_cast<uint8_t>(l), static_cast<uint8_t>(h)};
                }
            }
        }
        basist::g_bc7_mode_5_optimal_endpoints[c] = best;
    }
}

}  // namespace

void EnsureTables() {
    static std::once_flag once;
    // Not basisu_transcoder_init(): it also fills, and so keeps in the library, the tables of every other format.
    std::call_once(once, [] {
        init();
        basist::bc7u::init_weight_quant();
        InitSolidColours();
    });
}

uint32_t FlagsForPreset(int quality_preset) {
    // Preset 0 resolves the mode from block statistics and measures only the complex blocks;
    // the others measure every candidate (about twice the time, still a few ms per atlas).
    return quality_preset >= 1 ? kFull : kPartial;
}

void EncodeBlock(uint8_t* out_block, const uint8_t* rgba_block, uint32_t flags) {
    EnsureTables();
    basist::color_rgba pixels[16];
    ToPixels(pixels, rgba_block);
    fast_pack_bc7_auto_rgba(out_block, pixels, flags);
}

uint32_t BlockError(const uint8_t* block, const uint8_t* rgba_block) {
    EnsureTables();
    basist::color_rgba pixels[16];
    ToPixels(pixels, rgba_block);
    return calc_sse(block, pixels);
}

namespace {

/// How much less the colour of a hidden texel (alpha 0) counts than a visible one's.
constexpr uint32_t kHiddenWeight = 4;

struct Score {
    uint32_t error;       ///< squared RGBA error, times kHiddenWeight for what is seen
    uint32_t alpha_lost;  ///< opaque texels that do not decode to 255, transparent ones that do not to 0
};

/// False when the bits are not a valid block.
bool Measure(const uint8_t* block, const uint8_t* rgba_block, Score& score) {
    basist::color_rgba decoded[16];
    if (!basist::bc7u::unpack_bc7(block, decoded)) {
        return false;
    }
    score = {0, 0};
    for (int i = 0; i < 16; i++) {
        const uint8_t alpha = rgba_block[i * 4 + 3];
        for (int c = 0; c < 4; c++) {
            const int d = static_cast<int>(decoded[i][c]) - rgba_block[i * 4 + c];
            score.error += static_cast<uint32_t>(d * d) * (alpha == 0 && c < 3 ? 1u : kHiddenWeight);
        }
        score.alpha_lost += (alpha == 255 || alpha == 0) && decoded[i][3] != alpha;
    }
    return true;
}

}  // namespace

uint32_t VisibleError(const uint8_t* block, const uint8_t* rgba_block) {
    EnsureTables();
    Score score;
    return Measure(block, rgba_block, score) ? score.error : UINT32_MAX;
}

void RefineBlock(uint8_t* block, const uint8_t* rgba_block) {
    EnsureTables();
    Score best;
    if (block[0] == 0 || !Measure(block, rgba_block, best)) {
        return;
    }
    int mode = 0;
    while ((block[0] >> mode & 1) == 0) {
        mode++;
    }
    // Every pass that changes something lowers the error; the limit only bounds the time of odd blocks.
    constexpr int kMaxPasses = 8;
    bool improved = true;
    for (int pass = 0; improved && best.error != 0 && pass < kMaxPasses; pass++) {
        improved = false;
        for (int bit = mode + 1; bit < 128; bit++) {
            const uint8_t mask = static_cast<uint8_t>(1u << (bit & 7));
            block[bit >> 3] ^= mask;
            Score score;
            if (Measure(block, rgba_block, score) && score.error < best.error && score.alpha_lost <= best.alpha_lost) {
                best = score;
                improved = true;
            } else {
                block[bit >> 3] ^= mask;
            }
        }
    }
}

}  // namespace tessera_bc7f
