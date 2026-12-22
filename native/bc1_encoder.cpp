// bc1_encoder.cpp: see bc1_encoder.h

#include "bc1_encoder.h"

#include <algorithm>
#include <mutex>

// The instruction sets the rest of the bridge is built for. MSVC does not say it may use SSE4.1, but
// compiles it all the same on x64. GCC has NEON under a name icbc does not look for, and would get plain floats.
#if defined(_M_X64)
#define ICBC_SIMD ICBC_SSE41
#elif defined(__aarch64__) && defined(__ARM_NEON)
#define ICBC_SIMD ICBC_NEON
#endif
#define ICBC_IMPLEMENTATION
#include "icbc.h"

namespace tessera_bc1 {

namespace {

/// Level 1 fits the endpoints once; 2 to 7 try every way of splitting the block's texels, in the order they
/// have along its main axis, into four groups, on more and more blocks; 8 into three as well (blocks with
/// the 3-colour palette); 9 refines the result. On Minecraft's textures 8 is as close as rgbcx's slowest
/// level, for less than a tenth of its time.
constexpr int kLevels[9] = {1, 2, 4, 6, 8, 8, 9, 9, 9};

}  // namespace

void EncodeBlock(int preset, const uint8_t* rgba, uint8_t* out) {
    static std::once_flag initialized;
    std::call_once(initialized, [] { icbc::init(icbc::Decoder_D3D10); });
    alignas(64) float colors[64];
    alignas(64) float weights[16];
    for (int i = 0; i < 16; ++i) {
        for (int channel = 0; channel < 3; ++channel) {
            colors[i * 4 + channel] = static_cast<float>(rgba[i * 4 + channel]) * (1.0f / 255.0f);
        }
        colors[i * 4 + 3] = 1.0f;
        weights[i] = 1.0f;
    }
    static constexpr float kChannelWeights[3] = {1.0f, 1.0f, 1.0f};
    icbc::compress_bc1(static_cast<icbc::Quality>(kLevels[std::max(0, std::min(8, preset))]), colors, weights,
                       kChannelWeights, true, true, out);
}

}  // namespace tessera_bc1
