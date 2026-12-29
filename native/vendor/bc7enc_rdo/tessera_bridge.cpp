// tessera_bridge.cpp

#include "astc_bridge.h"
#include "atlas_kernel.h"
#include "bc7_colour.h"
#include "bc7f_bridge.h"
#include "bc1_encoder.h"
#include "bc1_punch_through.h"
#include "bc7enc.h"
#include "bc7decomp.h"
#include "frame_kernel.h"
#include "mip_kernel.h"
#include "parallel.h"

#include <cfloat>
#include <cmath>
#include <cstring>
#include <cstdint>
#include <algorithm>
#include <limits>
#include <memory>
#include <mutex>
#include <new>

// Constants and Configuration

/// BC7 is encoded by bc7f (Basis Universal); from preset 2 up each block is also encoded by bc7enc
/// and keeps whichever decodes closer to the source. The two fail on different blocks (bc7enc
/// wins many of the partly transparent ones), so even a light bc7enc pass gains 0.5-1 dB.
/// On the vanilla atlases, preset 4 is above the old bc7enc-only preset 7 and 3-4x faster.
/// Preset 8 is for those who prefer a slower first launch: bc7enc also looks at the partitions it normally
/// skips, the closest is chosen by what can be seen (tessera_bc7f::VisibleError), and it is refined bit by
/// bit. 0.1-0.2 dB above preset 7 on the vanilla atlases, for more than twice its time.
/// Both go by squared error, which lets a grey texel among brown ones come out purple. Blocks whose colours are
/// further off than colour_limit are therefore searched again (tessera_bc7::ImproveColours): about a quarter of
/// the blocks of 16x textures and one in fifty of those of 128x ones, which makes these take a third longer.
struct Bc7encPreset {
    int uber_level;      ///< -1: bc7f alone
    int max_partitions;
    bool exhaustive;     ///< every partition, then tessera_bc7f::RefineBlock
    float colour_limit;  ///< tessera_bc7::ColourError a block may have
    int colour_partitions;
};
constexpr int kMaxPreset = 8;
constexpr Bc7encPreset kBc7encBestOf[kMaxPreset + 1] = {
    {-1, 0, false, FLT_MAX, 0},  // 0: bc7f, partially analytical
    {-1, 0, false, FLT_MAX, 0},  // 1: bc7f, every candidate measured
    {0, 0, false, 32, 2},        // 2
    {0, 8, false, 24, 3},        // 3
    {1, 16, false, 12, 4},       // 4 (default)
    {2, 24, false, 8, 6},        // 5
    {3, 40, false, 6, 8},        // 6
    {6, 64, false, 4, 16},       // 7
    {6, 64, true, 1, 64},        // 8
};
/// Blocks still this far off once searched get four times the partitions.
constexpr float kColourLost = 64;

/// Images below this many blocks (a 128x128 texture) are encoded on the calling thread: animation
/// frames and the small mip levels would spend more on starting threads than on encoding.
constexpr uint64_t kMinBlocksForThreads = 1024;
/// Blocks each thread should have to encode: below this, starting it costs more than it saves.
constexpr uint64_t kBlocksPerThread = 512;

std::once_flag g_encoders_init;

void InitEncoders() {
    std::call_once(g_encoders_init, [] {
        bc7enc_compress_block_init();
    });
}

/// Reads the 4x4 block at (bx, by), its hidden texels bled when asked (tessera_atlas::BleedBlock), with
/// the last row and column repeated for partial edge blocks. The image itself is never changed.
static void ReadBlock(const uint8_t* rgba8, uint32_t width, uint32_t height, uint32_t bx, uint32_t by, bool bleed,
                      uint8_t* block) {
    const uint32_t w = std::min(4u, width - bx * 4u);
    const uint32_t h = std::min(4u, height - by * 4u);
    const uint8_t* corner = rgba8 + (static_cast<uint64_t>(by) * 4u * width + bx * 4u) * 4u;
    for (uint32_t y = 0; y < h; ++y) {
        std::memcpy(block + y * 16u, corner + static_cast<uint64_t>(y) * width * 4u, w * 4u);
    }
    if (bleed) {
        tessera_atlas::BleedBlock(block, w, h);
    }
    for (uint32_t y = 0; y < h; ++y) {
        for (uint32_t x = w; x < 4; ++x) {
            std::memcpy(block + (y * 4u + x) * 4u, block + (y * 4u + w - 1u) * 4u, 4);
        }
    }
    for (uint32_t y = h; y < 4; ++y) {
        std::memcpy(block + y * 16u, block + (h - 1u) * 16u, 16);
    }
}

