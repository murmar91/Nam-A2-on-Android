#include "BlackBox.h"

#include <algorithm>
#include <chrono>
#include <cstring>
#include <ctime>
#include <vector>

#include <dirent.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <unistd.h>

#include "DiagLog.h"

namespace engine {

namespace {
int64_t monoNs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

std::string wallClock(const char* format) {
    const std::time_t now = std::time(nullptr);
    std::tm t{};
    localtime_r(&now, &t);
    char b[64];
    return std::strftime(b, sizeof b, format, &t) > 0 ? b : "";
}

bool isBoxFile(const char* name) {
    const size_t n = std::strlen(name);
    return n > 4 && name[0] >= '0' && name[0] <= '9' && std::strcmp(name + n - 4, ".txt") == 0;
}
} // namespace

void BlackBox::setDir(const std::string& dir) {
    if (!dir.empty()) ::mkdir(dir.c_str(), 0700);
    std::lock_guard<std::mutex> g(mMutex);
    mDir = dir;
}

double BlackBox::nowMs() const noexcept { return static_cast<double>(monoNs() - mStartNs.load(std::memory_order_relaxed)) / 1e6; }

/// Le sessioni più vecchie si cancellano: il nome del file è la data.
void BlackBox::prune() const {
    std::vector<std::pair<std::string, int64_t>> files;
    if (DIR* d = ::opendir(mDir.c_str())) {
        while (const dirent* e = ::readdir(d)) {
            if (!isBoxFile(e->d_name)) continue;
            const std::string path = mDir + "/" + e->d_name;
            struct stat st{};
            if (::stat(path.c_str(), &st) == 0) files.emplace_back(path, static_cast<int64_t>(st.st_size));
        }
        ::closedir(d);
    }
    std::sort(files.rbegin(), files.rend()); // dalla più recente
    int64_t total = 0;
    for (size_t i = 0; i < files.size(); ++i) {
        total += files[i].second;
        if (i + 1 >= static_cast<size_t>(kMaxFiles) || total > kMaxBytes) ::unlink(files[i].first.c_str()); // un posto è per la nuova
    }
}

void BlackBox::begin(int64_t startNs, const std::string& title, Sample sample) {
    end();
    {
        std::lock_guard<std::mutex> g(mMutex);
        if (mDir.empty()) return;
        prune();
        const std::string path = mDir + "/" + wallClock("%Y%m%d-%H%M%S") + ".txt";
        mFile = std::fopen(path.c_str(), "ae"); // due avvii nello stesso secondo: in coda allo stesso file
        if (mFile == nullptr) return;
        mStartNs.store(startNs, std::memory_order_relaxed);
        mWritten = 0;
        mStop = false;
        mSample = std::move(sample);
        char b[64];
        std::snprintf(b, sizeof b, " · avvio %.1f s prima\n", nowMs() / 1000.0);
        mPending = "# scatola nera 1 · " + wallClock("%d/%m/%Y %H:%M:%S") + b + "# " + title + "\n";
    }
    mActive.store(true, std::memory_order_relaxed);
    // fuori da mMutex: il registro chiama note() tenendo il suo lock
    diag::setSink([](void* box, const char* line) { static_cast<BlackBox*>(box)->note('d', line); }, this);
    mThread = std::thread(&BlackBox::loop, this);
}

void BlackBox::end() {
    if (!mThread.joinable()) return;
    diag::setSink(nullptr, nullptr);
    {
        std::lock_guard<std::mutex> g(mMutex);
        mStop = true;
    }
    mCv.notify_all();
    mThread.join();
    mActive.store(false, std::memory_order_relaxed);
    mSample = nullptr;
}

void BlackBox::note(char kind, const std::string& text) {
    if (!active()) return;
    char b[32];
    std::snprintf(b, sizeof b, "%.1f %c ", nowMs(), kind);
    std::string line = b + text;
    for (char& c : line) // una riga è una riga
        if (c == '\n' || c == '\r') c = ' ';
    std::lock_guard<std::mutex> g(mMutex);
    if (mPending.size() < 64 * 1024) mPending += line + "\n";
}

/// Oltre il limite si tengono solo le righe che servono a ricostruire la sessione: niente pause una per una, niente registro. Le note
/// dell'app si fermano prima: un pedale che manda messaggi di continuo non deve togliere il posto agli eventi del driver.
void BlackBox::write(const std::string& text) {
    if (text.empty()) return;
    for (size_t at = 0; at < text.size();) {
        const size_t nl = text.find('\n', at), end = nl == std::string::npos ? text.size() : nl + 1;
        const size_t sp = text.find(' ', at);
        const char kind = text[at] == '#' ? '#' : sp != std::string::npos && sp + 1 < end ? text[sp + 1] : '?';
        const bool keep = mWritten < kMaxFile || (mWritten < 2 * kMaxFile && std::strchr("#mTSRF", kind) != nullptr) ||
                          (mWritten < kMaxFile + kMaxFile / 2 && kind == 'e');
        if (keep) mWritten += std::fwrite(text.data() + at, 1, end - at, mFile);
        at = end;
    }
    std::fflush(mFile);
}

void BlackBox::loop() {
    ::setpriority(PRIO_PROCESS, 0, 10); // su Linux vale per il thread: mai davanti all'audio
    std::string out;
    int quiet = 0;
    for (bool last = false; !last;) {
        std::string pending;
        {
            std::unique_lock<std::mutex> lk(mMutex);
            mCv.wait_for(lk, std::chrono::seconds(1), [&] { return mStop; });
            last = mStop;
            pending.swap(mPending);
        }
        out += pending;
        if (mSample) mSample(out, nowMs(), last);
        if (last || out.size() > 4096 || ++quiet >= 2) { // non a ogni secondo: il telefono può dormire fra una scrittura e l'altra
            write(out);
            out.clear();
            quiet = 0;
        }
    }
    std::fclose(mFile);
    mFile = nullptr;
}

} // namespace engine
