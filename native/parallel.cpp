// parallel.cpp: the one file of the bridge built with C++ exceptions, see parallel.h.
#include "parallel.h"

namespace tessera {

bool StartThread(std::vector<std::thread>& threads, const std::function<void()>& body) {
    try {
        threads.emplace_back(body);
        return true;
    } catch (...) {
        return false;
    }
}

}  // namespace tessera
