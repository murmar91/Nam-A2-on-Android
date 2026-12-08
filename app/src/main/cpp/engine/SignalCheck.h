#pragma once
// Controllo del segnale per la diagnosi, nel thread audio (nessuna allocazione, poche operazioni per campione).
//
// Perché: a 44,1 kHz con H4n e Tascam sul S24 il suono gracchia anche con i contatori puliti (nessun buco, nessun taglio,
// nessun xrun) e lo stesso percorso sul PC è pulito. Per sapere dove nasce il difetto il motore guarda il segnale in
// quattro punti (ingresso grezzo, chitarra alla frequenza del motore, uscita del motore, uscita verso la scheda) e alla
// fine della sessione scrive quanti "salti" ha visto in ciascuno: il primo punto in cui i salti crescono rispetto a una
// sessione a 48 kHz è quello da guardare.
//
// Un salto è un campione la cui derivata seconda supera di molto il suo livello recente (scatto, buco riempito male,
// campioni fuori posto). Le pennate ne danno qualcuno: conta il confronto fra sessioni, non il numero assoluto.

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace engine {

class SignalCheck {
public:
    static constexpr float kRatio = 10.0f;    // salto = |derivata seconda| oltre 10 volte il livello recente...
    static constexpr float kFloor = 2.0e-3f;  // ...e oltre -54 dBFS (il rumore di fondo non conta)
    static constexpr int kRefractory = 32;    // un evento solo per scatto

    void reset(double sampleRate) noexcept {
        const double fs = sampleRate > 0.0 ? sampleRate : 48000.0;
        mK = static_cast<float>(1.0 - std::exp(-1.0 / (0.002 * fs))); // livello medio su ~2 ms
        mRate = fs;
        mX1 = mX2 = mLevel = 0.0f;
        mRefr = static_cast<int>(0.25 * fs); // i primi 250 ms non contano: avvio del ponte (prova della scorta, dissolvenza)
        jumps = nonFinite = over = frames = 0;
        firstAt = lastAt = -1;
        mPos = 0;
        peak = 0.0f;
    }

    /// Solo lettura (anche su dati interleaved: [stride] campioni fra uno e il successivo).
    void observe(const float* x, int n, int stride = 1) noexcept {
        for (int i = 0; i < n; ++i) step(x[static_cast<size_t>(i) * stride]);
        frames += n > 0 ? n : 0;
    }

    /// Lettura e pulizia: un valore non finito (NaN, infinito) diventa 0 prima di andare avanti.
    void process(float* x, int n) noexcept {
        for (int i = 0; i < n; ++i) {
            if (!std::isfinite(x[i])) { x[i] = 0.0f; ++nonFinite; }
            step(x[i]);
        }
        frames += n > 0 ? n : 0;
    }

    double rate() const noexcept { return mRate; }
    /// Salti al minuto di segnale analizzato.
    double perMinute() const noexcept { return frames > 0 ? 60.0 * mRate * static_cast<double>(jumps) / static_cast<double>(frames) : 0.0; }

    int64_t jumps = 0, nonFinite = 0, over = 0, frames = 0;
    int64_t firstAt = -1, lastAt = -1; // campione del primo e dell'ultimo salto (dall'inizio della sessione)
    float peak = 0.0f;

private:
    void step(float v) noexcept {
        if (!std::isfinite(v)) { ++nonFinite; v = 0.0f; }
        const float a = std::fabs(v);
        if (a > peak) peak = a;
        if (a > 1.0f) ++over;
        const float d = std::fabs(v - 2.0f * mX1 + mX2);
        if (mRefr > 0) {
            --mRefr;
        } else if (d > kFloor && d > kRatio * mLevel) {
            if (jumps++ == 0) firstAt = mPos;
            lastAt = mPos;
            mRefr = kRefractory;
        }
        ++mPos;
        mLevel += mK * (d - mLevel);
        mX2 = mX1;
        mX1 = v;
    }

    float mK = 0.01f, mX1 = 0.0f, mX2 = 0.0f, mLevel = 0.0f;
    double mRate = 48000.0;
    int64_t mPos = 0;
    int mRefr = 0;
};

} // namespace engine
