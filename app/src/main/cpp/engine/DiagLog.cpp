#include "DiagLog.h"

#include <atomic>
#include <cstdarg>
#include <cstdio>
#include <ctime>
#include <deque>
#include <mutex>

#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace diag {
namespace {

constexpr size_t kMaxLines = 600;

std::mutex& mtx() { static std::mutex m; return m; }
std::deque<std::string>& lines() { static std::deque<std::string> d; return d; }
std::atomic<const char*> gStage{nullptr};
std::atomic<int64_t> gStageSince{0};

int64_t monoMs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000 + ts.tv_nsec / 1000000;
}

std::string wallClock() {
    timespec ts{};
    clock_gettime(CLOCK_REALTIME, &ts);
    tm t{};
    localtime_r(&ts.tv_sec, &t);
    char b[32];
    std::snprintf(b, sizeof b, "%02d:%02d:%02d.%03ld", t.tm_hour, t.tm_min, t.tm_sec, ts.tv_nsec / 1000000);
    return b;
}

} // namespace

void log(const char* fmt, ...) {
    char msg[512];
    va_list ap;
    va_start(ap, fmt);
    std::vsnprintf(msg, sizeof msg, fmt, ap);
    va_end(ap);
#ifdef __ANDROID__
    __android_log_print(ANDROID_LOG_INFO, "NamA2Diag", "%s", msg);
#endif
    std::string line = wallClock() + "  " + msg;
    std::lock_guard<std::mutex> lk(mtx());
    auto& d = lines();
    d.push_back(std::move(line));
    while (d.size() > kMaxLines) d.pop_front();
}

std::string dump() {
    std::lock_guard<std::mutex> lk(mtx());
    std::string out;
    for (const auto& l : lines()) { out += l; out += '\n'; }
    return out;
}

void setStage(const char* literal) {
    gStageSince.store(monoMs(), std::memory_order_relaxed);
    gStage.store(literal, std::memory_order_release);
}

std::string stage() {
    const char* s = gStage.load(std::memory_order_acquire);
    if (s == nullptr) return {};
    const double sec = static_cast<double>(monoMs() - gStageSince.load(std::memory_order_relaxed)) / 1000.0;
    char b[200];
    std::snprintf(b, sizeof b, "%s (da %.1f s)", s, sec);
    return b;
}

} // namespace diag