/// Runs work(next_row) on enough threads for the image. Blocks are independent, so the output is the same
/// whatever the thread count.
template <class Work>
static void ForEachBlockRow(uint32_t blocks_x, uint32_t blocks_y, Work work) {
    const uint64_t total = static_cast<uint64_t>(blocks_x) * blocks_y;
    tessera::ParallelItems(blocks_y, total < kMinBlocksForThreads ? 1u : total / kBlocksPerThread, work);
}

/// Blocks already encoded by one thread. Four in five blocks of a Minecraft atlas are copies of another
/// one (empty space, flat colours, sprites sharing rows), and an encoder gives the same bytes for the
/// same texels, so a repeat is copied instead of encoded: same output, a fraction of the work.
/// Direct-mapped: a collision only costs an encode.
template <uint32_t kBlockBytes>
class BlockMemo {
public:
    /// Entries for an image of this many blocks: small images (animation frames) get a small table.
    explicit BlockMemo(uint64_t blocks) {
        uint32_t size = 16;
        while (size < kMaxEntries && size < blocks) {
            size *= 2;
        }
        shift_ = 64;
        for (uint32_t s = size; s > 1; s /= 2) {
            --shift_;
        }
        entries_.reset(new (std::nothrow) Entry[size]());
    }

    /// Writes the encoded form of `texels` (64 bytes) to `out`, calling encode(out) if it is new.
    template <class Encode>
    void Get(const uint8_t* texels, uint8_t* out, Encode encode) {
        if (entries_ == nullptr) {
            encode(out);
            return;
        }
        uint64_t words[8];
        std::memcpy(words, texels, 64);
        uint64_t hash = 0;
        for (uint64_t word : words) {
            hash = (hash ^ word) * 0x9E3779B97F4A7C15ull;
            hash ^= hash >> 32;
        }
        Entry& entry = entries_[(hash * 0x9E3779B97F4A7C15ull) >> shift_];
        if (entry.used && std::memcmp(entry.texels, texels, 64) == 0) {
            std::memcpy(out, entry.blocks, kBlockBytes);
            return;
        }
        encode(out);
        std::memcpy(entry.texels, texels, 64);
        std::memcpy(entry.blocks, out, kBlockBytes);
        entry.used = 1;
    }

private:
    static constexpr uint32_t kMaxEntries = 2048;

    struct Entry {
        uint8_t texels[64];
        uint8_t blocks[kBlockBytes];
        uint8_t used;
    };

    std::unique_ptr<Entry[]> entries_;
    unsigned shift_;
};

// Core Encoding Implementation

