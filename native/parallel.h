// parallel.h: splits one image's work over the machine's cores.
#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <thread>
#include <vector>

namespace tessera {

/// Adds a thread running `entry(context)`, or returns false when the system gives no more (a limit on
/// threads, no memory). Both vector growth and std::thread creation run inside parallel.cpp with C++
/// exceptions enabled so allocation or OS failures never abort the JVM.
bool StartThread(std::vector<std::thread>& threads, void (*entry)(void*), void* context);

/// Runs work(next) on up to `max_threads` threads, the calling one included. next() hands out the items
/// 0, 1, ... one at a time and returns `items` once none is left. Items may differ a lot in cost (an
/// atlas has busy and empty areas): fixed shares would leave threads waiting for the busiest one.
template <class Work>
void ParallelItems(uint32_t items, uint64_t max_threads, Work work) {
    std::atomic<uint32_t> counter{0};
    auto next = [&]() -> uint32_t {
        return std::min(counter.fetch_add(1, std::memory_order_relaxed), items);
    };
    const unsigned hardware = std::max(1u, std::thread::hardware_concurrency());
    const unsigned threads = static_cast<unsigned>(
        std::max<uint64_t>(1, std::min<uint64_t>({hardware, items, max_threads})));
    struct Context {
        Work& work;
        decltype(next)& next_item;
    };
    Context context{work, next};
    auto run = [](void* raw) {
        auto* c = static_cast<Context*>(raw);
        c->work(c->next_item);
    };
    std::vector<std::thread> workers;
    for (unsigned i = 1; i < threads; ++i) {
        if (!StartThread(workers, run, &context)) {
            break; // the ones there are share out all the items
        }
    }
    work(next);
    for (std::thread& worker : workers) {
        worker.join();
    }
}

}  // namespace tessera
