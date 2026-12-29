// astc_bridge.cpp

#include "astc_bridge.h"
#include "parallel.h"

#include "astcenc.h"

#include <algorithm>
#include <memory>
#include <mutex>
#include <new>
#include <thread>
#include <utility>
#include <vector>

namespace tessera_astc {

namespace {

/// astcenc's 0-100 quality for each Tessera preset, 0 (fastest) to 8. The default, 4, is astcenc's "fast": on
/// Minecraft's textures "medium" (60) takes two to three times as long for half a decibel more, and the step from "fastest"
/// (0) is worth two. 98 and 100 are "thorough" and "exhaustive".
constexpr float kQuality[9] = {0.0f, 2.5f, 5.0f, 7.5f, 10.0f, 25.0f, 60.0f, 98.0f, 100.0f};

/// Blocks each thread should have to encode (a block takes some microseconds).
constexpr uint64_t kBlocksPerThread = 64;
/// Upper bound on worker threads per ASTC call so task storage lives on the stack with no throwing allocations.
constexpr unsigned kMaxThreads = 128;

constexpr astcenc_swizzle kIdentity = {ASTCENC_SWZ_R, ASTCENC_SWZ_G, ASTCENC_SWZ_B, ASTCENC_SWZ_A};

struct ContextDeleter {
    void operator()(astcenc_context* context) const { astcenc_context_free(context); }
};
using Context = std::unique_ptr<astcenc_context, ContextDeleter>;

Context NewContext(uint32_t block_w, uint32_t block_h, int preset, unsigned threads) {
    astcenc_config config;
    astcenc_context* context = nullptr;
    if (astcenc_config_init(ASTCENC_PRF_LDR, block_w, block_h, 1, kQuality[preset], 0, &config) != ASTCENC_SUCCESS
        || astcenc_context_alloc(&config, threads, &context, nullptr) != ASTCENC_SUCCESS) {
        return nullptr;
    }
    return Context(context);
}

/// Contexts for one thread that nobody is using. Making one takes milliseconds, over ten times what a frame of an
/// animation takes to encode, so those of small images are kept for the next one.
class IdleContexts {
public:
    Context Take(uint32_t block_w, uint32_t block_h, int preset) {
        {
            const std::lock_guard<std::mutex> lock(mutex_);
            for (Entry& entry : entries_) {
                if (entry.context && entry.block_w == block_w && entry.block_h == block_h && entry.preset == preset) {
                    return std::move(entry.context);
                }
            }
        }
        return NewContext(block_w, block_h, preset, 1);
    }

    void Give(Context context, uint32_t block_w, uint32_t block_h, int preset) {
        const std::lock_guard<std::mutex> lock(mutex_);
        Entry* const empty = std::find_if(entries_, entries_ + kKept, [](const Entry& kept) { return !kept.context; });
        // Where all are taken, the one that was there longest goes.
        Entry& entry = empty != entries_ + kKept ? *empty : entries_[next_++ % kKept];
        entry.context.swap(context);
        entry.block_w = block_w;
        entry.block_h = block_h;
        entry.preset = preset;
    }

private:
    static constexpr unsigned kKept = 4;

    struct Entry {
        Context context;
        uint32_t block_w = 0, block_h = 0;
        int preset = 0;
    };