/// Encodes straight into a caller-owned buffer: no output allocation, no
/// second copy on the Java side.
///
/// @param bleed  give fully transparent texels their block's visible colour first
/// @return bytes written, -1 on invalid input, or
///         -(required size) - 2 if out_capacity is too small.
static int64_t EncodeInto(
    const uint8_t* rgba8,
    uint32_t width,
    uint32_t height,
    int32_t quality_preset,
    bool bc7,
    bool bleed,
    uint8_t* out,
    uint64_t out_capacity
) {
    if (rgba8 == nullptr || out == nullptr || width == 0 || height == 0) {
        return -1;
    }
    const uint32_t blocks_x = (width + 3u) / 4u;
    const uint32_t blocks_y = (height + 3u) / 4u;
    const uint32_t block_bytes = bc7 ? 16u : 8u;
    const uint64_t size = static_cast<uint64_t>(blocks_x) * blocks_y * block_bytes;
    if (size > out_capacity) {
        return -static_cast<int64_t>(size) - 2;
    }
    InitEncoders();
    const int preset = std::max(0, std::min(kMaxPreset, quality_preset));

    if (!bc7) {
        ForEachBlockRow(blocks_x, blocks_y, [&](auto next_row) {
            BlockMemo<8> memo(size / 8u);
            uint8_t block[64];
            for (uint32_t by; (by = next_row()) < blocks_y;) {
                for (uint32_t bx = 0; bx < blocks_x; ++bx) {
                    ReadBlock(rgba8, width, height, bx, by, bleed, block);
                    memo.Get(block, out + (static_cast<uint64_t>(by) * blocks_x + bx) * 8u, [&](uint8_t* dst) {
                        tessera_bc1::EncodeBlock(preset, block, dst);
                    });
                }
            }
        });
        return static_cast<int64_t>(size);
    }

    const uint32_t flags = tessera_bc7f::FlagsForPreset(preset);
    const Bc7encPreset& second = kBc7encBestOf[preset];
    const bool best_of = second.uber_level >= 0;
    bc7enc_compress_block_params bc7enc_params;
    bc7enc_compress_block_params_init(&bc7enc_params);
    if (best_of) {
        bc7enc_compress_block_params_init_linear_weights(&bc7enc_params);
        bc7enc_params.m_uber_level = static_cast<uint32_t>(second.uber_level);
        bc7enc_params.m_max_partitions = static_cast<uint32_t>(second.max_partitions);
    }
    bc7enc_compress_block_params every_partition = bc7enc_params;
    every_partition.m_mode17_partition_estimation_filterbank = false;
    ForEachBlockRow(blocks_x, blocks_y, [&](auto next_row) {
        BlockMemo<16> memo(size / 16u);
        uint8_t block[64];
        for (uint32_t by; (by = next_row()) < blocks_y;) {
            for (uint32_t bx = 0; bx < blocks_x; ++bx) {
                ReadBlock(rgba8, width, height, bx, by, bleed, block);
                memo.Get(block, out + (static_cast<uint64_t>(by) * blocks_x + bx) * 16u, [&](uint8_t* dst) {
                    tessera_bc7f::EncodeBlock(dst, block, flags);
                    if (!best_of) {
                        return;
                    }
                    const auto measure = second.exhaustive ? tessera_bc7f::VisibleError : tessera_bc7f::BlockError;
                    uint32_t error = measure(dst, block);
                    auto keep_closer = [&](const bc7enc_compress_block_params& params) {
                        if (error == 0) {
                            return; // exact already: another opinion cannot be closer
                        }
                        uint8_t alternative[16];
                        bc7enc_compress_block(alternative, block, &params);
                        const uint32_t alternative_error = measure(alternative, block);
                        if (alternative_error < error) {
                            std::memcpy(dst, alternative, 16);
                            error = alternative_error;
                        }
                    };
                    keep_closer(bc7enc_params);
                    if (second.exhaustive) {
                        keep_closer(every_partition);
                        tessera_bc7f::RefineBlock(dst, block);
                    }
                    float colour = error == 0 ? 0 : tessera_bc7::ColourError(dst, block);
                    if (colour > second.colour_limit) {
                        colour = tessera_bc7::ImproveColours(dst, block, colour, second.colour_partitions);
                        if (colour > kColourLost && second.colour_partitions < 64) {
                            tessera_bc7::ImproveColours(dst, block, colour, second.colour_partitions * 4);
                        }
                    }
                });
            }
        }
    });
    return static_cast<int64_t>(size);
}

// JNI entry points
//
// JNI rather than java.lang.foreign: FFM is preview-only on Java 21 (the
// runtime Minecraft 1.21.1 ships), so it would not load for players without
// --enable-preview. JNI works on every JDK with no flags, and with direct
// ByteBuffers on both sides nothing is copied across the boundary.

#include <jni.h>

/// Bumped on any signature/semantics change; checked by JniCompressionBackend
/// so a stale library in the extraction cache is rejected instead of misbehaving.
static constexpr jint kTesseraJniAbiVersion = 5;

/// Ints per sprite in the `places` array of the sprite entry points: x, y, width, height, padding, stride.
static constexpr jsize kPlaceInts = 6;

static bool DirectRead(JNIEnv* env, jobject buf, const uint8_t*& ptr, uint64_t& cap) {
    if (buf == nullptr) {
        return false;
    }
    void* addr = env->GetDirectBufferAddress(buf);
    const jlong size = env->GetDirectBufferCapacity(buf);
    if (addr == nullptr || size < 0) {
        return false;
    }
    ptr = static_cast<const uint8_t*>(addr);
    cap = static_cast<uint64_t>(size);
    return true;
}

