// ParamEq.h — equalizzatore parametrico: passa-alto, shelf bassi, due campane (frequenza, guadagno, Q), shelf alti,
// passa-basso e livello d'uscita. Biquad RBJ in forma Transposed Direct Form II (vedi Equalizer.h). Le sezioni piatte
// (guadagno ~0 dB, filtro fuori banda) non vengono calcolate: a riposo non costa nulla.
#pragma once

#include "Equalizer.h"

namespace dsp {

class ParamEq {
public:
    struct Settings {
        float hpfHz = 20.0f, lpfHz = 20000.0f;
        float lsHz = 100.0f, lsDb = 0.0f;
        float p1Hz = 400.0f, p1Db = 0.0f, p1Q = 1.0f;
        float p2Hz = 2500.0f, p2Db = 0.0f, p2Q = 1.0f;
        float hsHz = 5000.0f, hsDb = 0.0f;
        float levelDb = 0.0f;
    };

    static constexpr float kHpfOffHz = 22.0f;      // sotto questo valore il passa-alto è escluso
    static constexpr float kLpfOffHz = 19000.0f;   // sopra questo valore il passa-basso è escluso
    static constexpr float kMinDb = 0.05f;         // sotto questo guadagno la sezione è piatta

    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        cur = Settings{};
        last = Settings{};
        last.hpfHz = -1.0f; // forza il primo calcolo
        for (auto* b : {&hpf, &ls, &p1, &p2, &hs, &lpf}) b->clear();
        level.reset(1.0f);
        redesignAll();
    }

    void clear() noexcept { for (auto* b : {&hpf, &ls, &p1, &p2, &hs, &lpf}) b->clear(); }

    void setParams(const Settings& s) noexcept {
        cur = s;
        cur.hpfHz = std::clamp(s.hpfHz, 10.0f, 1000.0f);
        cur.lpfHz = std::clamp(s.lpfHz, 1000.0f, 22000.0f);
        cur.p1Q = std::clamp(s.p1Q, 0.2f, 12.0f);
        cur.p2Q = std::clamp(s.p2Q, 0.2f, 12.0f);
        redesignChanged();
        level.setTarget(dbToGain(std::clamp(s.levelDb, -24.0f, 24.0f)));
    }

    /// Nessun filtro attivo e livello 0 dB: l'uscita è l'ingresso.
    bool isFlat() const noexcept {
        return !hpfOn && !lpfOn && !lsOn && !p1On && !p2On && !hsOn && level.current == 1.0f && level.target == 1.0f;
    }

    void process(float* buf, int n) noexcept {
        if (hpfOn) hpf.process(buf, n);
        if (lsOn) ls.process(buf, n);
        if (p1On) p1.process(buf, n);
        if (p2On) p2.process(buf, n);
        if (hsOn) hs.process(buf, n);
        if (lpfOn) lpf.process(buf, n);
        level.apply(buf, n);
    }

private:
    void redesignAll() noexcept { last.hpfHz = -1.0f; redesignChanged(); }

    void redesignChanged() noexcept {
        hpfOn = cur.hpfHz > kHpfOffHz;
        lpfOn = cur.lpfHz < kLpfOffHz;
        lsOn = std::fabs(cur.lsDb) >= kMinDb;
        p1On = std::fabs(cur.p1Db) >= kMinDb;
        p2On = std::fabs(cur.p2Db) >= kMinDb;
        hsOn = std::fabs(cur.hsDb) >= kMinDb;
        if (hpfOn && cur.hpfHz != last.hpfHz) hpf.design(Biquad::Type::HighPass, fs, cur.hpfHz, 0.0f, 0.70710678f);
        if (lpfOn && cur.lpfHz != last.lpfHz) lpf.design(Biquad::Type::LowPass, fs, cur.lpfHz, 0.0f, 0.70710678f);
        if (lsOn && (cur.lsHz != last.lsHz || cur.lsDb != last.lsDb)) ls.design(Biquad::Type::LowShelf, fs, cur.lsHz, cur.lsDb, 0.70710678f);
        if (p1On && (cur.p1Hz != last.p1Hz || cur.p1Db != last.p1Db || cur.p1Q != last.p1Q)) p1.design(Biquad::Type::Peaking, fs, cur.p1Hz, cur.p1Db, cur.p1Q);
        if (p2On && (cur.p2Hz != last.p2Hz || cur.p2Db != last.p2Db || cur.p2Q != last.p2Q)) p2.design(Biquad::Type::Peaking, fs, cur.p2Hz, cur.p2Db, cur.p2Q);
        if (hsOn && (cur.hsHz != last.hsHz || cur.hsDb != last.hsDb)) hs.design(Biquad::Type::HighShelf, fs, cur.hsHz, cur.hsDb, 0.70710678f);
        // si ricorda solo ciò che è stato davvero calcolato: una sezione ripresa dopo una pausa si ridisegna
        if (hpfOn) last.hpfHz = cur.hpfHz; else last.hpfHz = -1.0f;
        if (lpfOn) last.lpfHz = cur.lpfHz; else last.lpfHz = -1.0f;
        if (lsOn) { last.lsHz = cur.lsHz; last.lsDb = cur.lsDb; } else last.lsDb = -999.0f;
        if (p1On) { last.p1Hz = cur.p1Hz; last.p1Db = cur.p1Db; last.p1Q = cur.p1Q; } else last.p1Db = -999.0f;
        if (p2On) { last.p2Hz = cur.p2Hz; last.p2Db = cur.p2Db; last.p2Q = cur.p2Q; } else last.p2Db = -999.0f;
        if (hsOn) { last.hsHz = cur.hsHz; last.hsDb = cur.hsDb; } else last.hsDb = -999.0f;
    }

    float fs = 48000.0f;
    Settings cur, last;
    Biquad hpf, ls, p1, p2, hs, lpf;
    bool hpfOn = false, lpfOn = false, lsOn = false, p1On = false, p2On = false, hsOn = false;
    GainRamp level;
};

} // namespace dsp
