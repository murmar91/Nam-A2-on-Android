// CpuCores.h — core del telefono (capacità e frequenza massima da sysfs), scelta dei core veloci per il thread USB,
// tempi del thread da /proc. Le scelte sono funzioni pure, provate sul PC; la lettura dei file è a parte.
//
// Perché: i telefoni hanno core piccoli (Cortex-A520/A55, lenti e in ordine) e core grandi. Il thread in tempo reale
// che Android presta all'app (AAudioHost) il sistema lo mette dove vuole, spesso su un core piccolo: sul Galaxy S24 con
// la Tascam il motore NAM costava il 46 % del tempo, contro il 16 % sul thread normale (che il sistema aveva messo su un
// core grande). Fissando il thread sui core veloci il costo torna quello giusto, e resta il vantaggio del tempo reale
// (risvegli puntuali).
#pragma once

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>

#include <fcntl.h>
#include <unistd.h>

namespace usbaudio {

struct CpuCore {
    int cpu = -1;
    int capacity = 0;    // /sys/devices/system/cpu/cpuN/cpu_capacity (0 = non letta), 1024 = il core più veloce
    int64_t maxKhz = 0;  // /sys/devices/system/cpu/cpuN/cpufreq/cpuinfo_max_freq (0 = non letta)
};

constexpr int kMaxCpus = 32;

/// Core veloci per il thread USB (bit = numero del core), 0 = non fissarlo: capacità almeno 5/8 della massima (se tutte
/// lette), altrimenti frequenza massima almeno il 75 % della più alta. Servono almeno 2 core veloci e almeno un core
/// escluso: se sono tutti uguali (o tutti veloci) non c'è niente da scegliere.
/// La soglia: i core piccoli (Cortex-A55, A510, A520) hanno capacità da 250 a 560 su 1024, quelli medi e grandi da 700 in
/// su. Con «almeno metà» il Galaxy Tab A8 (A55 a 544, A75 a 1024) risultava tutto veloce e il thread non si fissava.
inline uint64_t fastCoreMask(const std::vector<CpuCore>& cores) noexcept {
    if (cores.size() < 3) return 0;
    bool allCap = true, allFreq = true;
    int maxCap = 0;
    int64_t maxFreq = 0;
    for (const CpuCore& c : cores) {
        if (c.cpu < 0 || c.cpu >= kMaxCpus) return 0;
        allCap = allCap && c.capacity > 0;
        allFreq = allFreq && c.maxKhz > 0;
        if (c.capacity > maxCap) maxCap = c.capacity;
        if (c.maxKhz > maxFreq) maxFreq = c.maxKhz;
    }
    if (!allCap && !allFreq) return 0;
    uint64_t mask = 0;
    int fast = 0;
    for (const CpuCore& c : cores) {
        const bool ok = allCap ? 8 * c.capacity >= 5 * maxCap : 4 * c.maxKhz >= 3 * maxFreq;
        if (ok) {
            mask |= uint64_t{1} << c.cpu;
            ++fast;
        }
    }
    if (fast < 2 || fast == static_cast<int>(cores.size())) return 0;
    return mask;
}

/// "4-9", "2-4,7": i core di una maschera.
inline std::string cpuListText(uint64_t mask) {
    std::string s;
    for (int i = 0; i < kMaxCpus;) {
        if ((mask & (uint64_t{1} << i)) == 0) { ++i; continue; }
        int j = i;
        while (j + 1 < kMaxCpus && (mask & (uint64_t{1} << (j + 1))) != 0) ++j;
        if (!s.empty()) s += ",";
        s += j > i ? std::to_string(i) + "-" + std::to_string(j) : std::to_string(i);
        i = j + 1;
    }
    return s.empty() ? "-" : s;
}

/// "0-3 capacità 284, 1,95 GHz · 4-8 capacità 830, 2,90 GHz · 9 capacità 1024, 3,21 GHz": core uguali raggruppati.
inline std::string describeCores(const std::vector<CpuCore>& cores) {
    std::string out;
    for (size_t i = 0; i < cores.size();) {
        size_t j = i;
        while (j + 1 < cores.size() && cores[j + 1].capacity == cores[i].capacity && cores[j + 1].maxKhz == cores[i].maxKhz &&
               cores[j + 1].cpu == cores[j].cpu + 1)
            ++j;
        std::string g = cores[j].cpu > cores[i].cpu ? std::to_string(cores[i].cpu) + "-" + std::to_string(cores[j].cpu) : std::to_string(cores[i].cpu);
        if (cores[i].capacity > 0) g += " capacità " + std::to_string(cores[i].capacity);
        if (cores[i].maxKhz > 0) {
            char f[32];
            std::snprintf(f, sizeof f, "%s%.2f GHz", cores[i].capacity > 0 ? ", " : " ", static_cast<double>(cores[i].maxKhz) / 1e6);
            for (char* p = f; *p != 0; ++p)
                if (*p == '.') *p = ',';
            g += f;
        }
        out += (out.empty() ? "" : " · ") + g;
        i = j + 1;
    }
    return out.empty() ? "non leggibili" : out;
}

/// Tempi di un thread (dal kernel): in esecuzione, in attesa di un core, cambi di contesto forzati (preemption).
struct ThreadTimes {
    bool ok = false;
    int64_t runNs = 0, waitNs = 0;
    int64_t voluntary = 0, involuntary = 0;
};

namespace cpudetail {
inline bool readLong(const char* path, int64_t& v) {
    FILE* f = std::fopen(path, "re");
    if (f == nullptr) return false;
    long long x = 0;
    const bool ok = std::fscanf(f, "%lld", &x) == 1;
    std::fclose(f);
    if (ok) v = x;
    return ok;
}
} // namespace cpudetail

/// "0-9" o "0-3,5": il formato di /sys/devices/system/cpu/possible. Numero di core (ultimo + 1), 0 se non si capisce.
inline int parseCpuCount(const char* s) noexcept {
    int last = -1, v = -1;
    for (const char* p = s; *p != 0; ++p) {
        if (*p >= '0' && *p <= '9') v = (v < 0 ? 0 : v * 10) + (*p - '0');
        else {
            if (v > last) last = v;
            v = -1;
            if (*p == '\n') break;
        }
    }
    if (v > last) last = v;
    return last >= 0 && last < kMaxCpus ? last + 1 : 0;
}

/// Core del telefono, in ordine di numero. Vuoto se sysfs non si legge (allora il thread non si fissa).
inline std::vector<CpuCore> readCpuCores() {
    std::vector<CpuCore> out;
    int count = 0;
    if (FILE* f = std::fopen("/sys/devices/system/cpu/possible", "re")) {
        char line[64] = {};
        if (std::fgets(line, sizeof line, f) != nullptr) count = parseCpuCount(line);
        std::fclose(f);
    }
    if (count <= 0) return out;
    bool any = false;
    for (int i = 0; i < count; ++i) {
        char path[96];
        CpuCore c;
        c.cpu = i;
        int64_t v = 0;
        std::snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
        if (cpudetail::readLong(path, v)) c.capacity = static_cast<int>(v);
        std::snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        if (cpudetail::readLong(path, v)) c.maxKhz = v;
        any = any || c.capacity > 0 || c.maxKhz > 0;
        out.push_back(c);
    }
    if (!any) out.clear(); // nessun dato utile (file non leggibili): meglio un elenco vuoto
    return out;
}

/// Tempi del thread tid di questo processo (/proc/self/task/tid/schedstat e status).
inline ThreadTimes readThreadTimes(int tid) {
    ThreadTimes t;
    if (tid <= 0) return t;
    char path[64];
    std::snprintf(path, sizeof path, "/proc/self/task/%d/schedstat", tid);
    if (FILE* f = std::fopen(path, "re")) {
        long long run = 0, wait = 0;
        t.ok = std::fscanf(f, "%lld %lld", &run, &wait) == 2;
        std::fclose(f);
        t.runNs = run;
        t.waitNs = wait;
    }
    std::snprintf(path, sizeof path, "/proc/self/task/%d/status", tid);
    if (FILE* f = std::fopen(path, "re")) {
        char line[128];
        while (std::fgets(line, sizeof line, f) != nullptr) {
            long long v = 0;
            if (std::sscanf(line, "voluntary_ctxt_switches: %lld", &v) == 1) t.voluntary = v;
            else if (std::sscanf(line, "nonvoluntary_ctxt_switches: %lld", &v) == 1) t.involuntary = v;
        }
        std::fclose(f);
    }
    return t;
}

/// Quanto un thread è rimasto pronto a girare senza avere un core (secondo numero di schedstat), letto col file sempre aperto:
/// pochi µs, niente allocazioni. Dice se una pausa è colpa dei core occupati o di chi doveva svegliare il thread.
class RunQueueWait {
public:
    RunQueueWait() = default;
    ~RunQueueWait() { close(); }
    RunQueueWait(const RunQueueWait&) = delete;
    RunQueueWait& operator=(const RunQueueWait&) = delete;
    void open(int tid) noexcept {
        close();
        char path[64];
        std::snprintf(path, sizeof path, "/proc/self/task/%d/schedstat", tid);
        mFd = ::open(path, O_RDONLY | O_CLOEXEC);
    }
    void close() noexcept {
        if (mFd >= 0) ::close(mFd);
        mFd = -1;
    }
    /// Nanosecondi dalla nascita del thread; -1 se il sistema non li dà.
    int64_t readNs() const noexcept {
        if (mFd < 0) return -1;
        char b[96];
        const ssize_t n = ::pread(mFd, b, sizeof b - 1, 0);
        if (n <= 0) return -1;
        b[n] = 0;
        char* end = nullptr;
        std::strtoll(b, &end, 10);
        if (end == b || *end != ' ') return -1;
        return std::strtoll(end, nullptr, 10);
    }

private:
    int mFd = -1;
};

} // namespace usbaudio