static bool DirectWrite(JNIEnv* env, jobject buf, uint8_t*& ptr, uint64_t& cap) {
    const uint8_t* ro = nullptr;
    if (!DirectRead(env, buf, ro, cap)) {
        return false;
    }
    ptr = const_cast<uint8_t*>(ro);
    return true;
}

/// Reads the sprites Java describes; nullptr if any of them makes no sense (a closed image, a bad size, OOM).
static std::unique_ptr<tessera_atlas::Sprite[]> ReadSprites(
    JNIEnv* env, jlongArray addresses, jintArray places, size_t& out_count
) {
    out_count = 0;
    if (addresses == nullptr || places == nullptr) {
        return nullptr;
    }
    const jsize count = env->GetArrayLength(addresses);
    if (count <= 0 || count > std::numeric_limits<jsize>::max() / kPlaceInts
        || env->GetArrayLength(places) != count * kPlaceInts) {
        return nullptr;
    }
    const size_t n = static_cast<size_t>(count);
    std::unique_ptr<jlong[]> address(new (std::nothrow) jlong[n]);
    std::unique_ptr<jint[]> place(new (std::nothrow) jint[n * kPlaceInts]);
    std::unique_ptr<tessera_atlas::Sprite[]> sprites(new (std::nothrow) tessera_atlas::Sprite[n]);
    if (address == nullptr || place == nullptr || sprites == nullptr) {
        return nullptr;
    }
    env->GetLongArrayRegion(addresses, 0, count, address.get());
    env->GetIntArrayRegion(places, 0, count * kPlaceInts, place.get());
    for (size_t i = 0; i < n; ++i) {
        const jint* p = &place[i * kPlaceInts];
        if (address[i] == 0 || p[2] <= 0 || p[3] <= 0 || p[4] < 0 || p[5] < p[2]) {
            return nullptr;
        }
        sprites[i] = {reinterpret_cast<const uint8_t*>(static_cast<uintptr_t>(address[i])),
                      p[5], p[0], p[1], p[2], p[3], p[4]};
    }
    out_count = n;
    return sprites;
}

