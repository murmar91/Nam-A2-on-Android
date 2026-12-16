// usb_replay.cpp — una sessione della scatola nera (DECISIONI §7z46) ripetuta sul PC: le pause che il telefono ha avuto davvero,
// negli stessi istanti, col driver di adesso e una scheda simulata coi suoi buffer (FakeCard.h). Dice quale sarebbe la latenza
// vera di chi suona e cosa cambierebbe con un'altra coda: una correzione si prova sulla serata di ieri, non su un'altra serata.
//
//   usb_replay <rapporto, o file di una sessione> [quale: 1 = la più recente]
//
// Le pause vengono dalle righe P (istante e ritardo dell'URB), la scheda dalle righe T e R: se conserva l'audio che nessuno
// legge, e se la riattivazione dei formati la svuota. Esce con 1 se nella ripetizione la latenza mostrata non è quella vera.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <functional>
#include <iterator>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "FakeCard.h"
#include "FakeUsbDescriptors.h"
#include "usbaudio/UsbAudioDevice.h"
#include "usbaudio/UsbLog.h"

using namespace usbaudio;

namespace {

struct Night {
    std::string name, title;
    double rate = 48000, urbMs = 1, count = 4, lastMs = 0;
    double keptMs = 0, leftMs = 0;
    int holes = 0, realigns = 0;
    std::vector<card::Pause> pauses;
};

std::vector<std::string> splitLines(const std::string& t) {
    std::vector<std::string> out;
    for (size_t at = 0; at < t.size();) {
        size_t nl = t.find('\n', at);
        if (nl == std::string::npos) nl = t.size();
        std::string l = t.substr(at, nl - at);
        if (!l.empty() && l.back() == '\r') l.pop_back();
        out.push_back(std::move(l));
        at = nl + 1;
    }
    return out;
}

bool load(const char* path, int which, Night& n) {
    std::ifstream f(path);
    const auto lines = splitLines(std::string(std::istreambuf_iterator<char>(f), {}));
    int at = 0;
    bool in = false, alone = !lines.empty() && lines[0].rfind("# scatola nera", 0) == 0;
    double lastHole = -1e9;
    bool first = true;
    for (const std::string& l : lines) {
        if (l.rfind("--- sessione ", 0) == 0) { in = ++at == which; if (in) n.name = l; continue; }
        if (l.rfind("== ", 0) == 0) { in = false; continue; }
        if (!in && !(alone && which == 1)) continue;
        if (l.rfind("# driver", 0) == 0) n.title = l.substr(2);
        double ms = 0, x = 0, y = 0;
        char kind = 0;
        if (std::sscanf(l.c_str(), "%lf %c", &ms, &kind) != 2) continue;
        const char* rest = std::strchr(l.c_str(), ' ') + 2;
        while (*rest == ' ') ++rest;
        if (kind == 'K') std::sscanf(rest, "%lf u%lf q%lf", &n.rate, &n.urbMs, &n.count);
        else if (kind == 'T' && std::sscanf(rest, "b%lf a%lf", &x, &y) == 2) n.keptMs = y;
        else if (kind == 'R') {
            if (const char* a = std::strchr(rest, 'a'); a != nullptr && first) n.leftMs = std::atof(a + 1);
            if (!first) ++n.realigns;
            first = false;
        } else if (kind == 'I') {
            if (ms - lastHole > 50) ++n.holes; // i due versi della stessa
            lastHole = ms;
        } else if (kind == 'P') {
            const char* r = std::strrchr(rest, 'r');
            const double late = r != nullptr ? std::atof(r + 1) : 0.0;
            if (late >= 0.5) n.pauses.push_back({(ms - late) / 1000.0, late});
        } else if (kind != 'F' && std::strchr("SABEMCN", kind) == nullptr) continue;
        n.lastMs = std::max(n.lastMs, ms);
    }
    return n.lastMs > 0;
}

struct Through final : AudioCallback {
    card::Device* dev = nullptr;
    void onAudio(const float* in, int inCh, float* out, int outCh, int frames) noexcept override {
        if (in != nullptr && out != nullptr)
            for (int i = 0; i < frames; ++i)
                for (int c = 0; c < outCh; ++c) out[i * outCh + c] = in[i * inCh + std::min(c, 1)];
        dev->spend(0.13);
    }
};

struct Late final : LoopHost { // il thread di AAudio arriva dopo i primi URB, come sul telefono
    card::Device* dev = nullptr;
    std::thread thread;
    bool run(std::function<void()> loop, std::string&) override {
        dev->spend(60);
        thread = std::thread(std::move(loop));
        return true;
    }
    void join() override { if (thread.joinable()) thread.join(); }
    const char* name() const override { return "ripetizione"; }
};

bool replay(const Night& n, const char* label, int count, bool realign) {
    card::Config c;
    c.rate = static_cast<uint32_t>(n.rate);
    c.highSpeed = n.title.find("scheda 1686:") == std::string::npos; // la Zoom è a piena velocità, le altre no
    c.keepMs = n.keptMs >= 55 ? 1000 : n.keptMs;                    // la prova all'avvio si ferma a 60 ms
    c.flushOnAlt = n.leftMs < 0.5;
    c.pauses = n.pauses;
    c.endS = n.lastMs / 1000 + 1;
    const auto desc = c.highSpeed ? fakeusb::tascamLike(true) : fakeusb::h4Real();
    auto* dev = new card::Device(desc, c);
    UsbAudioDevice ua{std::unique_ptr<UsbTransport>(dev)};
    auto host = std::make_unique<Late>();
    host->dev = dev;
    ua.setLoopHost(std::move(host));
    Through through;
    through.dev = dev;
    std::string err = ua.open(desc.data(), desc.size());
    dev->setShown([&ua] { return ua.stats().latencyMs; });
    StartOptions o;
    o.sampleRate = c.rate;
    o.urbMicros = static_cast<int>(n.urbMs * 1000 + 0.5);
    o.urbCount = count;
    o.realign = realign;
    o.capture = o.playback = true;
    o.maxCallbackFrames = 2048;
    o.pinFastCores = o.checkRate = false;
    o.firstDataTimeoutMs = o.firstFramesTimeoutMs = 10000;
    if (err.empty()) err = ua.start(o, &through);
    dev->release();
    if (!err.empty()) {
        std::printf("%-26s non parte: %s\n", label, err.c_str());
        return false;
    }
    dev->waitEnd([&] { return ua.stats().state == 1; }, 600000);
    const Stats s = ua.stats();
    ua.stop();
    drainLog();
    const double end = c.endS, from = std::max(0.0, end - 5), real = dev->median(true, from, end), shown = dev->median(false, from, end);
    std::printf("%-26s interruzioni %3llu, riallineamenti %3llu, coda %.1f -> %.1f ms, alla fine mostrata %5.1f vera %5.1f ms, nascosta per %.1f s, silenzio %.0f ms\n", label,
                static_cast<unsigned long long>(s.interruptions), static_cast<unsigned long long>(s.realigns), count * n.urbMs, s.urbCount * s.urbMs, shown, real,
                dev->hiddenMs(1.5, 1) / 1000, dev->holeMs());
    dev->setShown(nullptr);
    return s.state == 1 && std::fabs(real - shown) < 1.5;
}

} // namespace

int main(int argc, char** argv) {
    Night n;
    if (argc < 2 || !load(argv[1], argc > 2 ? std::atoi(argv[2]) : 1, n)) {
        std::printf("uso: usb_replay <rapporto o file di una sessione> [quale: 1 = la più recente]\n");
        return 2;
    }
    std::printf("%s %s\n%.0f s, %zu pause con URB in ritardo; nel rapporto: interruzioni %d, riallineamenti %d; scheda: conserva %.1f ms, %s\n", n.name.c_str(), n.title.c_str(),
                n.lastMs / 1000, n.pauses.size(), n.holes, n.realigns, n.keptMs, n.leftMs < 0.5 ? "si svuota alla riattivazione" : "non si svuota");
    const bool ok = replay(n, "come quella sera", static_cast<int>(n.count), true);
    replay(n, "senza riallineamenti", static_cast<int>(n.count), false);
    for (double ms : {4.0, 8.0, 12.0}) {
        char label[40];
        std::snprintf(label, sizeof label, "partendo da %.0f ms di coda", ms);
        replay(n, label, std::max(2, static_cast<int>(ms / n.urbMs + 0.5)), true);
    }
    return ok ? 0 : 1;
}
