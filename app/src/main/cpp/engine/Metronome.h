// Metronome.h — metronomo (DECISIONI §7z39). Un clic in uscita: non entra né nelle registrazioni né nelle esportazioni.
//
// Libero al suo tempo, oppure sui battiti del brano (Player) o della sessione mentre suonano: ognuno dei due lettori ha un
// BeatList e trova nel blocco i battiti che si SENTONO (il Player con la sua posizione udibile, anche con lo stretcher e
// nel loop; la sessione con le sue posizioni, anche al salto da B ad A). Il metronomo suona i clic in quei frame; quando il
// lettore si ferma riprende al suo tempo dal punto in cui era.
//
// Thread: set() e BeatList::set() dal thread di controllo (o qualsiasi per set); process(), begin/step/span/end solo dal
// thread audio (niente lock, niente allocazioni).
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

#include "BeatList.h"

namespace engine {

class Metronome {
public:
    enum Sound : int { kClick = 0, kWood = 1, kHat = 2, kNumSounds = 3 };

    /// Thread di controllo: prepara i suoni alla frequenza del motore.
    void prepare(double sampleRate);
    /// Qualsiasi thread. [follow] = sui battiti del lettore che suona, se ci sono (altrimenti sempre al suo tempo).
    void set(bool on, double bpm, int meter, bool accent, float volume, int sound, bool follow) noexcept;
    bool on() const noexcept { return mOn.load(std::memory_order_relaxed); }
    bool follows() const noexcept { return mFollow.load(std::memory_order_relaxed); }

    /// Tempo libero all'inizio del blocco che sta per suonare: frame al prossimo battito, il suo numero (0 = accento,
    /// contando da 0 a meter-1 solo modulo meter), periodo in frame. [valid] false se spento.
    struct Phase {
        bool valid = false;
        double next = 0.0;
        int64_t beat = 0;
        double period = 0.0;
        int meter = 4;
    };
    /// Thread audio, prima di process() del blocco.
    Phase phase() const noexcept;

    /// Thread audio: somma i clic a L/R. [followed] = battiti trovati da un lettore che suona (nullptr = tempo libero).
    void process(float* L, float* R, int n, const Clicks* followed) noexcept;

private:
    struct Voice {
        const float* buf = nullptr;
        int len = 0;
        int pos = 0;
        int start = 0; // frame del blocco in cui comincia (solo nel blocco in cui nasce)
    };
    static constexpr int kVoices = 4;

    std::atomic<bool> mOn{false};
    std::atomic<double> mBpm{120.0};
    std::atomic<int> mMeter{4};
    std::atomic<bool> mAccent{true};
    std::atomic<float> mVolume{0.6f};
    std::atomic<int> mSound{kClick};
    std::atomic<bool> mFollow{true};

    double mRate = 48000.0;
    std::vector<float> mBuf[kNumSounds][2]; // [suono][0 = battito, 1 = accento]
    Voice mVoice[kVoices];
    int mNextVoice = 0;
    bool mWasOn = false;
    double mNext = 0.0;    // frame al prossimo battito libero, dall'inizio del blocco
    int64_t mBeat = 0;     // battito libero (per l'accento)
};

} // namespace engine