extern "C" {

JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeAbiVersion(JNIEnv*, jclass) {
    return kTesseraJniAbiVersion;
}

/// @param src  direct ByteBuffer, RGBA8 at its base address (Java passes a slice)
/// @param bleed  give fully transparent texels their block's visible colour before encoding (src stays as it is)
/// @param dst  direct ByteBuffer receiving BC blocks at its base address
/// @return bytes written, -1 on failure, or -(required) - 2 if dst is too small
JNIEXPORT jlong JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeCompress(
    JNIEnv* env, jclass, jobject src, jint width, jint height, jint quality, jboolean bc7, jboolean bleed,
    jobject dst
) {
    const uint8_t* in = nullptr;
    uint8_t* out = nullptr;
    uint64_t in_capacity = 0, out_capacity = 0;
    // Bounds are re-checked here, not trusted from Java: an undersized input
    // would otherwise be an out-of-bounds native read.
    if (width <= 0 || height <= 0 || !DirectRead(env, src, in, in_capacity) || !DirectWrite(env, dst, out, out_capacity)
        || in_capacity < static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u) {
        return -1;
    }
    return static_cast<jlong>(EncodeInto(in, static_cast<uint32_t>(width), static_cast<uint32_t>(height),
                                         quality, bc7 == JNI_TRUE, bleed == JNI_TRUE, out, out_capacity));
}

/// Digest of an atlas's sprites (tessera_atlas::DigestSprites).
/// @param addresses  each sprite's first texel, RGBA8 in native memory
/// @param places     kPlaceInts ints per sprite
/// @param digest     receives the 128-bit digest
/// @return the alpha class (AtlasFormats.Alpha's ordinal), or -1 on bad arguments
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeDigestSprites(
    JNIEnv* env, jclass, jlongArray addresses, jintArray places, jlongArray digest
) {
    size_t count = 0;
    const auto sprites = ReadSprites(env, addresses, places, count);
    if (sprites == nullptr || count == 0 || digest == nullptr || env->GetArrayLength(digest) != 2) {
        return -1;
    }
    uint64_t hash[2];
    const tessera_atlas::Alpha alpha = tessera_atlas::DigestSprites(sprites.get(), count, hash);
    if (alpha < 0) {
        return -1;
    }
    const jlong out[2] = {static_cast<jlong>(hash[0]), static_cast<jlong>(hash[1])};
    env->SetLongArrayRegion(digest, 0, 2, out);
    return alpha;
}

/// Copies the sprites into an atlas (tessera_atlas::AssembleSprites).
/// @param dst  direct ByteBuffer whose first width * height * 4 bytes are the atlas
/// @return 0 on success, -1 on bad arguments
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeAssembleSprites(
    JNIEnv* env, jclass, jlongArray addresses, jintArray places, jobject dst, jint width, jint height
) {
    uint8_t* out = nullptr;
    uint64_t capacity = 0;
    if (width <= 0 || height <= 0 || !DirectWrite(env, dst, out, capacity)
        || capacity < static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u) {
        return -1;
    }
    size_t count = 0;
    const auto sprites = ReadSprites(env, addresses, places, count);
    if (sprites == nullptr || count == 0) {
        return -1;
    }
    tessera_atlas::AssembleSprites(sprites.get(), count, out, width, height);
    return 0;
}

/// Fills in the mip levels of a chain whose base level is in place (tessera_atlas::BuildMipChain).
/// @param chain   direct ByteBuffer holding every level, one after the other
/// @param levels  how many, the base included
/// @return 0 on success, -1 on bad arguments
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeBuildMipChain(
    JNIEnv* env, jclass, jobject chain, jint width, jint height, jint levels
) {
    uint8_t* texels = nullptr;
    uint64_t capacity = 0;
    if (width <= 0 || height <= 0 || levels <= 0 || levels > 32 || !DirectWrite(env, chain, texels, capacity)) {
        return -1;
    }
    const uint64_t need = tessera_atlas::ChainBytes(static_cast<uint32_t>(width), static_cast<uint32_t>(height), levels);
    if (need == std::numeric_limits<uint64_t>::max() || capacity < need) {
        return -1;
    }
    tessera_atlas::BuildMipChain(texels, static_cast<uint32_t>(width), static_cast<uint32_t>(height), levels);
    return 0;
}

/// Fills in the mip levels of a sprite's image (tessera_mips::FilterSprite).
/// @param levels  address of each level's RGBA8 texels; only the first one's are there yet
/// @param layout  width and height of the image, width and height of one frame, and what to do:
///                1 keeps the coverage of cutout images, 2 colours the base level's invisible texels
/// @param weights of the filter's taps, from the centre outwards
/// @param linear  direct buffer of 256 floats: sRGB bytes in linear light
/// @param encoded direct buffer of kEncodeSteps bytes: and back
/// @return 0 on success, -1 on bad arguments or without memory
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeFilterSprite(
    JNIEnv* env, jclass, jlongArray levels, jintArray layout, jfloatArray weights, jobject linear, jobject encoded
) {
    if (levels == nullptr || layout == nullptr || weights == nullptr || linear == nullptr || encoded == nullptr
        || env->GetArrayLength(layout) != 5) {
        return -1;
    }
    const jsize count = env->GetArrayLength(levels), taps = env->GetArrayLength(weights);
    const auto* to_linear = static_cast<const float*>(env->GetDirectBufferAddress(linear));
    const auto* to_bytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(encoded));
    const jlong linear_cap = env->GetDirectBufferCapacity(linear);
    const jlong encoded_cap = env->GetDirectBufferCapacity(encoded);
    if (count < 2 || count > tessera_mips::kMaxLevels || taps < 1 || taps > tessera_mips::kMaxTaps
        || to_linear == nullptr || to_bytes == nullptr || linear_cap < 256
        || encoded_cap < tessera_mips::kEncodeSteps) {
        return -1;
    }
    jint l[5];
    jlong addresses[tessera_mips::kMaxLevels];
    jfloat weight[tessera_mips::kMaxTaps];
    env->GetIntArrayRegion(layout, 0, 5, l);
    env->GetLongArrayRegion(levels, 0, count, addresses);
    env->GetFloatArrayRegion(weights, 0, taps, weight);
    const jint unit = 1 << (count - 1);
    if (l[0] <= 0 || l[1] <= 0 || l[2] <= 0 || l[3] <= 0 || l[2] > l[0] || l[3] > l[1]
        || l[0] % unit != 0 || l[1] % unit != 0 || l[2] % unit != 0 || l[3] % unit != 0) {
        return -1;
    }
    uint8_t* texels[tessera_mips::kMaxLevels];
    for (jsize i = 0; i < count; ++i) {
        if (addresses[i] == 0) {
            return -1;
        }
        texels[i] = reinterpret_cast<uint8_t*>(static_cast<uintptr_t>(addresses[i]));
    }
    const tessera_mips::Image image{texels, count, l[0], l[1], l[2], l[3]};
    const tessera_mips::Options options{weight, taps, (l[4] & 1) != 0, (l[4] & 2) != 0};
    return tessera_mips::FilterSprite(image, options, {to_linear, to_bytes}) ? 0 : -1;
}

