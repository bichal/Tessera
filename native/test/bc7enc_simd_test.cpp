// bc7enc_simd_test.cpp: bc7enc with the loops of bc7enc_simd.h against bc7enc without them.
//
// The scalar build of the same source has its functions renamed (CMakeLists.txt), so both are linked here.
// Every block has to come out the same: random texels, gradients, flat noise, opaque and with alpha.
//
//   cmake -S native -B build-native/test -DTESSERA_BUILD_TESTS=ON
//   cmake --build build-native/test --target bc7enc_simd_test && ctest --test-dir build-native/test

#include "bc7enc.h"

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>

bool scalar_bc7enc_compress_block(void* block, const void* texels, const bc7enc_compress_block_params* params);
void scalar_bc7enc_compress_block_init();

namespace {

uint64_t g_state = 88172645463325252ull;

uint32_t Random() {
    g_state ^= g_state << 13;
    g_state ^= g_state >> 7;
    g_state ^= g_state << 17;
    return static_cast<uint32_t>(g_state >> 32);
}

/// kind 0-2: with alpha, 3-5: opaque; noise, a gradient between two colours, small variations of one colour.
void FillBlock(int kind, uint8_t texels[64]) {
    const bool opaque = kind >= 3;
    uint8_t from[4], to[4];
    for (int c = 0; c < 4; ++c) {
        from[c] = static_cast<uint8_t>(Random());
        to[c] = static_cast<uint8_t>(Random());
    }
    for (int i = 0; i < 16; ++i) {
        const int t = static_cast<int>(Random() % 9);
        for (int c = 0; c < 4; ++c) {
            const int value = kind % 3 == 0 ? static_cast<int>(Random() & 255)
                    : kind % 3 == 1 ? (from[c] * (8 - t) + to[c] * t) / 8
                    : from[c] + static_cast<int>(Random() % 5) - 2;
            texels[i * 4 + c] = static_cast<uint8_t>(c == 3 && opaque ? 255 : std::max(0, std::min(255, value)));
        }
    }
}

}  // namespace

int main() {
    bc7enc_compress_block_init();
    scalar_bc7enc_compress_block_init();
    // {uber level, partitions, blocks}: kBc7encBestOf in tessera_bridge.cpp.
    const int presets[][3] = {{0, 0, 60000}, {0, 8, 60000}, {1, 16, 60000}, {2, 24, 30000}, {3, 40, 12000}, {6, 64, 6000}};
    int failures = 0;
    for (const auto& preset : presets) {
        bc7enc_compress_block_params params;
        bc7enc_compress_block_params_init(&params);
        bc7enc_compress_block_params_init_linear_weights(&params);
        params.m_uber_level = static_cast<uint32_t>(preset[0]);
        params.m_max_partitions = static_cast<uint32_t>(preset[1]);
        int different = 0;
        for (int i = 0; i < preset[2]; ++i) {
            uint8_t texels[64], simd[16], scalar[16];
            FillBlock(i % 6, texels);
            bc7enc_compress_block(simd, texels, &params);
            scalar_bc7enc_compress_block(scalar, texels, &params);
            different += std::memcmp(simd, scalar, 16) != 0;
        }
        std::printf("uber level %d, %2d partitions: %d of %d blocks differ\n", preset[0], preset[1], different, preset[2]);
        failures += different != 0;
    }
    return failures == 0 ? 0 : 1;
}
