// parallel.cpp: the one file of the bridge built with C++ exceptions, see parallel.h.
#include "parallel.h"

namespace tessera {

bool StartThread(std::vector<std::thread>& threads, void (*entry)(void*), void* context) {
    try {
        threads.emplace_back(entry, context);
        return true;
    } catch (...) {
        return false;
    }
}

}  // namespace tessera
