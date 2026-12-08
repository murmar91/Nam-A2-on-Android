#include "MmapPolicy.h"

#include <dlfcn.h>

namespace engine {

namespace {
using GetPolicy = int32_t (*)(int32_t deviceType, int32_t direction);

GetPolicy api() {
    static const GetPolicy f = [] {
        void* h = dlopen("libaaudio.so", RTLD_NOW | RTLD_NODELETE);
        if (!h) return static_cast<GetPolicy>(nullptr);
        return reinterpret_cast<GetPolicy>(dlsym(h, "AAudio_getPlatformMMapExclusivePolicy"));
    }();
    return f;
}
} // namespace

int mmapExclusivePolicy(int32_t deviceType, bool input) noexcept {
    if (deviceType <= 0) return -1;
    GetPolicy f = api();
    if (!f) return -1;
    const int32_t r = f(deviceType, input ? 1 /* AAUDIO_DIRECTION_INPUT */ : 0 /* AAUDIO_DIRECTION_OUTPUT */);
    return (r >= 0 && r <= 3) ? r : -1;
}

const char* mmapPolicyName(int policy) noexcept {
    switch (policy) {
        case 0: return "non specificata";
        case 1: return "mai";
        case 2: return "auto";
        case 3: return "sempre";
        default: return "?";
    }
}

} // namespace engine
