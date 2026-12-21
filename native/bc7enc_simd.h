// bc7enc_simd.h: SSE2 versions of the three loops where bc7enc spends most of its time, called from its
// sources through native/vendor/patches/bc7enc_rdo.patch.
//
// They do the same arithmetic in the same order as the scalar loops, so the encoder's output does not
// change by a bit. SSE2 because every x86-64 CPU has it: no runtime check, and no floor to raise. Other
// architectures keep the scalar loops.
#pragma once

#include <cstdint>
#include <cstring>

// Defined as 0 from outside for the scalar build native/test/bc7enc_simd_test.cpp compares with.
#ifndef TESSERA_BC7ENC_SIMD
#if defined(__SSE2__) || defined(_M_X64) || defined(_M_AMD64)
#define TESSERA_BC7ENC_SIMD 1
#else
#define TESSERA_BC7ENC_SIMD 0
#endif
#endif

#if TESSERA_BC7ENC_SIMD
#include <emmintrin.h>

namespace tessera_bc7enc {

/// Sums the two 32-bit halves madd leaves per texel: {a, b} holds four texels, two per register.
inline __m128i SumPairs(__m128i a, __m128i b) {
    const __m128 x = _mm_castsi128_ps(a), y = _mm_castsi128_ps(b);
    return _mm_add_epi32(_mm_castps_si128(_mm_shuffle_ps(x, y, _MM_SHUFFLE(2, 0, 2, 0))),
                         _mm_castps_si128(_mm_shuffle_ps(x, y, _MM_SHUFFLE(3, 1, 3, 1))));
}

/// Dot product of four RGBA8 texels with a vector of four 16-bit components, given twice.
inline __m128i Dot(__m128i texels, __m128i offset, __m128i axis) {
    const __m128i zero = _mm_setzero_si128();
    return SumPairs(_mm_madd_epi16(_mm_sub_epi16(_mm_unpacklo_epi8(texels, zero), offset), axis),
                    _mm_madd_epi16(_mm_sub_epi16(_mm_unpackhi_epi8(texels, zero), offset), axis));
}

/// Squared distance between two sets of four RGBA8 texels.
inline __m128i Distance(__m128i a, __m128i b) {
    const __m128i zero = _mm_setzero_si128();
    const __m128i lo = _mm_sub_epi16(_mm_unpacklo_epi8(a, zero), _mm_unpacklo_epi8(b, zero));
    const __m128i hi = _mm_sub_epi16(_mm_unpackhi_epi8(a, zero), _mm_unpackhi_epi8(b, zero));
    return SumPairs(_mm_madd_epi16(lo, lo), _mm_madd_epi16(hi, hi));
}

/// Four texels from `pixels + i`, the last of `count` repeated past the end; `keep` cleared of the
/// channels that do not count.
inline __m128i LoadTexels(const uint8_t* pixels, uint32_t i, uint32_t count, __m128i keep) {
    if (i + 4 <= count) {
        return _mm_and_si128(_mm_loadu_si128(reinterpret_cast<const __m128i*>(pixels + i * 4u)), keep);
    }
    uint8_t padded[16];
    for (uint32_t k = 0; k < 4; ++k) {
        std::memcpy(padded + k * 4u, pixels + (i + k < count ? i + k : count - 1u) * 4u, 4);
    }
    return _mm_and_si128(_mm_loadu_si128(reinterpret_cast<const __m128i*>(padded)), keep);
}

/// colors[index[0..3]] as four texels.
inline __m128i Pick(const uint32_t* colors, const int32_t* index) {
    return _mm_unpacklo_epi64(
        _mm_unpacklo_epi32(_mm_cvtsi32_si128(static_cast<int>(colors[index[0]])), _mm_cvtsi32_si128(static_cast<int>(colors[index[1]]))),
        _mm_unpacklo_epi32(_mm_cvtsi32_si128(static_cast<int>(colors[index[2]])), _mm_cvtsi32_si128(static_cast<int>(colors[index[3]]))));
}

inline __m128i Channels(bool alpha) {
    return _mm_set1_epi32(alpha ? -1 : 0x00FFFFFF);
}

/// evaluate_solution's loop for unweighted, non-perceptual errors: each pixel's better neighbour of its
/// projection on the line from colors[0] to colors[n - 1].
/// @param scale     n / squared length of the line
/// @param selectors receives one selector per pixel
/// @return total squared error
inline uint64_t Evaluate(const uint8_t* pixels, uint32_t count, const uint8_t* palette, uint32_t n, bool alpha,
                         float scale, uint8_t* selectors) {
    uint32_t colors[16];
    std::memcpy(colors, palette, n * 4u);
    const __m128i keep = Channels(alpha), zero = _mm_setzero_si128();
    const __m128i low = _mm_unpacklo_epi8(_mm_and_si128(_mm_set1_epi32(static_cast<int>(colors[0])), keep), zero);
    const __m128i high = _mm_unpacklo_epi8(_mm_and_si128(_mm_set1_epi32(static_cast<int>(colors[n - 1])), keep), zero);
    const __m128i axis = _mm_sub_epi16(high, low);
    const __m128 f = _mm_set1_ps(scale), half = _mm_set1_ps(.5f);
    const __m128i first = _mm_set1_epi16(1), last = _mm_set1_epi16(static_cast<short>(n - 1));

    uint64_t total = 0;
    for (uint32_t i = 0; i < count; i += 4) {
        const __m128i texels = LoadTexels(pixels, i, count, keep);
        const __m128 projected = _mm_cvtepi32_ps(Dot(texels, low, axis));
        const __m128i rounded = _mm_cvttps_epi32(_mm_add_ps(_mm_mul_ps(projected, f), half));
        // SSE2 has no 32-bit min/max; the 16-bit saturation keeps the order the clamp needs.
        const __m128i clamped = _mm_min_epi16(_mm_max_epi16(_mm_packs_epi32(rounded, rounded), first), last);
        alignas(16) int32_t upper[4], lower[4];
        const __m128i above = _mm_unpacklo_epi16(clamped, zero);
        const __m128i below = _mm_sub_epi32(above, _mm_set1_epi32(1));
        _mm_store_si128(reinterpret_cast<__m128i*>(upper), above);
        _mm_store_si128(reinterpret_cast<__m128i*>(lower), below);
        const __m128i error0 = Distance(_mm_and_si128(Pick(colors, lower), keep), texels);
        const __m128i error1 = Distance(_mm_and_si128(Pick(colors, upper), keep), texels);
        const __m128i use0 = _mm_cmpgt_epi32(error1, error0);
        alignas(16) int32_t best[4], selector[4];
        _mm_store_si128(reinterpret_cast<__m128i*>(best),
                        _mm_or_si128(_mm_and_si128(use0, error0), _mm_andnot_si128(use0, error1)));
        _mm_store_si128(reinterpret_cast<__m128i*>(selector), _mm_add_epi32(above, use0));
        for (uint32_t k = 0; k < 4 && i + k < count; ++k) {
            total += static_cast<uint32_t>(best[k]);
            selectors[i + k] = static_cast<uint8_t>(selector[k]);
        }
    }
    return total;
}

/// color_cell_compression_est_mode1 and _mode7 for unweighted, non-perceptual errors: the error of a subset
/// quantized along the diagonal of its bounding box.
/// @param weights n interpolation weights of 64ths, n being 8 (mode 1) or 4 (mode 7)
/// @return the error, or a partial sum above `best_so_far` as soon as there is one
inline uint64_t Estimate(const uint8_t* pixels, uint32_t count, const uint32_t* weights, uint32_t n, bool alpha,
                         uint64_t best_so_far) {
    const __m128i keep = Channels(alpha), zero = _mm_setzero_si128();
    __m128i least = _mm_set1_epi32(-1), most = zero;
    for (uint32_t i = 0; i < count; i += 4) {
        const __m128i texels = LoadTexels(pixels, i, count, keep);
        least = _mm_min_epu8(least, texels);
        most = _mm_max_epu8(most, texels);
    }
    least = _mm_min_epu8(least, _mm_shuffle_epi32(least, _MM_SHUFFLE(1, 0, 3, 2)));
    least = _mm_min_epu8(least, _mm_shuffle_epi32(least, _MM_SHUFFLE(2, 3, 0, 1)));
    most = _mm_max_epu8(most, _mm_shuffle_epi32(most, _MM_SHUFFLE(1, 0, 3, 2)));
    most = _mm_max_epu8(most, _mm_shuffle_epi32(most, _MM_SHUFFLE(2, 3, 0, 1)));
    // An empty subset keeps the bounds the scalar code starts from.
    const __m128i low = _mm_unpacklo_epi8(_mm_and_si128(least, keep), zero);
    const __m128i high = _mm_unpacklo_epi8(most, zero);
    const __m128i axis = _mm_sub_epi16(high, low);

    // Two of the n colours per step, and their projections on the diagonal.
    alignas(16) uint32_t colors[8];
    alignas(16) int32_t dots[8];
    for (uint32_t i = 0; i < n; i += 4) {
        const auto lerp = [&](uint32_t a, uint32_t b) {
            const __m128i w = _mm_unpacklo_epi64(_mm_set1_epi16(static_cast<short>(weights[a])),
                                                 _mm_set1_epi16(static_cast<short>(weights[b])));
            const __m128i sum = _mm_add_epi16(_mm_mullo_epi16(low, _mm_sub_epi16(_mm_set1_epi16(64), w)),
                                              _mm_mullo_epi16(high, w));
            return _mm_srli_epi16(_mm_add_epi16(sum, _mm_set1_epi16(32)), 6);
        };
        const __m128i ab = lerp(i, i + 1), cd = lerp(i + 2, i + 3);
        _mm_store_si128(reinterpret_cast<__m128i*>(colors + i), _mm_packus_epi16(ab, cd));
        _mm_store_si128(reinterpret_cast<__m128i*>(dots + i), SumPairs(_mm_madd_epi16(ab, axis), _mm_madd_epi16(cd, axis)));
    }
    __m128i threshold[7];
    for (uint32_t i = 0; i + 1 < n; ++i) {
        threshold[i] = _mm_set1_epi32((dots[i] + dots[i + 1] + 1) >> 1);
    }

    uint64_t total = 0;
    for (uint32_t i = 0; i < count; i += 4) {
        const __m128i texels = LoadTexels(pixels, i, count, keep);
        const __m128i projected = Dot(texels, zero, axis);
        // The thresholds never decrease: the selector is how many of them the projection reaches.
        __m128i selector = _mm_set1_epi32(static_cast<int>(n - 1));
        for (uint32_t t = 0; t + 1 < n; ++t) {
            selector = _mm_add_epi32(selector, _mm_cmpgt_epi32(threshold[t], projected));
        }
        alignas(16) int32_t index[4], error[4];
        _mm_store_si128(reinterpret_cast<__m128i*>(index), selector);
        _mm_store_si128(reinterpret_cast<__m128i*>(error), Distance(Pick(colors, index), texels));
        for (uint32_t k = 0; k < 4 && i + k < count; ++k) {
            total += static_cast<uint32_t>(error[k]);
            if (total > best_so_far) {
                return total;
            }
        }
    }
    return total;
}

inline bool Unweighted(const uint32_t weights[4]) {
    return weights[0] == 1 && weights[1] == 1 && weights[2] == 1 && weights[3] == 1;
}

}  // namespace tessera_bc7enc
#endif  // TESSERA_BC7ENC_SIMD