    std::mutex mutex_;
    Entry entries_[kKept];
    unsigned next_ = 0;
};

IdleContexts* Idle() {
    static IdleContexts* idle = new (std::nothrow) IdleContexts(); // never freed: threads of the game may outlive static objects
    return idle;
}

struct CompressTask {
    astcenc_context* context;
    astcenc_image* image;
    uint8_t* out;
    uint64_t out_size;
    unsigned index;
    astcenc_error status;
};

void CompressWorker(void* raw) {
    auto* task = static_cast<CompressTask*>(raw);
    task->status = astcenc_compress_image(task->context, task->image, &kIdentity, task->out, task->out_size, task->index);
}

}  // namespace

int64_t Compress(const uint8_t* rgba, uint32_t width, uint32_t height, uint32_t block_w, uint32_t block_h,
                 int quality_preset, uint8_t* out, uint64_t out_capacity) {
    if (rgba == nullptr || out == nullptr || width == 0 || height == 0
        || block_w < 4 || block_h < 4 || block_w > 12 || block_h > 12) {
        return -1;
    }
    const uint64_t blocks_x = (static_cast<uint64_t>(width) + block_w - 1u) / block_w;
    const uint64_t blocks_y = (static_cast<uint64_t>(height) + block_h - 1u) / block_h;
    const uint64_t out_size = blocks_x * blocks_y * 16u;
    if (out_capacity < out_size) {
        return -1;
    }
    const int preset = std::max(0, std::min(8, quality_preset));

    // No more than the machine has cores, and only as many as the image keeps busy: astcenc allocates
    // working memory for each.
    const unsigned hardware = std::max(1u, std::min(kMaxThreads, std::thread::hardware_concurrency()));
    const unsigned threads = static_cast<unsigned>(
        std::max<uint64_t>(1u, std::min<uint64_t>(hardware, blocks_x * blocks_y / kBlocksPerThread)));
    IdleContexts* idle = Idle();
    Context context = (threads == 1 && idle != nullptr) ? idle->Take(block_w, block_h, preset)
                                                        : NewContext(block_w, block_h, preset, threads);
    if (!context) {
        return -1;
    }

    void* slice = const_cast<uint8_t*>(rgba);
    astcenc_image image{width, height, 1, ASTCENC_TYPE_U8, &slice};

    CompressTask tasks[kMaxThreads];
    for (unsigned i = 0; i < threads; ++i) {
        tasks[i] = {context.get(), &image, out, out_size, i, ASTCENC_SUCCESS};
    }
    std::vector<std::thread> workers;
    for (unsigned i = 1; i < threads; ++i) {
        if (!tessera::StartThread(workers, &CompressWorker, &tasks[i])) {
            break; // astcenc hands its blocks to the threads that ask for them
        }
    }
    tasks[0].status = astcenc_compress_image(context.get(), &image, &kIdentity, out, out_size, 0);
    for (std::thread& worker : workers) {
        worker.join();
    }
    for (unsigned i = 0; i < threads; ++i) {
        if (tasks[i].status != ASTCENC_SUCCESS) {
            return -1;
        }
    }
    if (threads == 1 && idle != nullptr && astcenc_compress_reset(context.get()) == ASTCENC_SUCCESS) {
        idle->Give(std::move(context), block_w, block_h, preset);
    }
    return static_cast<int64_t>(out_size);
}

int Decompress(const uint8_t* blocks, uint64_t blocks_len, uint32_t width, uint32_t height,
               uint32_t block_w, uint32_t block_h, uint8_t* rgba_out) {
    if (blocks == nullptr || rgba_out == nullptr || width == 0 || height == 0
        || block_w < 4 || block_h < 4 || block_w > 12 || block_h > 12) {
        return -1;
    }
    astcenc_config config;
    if (astcenc_config_init(ASTCENC_PRF_LDR, block_w, block_h, 1, 0.0f, ASTCENC_FLG_DECOMPRESS_ONLY, &config)
        != ASTCENC_SUCCESS) {
        return -1;
    }
    astcenc_context* raw = nullptr;
    if (astcenc_context_alloc(&config, 1, &raw, nullptr) != ASTCENC_SUCCESS) {
        return -1;
    }
    const Context context(raw);

    void* slice = rgba_out;
    astcenc_image image{width, height, 1, ASTCENC_TYPE_U8, &slice};
    return astcenc_decompress_image(context.get(), blocks, blocks_len, &image, &kIdentity, 0) == ASTCENC_SUCCESS
        ? 0 : -1;
}

}  // namespace tessera_astc