/// Gives an opaque BC1 encode one-bit alpha, in place (tessera_bc1::PunchThrough).
/// @param rgba    direct ByteBuffer, the image as RGBA8
/// @param blocks  direct ByteBuffer, its opaque BC1 blocks
/// @return PSNR of the visible texels, or -1 on bad arguments
JNIEXPORT jdouble JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativePunchThrough(
    JNIEnv* env, jclass, jobject rgba, jint width, jint height, jobject blocks
) {
    const uint8_t* texels = nullptr;
    uint8_t* out = nullptr;
    uint64_t in_capacity = 0, out_capacity = 0;
    if (width <= 0 || height <= 0 || !DirectRead(env, rgba, texels, in_capacity)
        || !DirectWrite(env, blocks, out, out_capacity)) {
        return -1.0;
    }
    const uint64_t need = ((static_cast<uint64_t>(width) + 3u) / 4u) * ((static_cast<uint64_t>(height) + 3u) / 4u) * 8u;
    if (in_capacity < static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u || out_capacity < need) {
        return -1.0;
    }
    return tessera_bc1::PunchThrough(texels, static_cast<uint32_t>(width), static_cast<uint32_t>(height), out);
}

/// Builds frames of an animated sprite (tessera_frames::BuildFrames).
/// @param image    direct ByteBuffer of the sprite's image at one mip level, stride * image_height RGBA8 texels
/// @param map_x    per region column, its offset from a frame's left edge; map_y the same per row
/// @param corners  per frame: x, y of the frame shown and x, y of the next one
/// @param weights  per frame: how much of the next one, or negative for none
/// @param dst      direct ByteBuffer receiving the frames, one after the other
/// @param hashes   receives each frame's content hash
/// @return 0 on success, -1 on bad arguments (a frame outside the image included)
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeBuildFrames(
    JNIEnv* env, jclass, jobject image, jint stride, jint image_height, jintArray map_x, jintArray map_y,
    jintArray corners, jdoubleArray weights, jint blend, jlong seed, jobject dst, jlongArray hashes
) {
    const uint8_t* texels = nullptr;
    uint8_t* out = nullptr;
    uint64_t in_capacity = 0, out_capacity = 0;
    if (stride <= 0 || image_height <= 0 || map_x == nullptr || map_y == nullptr || corners == nullptr
        || weights == nullptr || hashes == nullptr || blend < 0 || blend > tessera_frames::kShader
        || !DirectRead(env, image, texels, in_capacity) || !DirectWrite(env, dst, out, out_capacity)) {
        return -1;
    }
    const jsize width = env->GetArrayLength(map_x), height = env->GetArrayLength(map_y);
    const jsize count = env->GetArrayLength(weights);
    if (width <= 0 || height <= 0 || count <= 0 || count > std::numeric_limits<jsize>::max() / 4
        || env->GetArrayLength(corners) != count * 4 || env->GetArrayLength(hashes) < count) {
        return -1;
    }
    const uint64_t in_texels = static_cast<uint64_t>(stride) * static_cast<uint64_t>(image_height);
    const uint64_t frame_texels = static_cast<uint64_t>(width) * static_cast<uint64_t>(height);
    if (in_texels > in_capacity / 4u || frame_texels > out_capacity / 4u
        || static_cast<uint64_t>(count) > (out_capacity / 4u) / frame_texels) {
        return -1;
    }
    const size_t w_n = static_cast<size_t>(width), h_n = static_cast<size_t>(height), c_n = static_cast<size_t>(count);
    std::unique_ptr<jint[]> raw_cols(new (std::nothrow) jint[w_n]);
    std::unique_ptr<jint[]> raw_rows(new (std::nothrow) jint[h_n]);
    std::unique_ptr<int32_t[]> cols(new (std::nothrow) int32_t[w_n]);
    std::unique_ptr<int32_t[]> rows(new (std::nothrow) int32_t[h_n]);
    std::unique_ptr<jint[]> corner(new (std::nothrow) jint[c_n * 4u]);
    std::unique_ptr<jdouble[]> weight(new (std::nothrow) jdouble[c_n]);
    std::unique_ptr<tessera_frames::Frame[]> frames(new (std::nothrow) tessera_frames::Frame[c_n]);
    std::unique_ptr<uint64_t[]> hash(new (std::nothrow) uint64_t[c_n]);
    std::unique_ptr<jlong[]> jhashes(new (std::nothrow) jlong[c_n]);
    if (!raw_cols || !raw_rows || !cols || !rows || !corner || !weight || !frames || !hash || !jhashes) {
        return -1;
    }
    env->GetIntArrayRegion(map_x, 0, width, raw_cols.get());
    env->GetIntArrayRegion(map_y, 0, height, raw_rows.get());
    env->GetIntArrayRegion(corners, 0, count * 4, corner.get());
    env->GetDoubleArrayRegion(weights, 0, count, weight.get());
    int32_t last_x = 0, last_y = 0;
    for (size_t i = 0; i < w_n; ++i) {
        const int32_t v = static_cast<int32_t>(raw_cols[i]);
        if (v < 0 || v >= stride) {
            return -1;
        }
        cols[i] = v;
        last_x = std::max(last_x, v);
    }
    for (size_t i = 0; i < h_n; ++i) {
        const int32_t v = static_cast<int32_t>(raw_rows[i]);
        if (v < 0 || v >= image_height) {
            return -1;
        }
        rows[i] = v;
        last_y = std::max(last_y, v);
    }
    auto inside = [&](jint x, jint y) {
        return x >= 0 && y >= 0 && x < stride - last_x && y < image_height - last_y;
    };
    for (size_t i = 0; i < c_n; ++i) {
        const jint* c = &corner[i * 4u];
        const double w = static_cast<double>(weight[i]);
        // What is no number is none for BuildFrames, which can tell: this file is compiled with -ffast-math.
        if (!inside(c[0], c[1]) || (w >= 0.0 && (w > 1.0 || !inside(c[2], c[3])))) {
            return -1;
        }
        frames[i] = {static_cast<int32_t>(c[0]), static_cast<int32_t>(c[1]),
                     static_cast<int32_t>(c[2]), static_cast<int32_t>(c[3]), w};
    }
    const tessera_frames::Region region{texels, static_cast<int32_t>(stride), static_cast<int32_t>(width),
                                        static_cast<int32_t>(height), cols.get(), rows.get()};
    tessera_frames::BuildFrames(region, frames.get(), c_n, static_cast<tessera_frames::Blend>(blend),
                                static_cast<uint64_t>(seed), out, hash.get());
    for (size_t i = 0; i < c_n; ++i) {
        jhashes[i] = static_cast<jlong>(hash[i]);
    }
    env->SetLongArrayRegion(hashes, 0, count, jhashes.get());
    return 0;
}

