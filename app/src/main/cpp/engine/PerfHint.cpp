#include "PerfHint.h"

#include <dlfcn.h>

namespace engine {

namespace {
using GetManager = void* (*)();
using CreateSession = void* (*)(void* manager, const int32_t* threadIds, size_t size, int64_t initialTargetWorkDurationNanos);
using ReportDuration = int (*)(void* session, int64_t actualDurationNanos);
using CloseSession = void (*)(void* session);

struct Api {
    GetManager getManager = nullptr;
    CreateSession createSession = nullptr;
    ReportDuration report = nullptr;
    CloseSession closeSession = nullptr;
    int error = 0;
};

const Api& api() {
    static const Api a = [] {
        Api r;
        void* h = dlopen("libandroid.so", RTLD_NOW | RTLD_NODELETE);
        if (!h) { r.error = -1000; return r; }
        r.getManager = reinterpret_cast<GetManager>(dlsym(h, "APerformanceHint_getManager"));
        if (!r.getManager) { r.error = -1001; return r; }
        r.createSession = reinterpret_cast<CreateSession>(dlsym(h, "APerformanceHint_createSession"));
        if (!r.createSession) { r.error = -1002; return r; }
        r.report = reinterpret_cast<ReportDuration>(dlsym(h, "APerformanceHint_reportActualWorkDuration"));
        if (!r.report) { r.error = -1003; return r; }
        r.closeSession = reinterpret_cast<CloseSession>(dlsym(h, "APerformanceHint_closeSession"));
        if (!r.closeSession) { r.error = -1004; return r; }
        return r;
    }();
    return a;
}
} // namespace

int PerfHint::open(pid_t tid, int64_t targetNanos) noexcept {
    if (mSession.load(std::memory_order_acquire)) return 0;
    const Api& a = api();
    if (a.error < 0) { mStatus.store(a.error, std::memory_order_relaxed); return a.error; }
    void* manager = a.getManager();
    if (!manager) { mStatus.store(-1005, std::memory_order_relaxed); return -1005; }
    const int32_t t = static_cast<int32_t>(tid);
    void* s = a.createSession(manager, &t, 1, targetNanos);
    if (!s) { mStatus.store(-1, std::memory_order_relaxed); return -1; }
    mTarget.store(targetNanos, std::memory_order_relaxed);
    mSession.store(s, std::memory_order_release);
    mStatus.store(1, std::memory_order_relaxed);
    return 0;
}

void PerfHint::report(int64_t actualNanos) noexcept {
    void* s = mSession.load(std::memory_order_acquire);
    if (s && actualNanos > 0) api().report(s, actualNanos);
}

void PerfHint::close() noexcept {
    void* s = mSession.exchange(nullptr, std::memory_order_acq_rel);
    if (s) api().closeSession(s);
    mStatus.store(0, std::memory_order_relaxed);
}

} // namespace engine
