#include "UsbLog.h"

#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>

#if defined(__ANDROID__)
#include <android/log.h>
#endif

namespace usbaudio {

namespace {
std::mutex gMutex;
std::string gText;
constexpr size_t kMaxText = 64 * 1024;

const char* errnoName(int e) {
    switch (e) {
    case EPERM: return "EPERM";
    case ENOENT: return "ENOENT";
    case EINTR: return "EINTR";
    case EIO: return "EIO";
    case ENOMEM: return "ENOMEM";
    case EACCES: return "EACCES";
    case EBUSY: return "EBUSY";
    case ENODEV: return "ENODEV";
    case EINVAL: return "EINVAL";
    case EFBIG: return "EFBIG";
    case EPIPE: return "EPIPE";
    case EXDEV: return "EXDEV";
    case ETIMEDOUT: return "ETIMEDOUT";
    case EPROTO: return "EPROTO";
    case EILSEQ: return "EILSEQ";
    case EOVERFLOW: return "EOVERFLOW";
    case ECONNRESET: return "ECONNRESET";
    case ESHUTDOWN: return "ESHUTDOWN";
    case EREMOTEIO: return "EREMOTEIO";
    case EMSGSIZE: return "EMSGSIZE";
    case ENOSR: return "ENOSR";
    case ECOMM: return "ECOMM";
    default: return "";
    }
}
} // namespace

void logf(const char* fmt, ...) {
    char buf[4096];
    va_list ap;
    va_start(ap, fmt);
    std::vsnprintf(buf, sizeof buf, fmt, ap);
    va_end(ap);
#if defined(__ANDROID__)
    __android_log_print(ANDROID_LOG_INFO, "UsbAudio", "%s", buf);
#else
    if (std::getenv("USBAUDIO_VERBOSE")) std::fprintf(stderr, "[usbaudio] %s\n", buf);
#endif
    std::lock_guard<std::mutex> lk(gMutex);
    if (gText.size() > kMaxText) gText.erase(0, gText.size() - kMaxText / 2);
    gText += buf;
    gText += '\n';
}

std::string drainLog() {
    std::lock_guard<std::mutex> lk(gMutex);
    std::string s;
    s.swap(gText);
    return s;
}

std::string errText(int e) {
    if (e >= 0) return std::to_string(e);
    const int n = -e;
    const char* name = errnoName(n);
    std::string s = std::to_string(e);
    if (*name) s += std::string(" ") + name;
    s += std::string(" (") + std::strerror(n) + ")";
    return s;
}

} // namespace usbaudio