/// Bleeds an image in place (tessera_atlas::BleedImage).
/// @return 0 on success, -1 on bad arguments
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeBleed(
    JNIEnv* env, jclass, jobject rgba, jint width, jint height
) {
    uint8_t* texels = nullptr;
    uint64_t capacity = 0;
    if (width <= 0 || height <= 0 || !DirectWrite(env, rgba, texels, capacity)
        || capacity < static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u) {
        return -1;
    }
    tessera_atlas::BleedImage(texels, static_cast<uint32_t>(width), static_cast<uint32_t>(height));
    return 0;
}

/// Decodes BC7 blocks back to RGBA8 (the round trip the self-test checks).
/// @param src  direct ByteBuffer of BC7 blocks, row-major, 16 bytes each
/// @param dst  direct ByteBuffer receiving width * height RGBA8 texels
/// @return 0 on success, -1 on bad arguments or an block the decoder rejects
JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeDecompressBc7(
    JNIEnv* env, jclass, jobject src, jint width, jint height, jobject dst
) {
    const uint8_t* in = nullptr;
    uint8_t* out = nullptr;
    uint64_t in_capacity = 0, out_capacity = 0;
    if (width <= 0 || height <= 0 || !DirectRead(env, src, in, in_capacity) || !DirectWrite(env, dst, out, out_capacity)) {
        return -1;
    }
    const uint64_t blocks_x = (static_cast<uint64_t>(width) + 3u) / 4u;
    const uint64_t blocks_y = (static_cast<uint64_t>(height) + 3u) / 4u;
    const uint64_t need_in = blocks_x * blocks_y * 16u;
    const uint64_t need_out = static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u;
    if (in_capacity < need_in || out_capacity < need_out) {
        return -1;
    }
    for (uint64_t by = 0; by < blocks_y; ++by) {
        for (uint64_t bx = 0; bx < blocks_x; ++bx) {
            bc7decomp::color_rgba texels[16];
            if (!bc7decomp::unpack_bc7(in + (by * blocks_x + bx) * 16u, texels)) {
                return -1;
            }
            // Partial blocks at the right and bottom edges are cropped.
            for (uint64_t ty = 0; ty < 4 && by * 4u + ty < static_cast<uint64_t>(height); ++ty) {
                for (uint64_t tx = 0; tx < 4 && bx * 4u + tx < static_cast<uint64_t>(width); ++tx) {
                    const uint64_t x = bx * 4u + tx;
                    const uint64_t y = by * 4u + ty;
                    std::memcpy(out + (y * static_cast<uint64_t>(width) + x) * 4u,
                                texels[ty * 4u + tx].m_comps, 4);
                }
            }
        }
    }
    return 0;
}


