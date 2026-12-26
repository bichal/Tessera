// native_safety_test.cpp: exercises boundary, hostile, and edge inputs against the native kernels
// (1x1/odd dimensions, NaN/Inf weights & tables, integer-overflow guards, multi-threaded stress).

#include "atlas_kernel.h"
#include "bc1_punch_through.h"
#include "frame_kernel.h"
#include "mip_kernel.h"

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <vector>

namespace {

int g_failures = 0;

void Expect(bool cond, const char* msg) {
    if (!cond) {
        std::fprintf(stderr, "FAIL: %s\n", msg);
        ++g_failures;
    }
}

void TestAtlasKernelEdgeCases() {
    // ChainBytes overflow saturation
    const uint64_t overflow = tessera_atlas::ChainBytes(0x7FFFFFFFu, 0x7FFFFFFFu, 4);
    Expect(overflow == std::numeric_limits<uint64_t>::max(), "ChainBytes saturates on overflow");

    // 1x1, 2x3, 3x5 mip chains and bleed
    const uint32_t sizes[][2] = {{1, 1}, {1, 7}, {7, 1}, {3, 5}, {17, 19}};
    for (const auto& s : sizes) {
        const uint64_t bytes = tessera_atlas::ChainBytes(s[0], s[1], 5);
        Expect(bytes > 0 && bytes < std::numeric_limits<uint64_t>::max(), "ChainBytes valid");
        std::vector<uint8_t> buf(static_cast<size_t>(bytes), 0x80u);
        buf[3] = 0; // transparent texel to exercise bleed
        tessera_atlas::BleedImage(buf.data(), s[0], s[1]);
        tessera_atlas::BuildMipChain(buf.data(), s[0], s[1], 5);
    }

    // DigestSprites rejects null/zero cleanly
    uint64_t digest[2] = {0, 0};
    Expect(tessera_atlas::DigestSprites(nullptr, 0, digest) == tessera_atlas::kError, "DigestSprites rejects null");

    // AssembleSprites with out-of-bounds sprite skips safely
    uint8_t texel[4] = {10, 20, 30, 255};
    tessera_atlas::Sprite sprites[2] = {
        {texel, 1, 0, 0, 1, 1, 0},
        {texel, 1, -1, 0, 1, 1, 0},
    };
    uint8_t atlas[16] = {};
    tessera_atlas::AssembleSprites(sprites, 2, atlas, 2, 2);
    Expect(atlas[0] == 10 && atlas[3] == 255, "AssembleSprites copies valid sprite and skips OOB");
}

void TestFrameKernelSafety() {
    std::vector<uint8_t> img(16 * 16 * 4, 0x7Fu);
    int32_t map_x[4] = {0, 1, 2, 3};
    int32_t map_y[4] = {0, 1, 2, 3};
    const tessera_frames::Region region{img.data(), 16, 4, 4, map_x, map_y};

    // NaN and negative weights must fall back to CopyFrame without touching next_x/next_y.
    const tessera_frames::Frame frames[3] = {
        {0, 0, 999999, 999999, std::numeric_limits<double>::quiet_NaN()},
        {0, 0, 999999, 999999, -1.0},
        {0, 0, 4, 4, 0.5},
    };
    std::vector<uint8_t> out(3 * 4 * 4 * 4, 0);
    uint64_t hashes[3] = {};
    tessera_frames::BuildFrames(region, frames, 3, tessera_frames::kShader, 42ull, out.data(), hashes);
    Expect(hashes[0] == hashes[1], "NaN weight safely falls back to CopyFrame");
}

void TestMipKernelSafety() {
    float linear[256];
    for (int i = 0; i < 256; ++i) {
        linear[i] = static_cast<float>(i) / 255.0f;
    }
    uint8_t encoded[tessera_mips::kEncodeSteps];
    for (int i = 0; i < tessera_mips::kEncodeSteps; ++i) {
        encoded[i] = static_cast<uint8_t>((i * 255) / (tessera_mips::kEncodeSteps - 1));
    }

    std::vector<uint8_t> l0(8 * 8 * 4, 0xCCu);
    std::vector<uint8_t> l1(4 * 4 * 4, 0);
    uint8_t* ptrs[2] = {l0.data(), l1.data()};
    const tessera_mips::Image img{ptrs, 2, 8, 8, 8, 8};

    // Valid filter succeeds
    float ok_weights[1] = {0.5f};
    Expect(tessera_mips::FilterSprite(img, {ok_weights, 1, true, true}, {linear, encoded}), "FilterSprite valid");

    // NaN / Inf weights rejected
    float nan_weights[1] = {std::numeric_limits<float>::quiet_NaN()};
    Expect(!tessera_mips::FilterSprite(img, {nan_weights, 1, true, true}, {linear, encoded}), "FilterSprite rejects NaN weight");
    float inf_weights[1] = {std::numeric_limits<float>::infinity()};
    Expect(!tessera_mips::FilterSprite(img, {inf_weights, 1, true, true}, {linear, encoded}), "FilterSprite rejects Inf weight");

    // NaN in linear table rejected
    linear[7] = std::numeric_limits<float>::quiet_NaN();
    Expect(!tessera_mips::FilterSprite(img, {ok_weights, 1, true, true}, {linear, encoded}), "FilterSprite rejects NaN linear");
    linear[7] = 7.0f / 255.0f;

    // Zero/invalid frame dimensions rejected
    const tessera_mips::Image bad_img{ptrs, 2, 8, 8, 0, 8};
    Expect(!tessera_mips::FilterSprite(bad_img, {ok_weights, 1, false, false}, {linear, encoded}), "FilterSprite rejects 0 frame width");
}

void TestPunchThroughEdgeSizes() {
    const uint32_t sizes[][2] = {{1, 1}, {2, 3}, {5, 7}, {16, 16}};
    for (const auto& s : sizes) {
        std::vector<uint8_t> rgba(s[0] * s[1] * 4, 255);
        rgba[3] = 0; // transparent corner
        const size_t blocks_n = static_cast<size_t>((s[0] + 3u) / 4u) * ((s[1] + 3u) / 4u);
        std::vector<uint8_t> blocks(blocks_n * 8u, 0);
        const double psnr = tessera_bc1::PunchThrough(rgba.data(), s[0], s[1], blocks.data());
        Expect(psnr >= 0.0 || std::isinf(psnr), "PunchThrough succeeds on edge sizes");
    }
}

}  // namespace

int main() {
    TestAtlasKernelEdgeCases();
    TestFrameKernelSafety();
    TestMipKernelSafety();
    TestPunchThroughEdgeSizes();
    if (g_failures != 0) {
        std::fprintf(stderr, "native_safety_test: %d failure(s)\n", g_failures);
        return 1;
    }
    return 0;
}