JNIEXPORT jlong JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeCompressAstc(
    JNIEnv* env, jclass, jobject src, jint width, jint height, jint block_w, jint block_h, jint quality, jobject dst
) {
    const uint8_t* in = nullptr;
    uint8_t* out = nullptr;
    uint64_t in_capacity = 0, out_capacity = 0;
    // Re-checked here, not trusted from Java: an undersized input would be an out-of-bounds native read.
    if (width <= 0 || height <= 0 || block_w < 4 || block_h < 4 || block_w > 12 || block_h > 12
        || !DirectRead(env, src, in, in_capacity) || !DirectWrite(env, dst, out, out_capacity)
        || in_capacity < static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u) {
        return -1;
    }
    return static_cast<jlong>(tessera_astc::Compress(
        in, static_cast<uint32_t>(width), static_cast<uint32_t>(height), static_cast<uint32_t>(block_w),
        static_cast<uint32_t>(block_h), quality, out, out_capacity));
}

JNIEXPORT jint JNICALL
Java_net_bichal_mods_tessera_compress_backend_JniCompressionBackend_nativeDecompressAstc(
    JNIEnv* env, jclass, jobject src, jint width, jint height, jint block_w, jint block_h, jobject dst
) {
    const uint8_t* in = nullptr;
    uint8_t* out = nullptr;
    uint64_t in_capacity = 0, out_capacity = 0;
    if (width <= 0 || height <= 0 || block_w < 4 || block_h < 4 || block_w > 12 || block_h > 12
        || !DirectRead(env, src, in, in_capacity) || !DirectWrite(env, dst, out, out_capacity)) {
        return -1;
    }
    const uint64_t blocks_x = (static_cast<uint64_t>(width) + static_cast<uint64_t>(block_w) - 1u) / static_cast<uint64_t>(block_w);
    const uint64_t blocks_y = (static_cast<uint64_t>(height) + static_cast<uint64_t>(block_h) - 1u) / static_cast<uint64_t>(block_h);
    const uint64_t need_in = blocks_x * blocks_y * 16u;
    const uint64_t need_out = static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4u;
    if (in_capacity < need_in || out_capacity < need_out) {
        return -1;
    }
    return tessera_astc::Decompress(in, need_in, static_cast<uint32_t>(width), static_cast<uint32_t>(height),
                                    static_cast<uint32_t>(block_w), static_cast<uint32_t>(block_h), out);
}

}  // extern "C"
