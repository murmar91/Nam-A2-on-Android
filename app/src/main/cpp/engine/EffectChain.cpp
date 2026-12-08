#include "EffectChain.h"

#include <algorithm>
#include <cstring>

#include "NAM/dsp.h"

namespace engine {

static_assert(sizeof(NAM_SAMPLE) == sizeof(float),
              "Compilare NeuralAmpModelerCore con NAM_SAMPLE_FLOAT (vedi CMakeLists.txt)");

namespace {
inline bool on(float v) noexcept { return v > 0.5f; }
inline int idx(float v) noexcept { return static_cast<int>(v + 0.5f); }
} // namespace

dsp::Rotary::Settings EffectChain::rotarySettings() const noexcept {
    dsp::Rotary::Settings q;
    q.speed = idx(p[kRotarySpeed]);
    q.drive01 = p[kRotaryDrive];
    q.volumeDb = p[kRotaryVolumeDb];
    q.balance01 = p[kRotaryBalance];
    return q;
}

dsp::Pad::Settings EffectChain::padSettings() const noexcept {
    dsp::Pad::Settings s;
    s.mode = std::clamp(idx(p[kPadMode]), 0, 2);
    s.dryDb = p[kPadDryDb];
    s.effectDb = p[kPadEffectDb];
    s.speed = p[kPadSpeed];
    s.gliss = p[kPadGliss];
    s.autoAttack = on(p[kPadAutoAttack]);
    s.sens = p[kPadSens];
    s.memory = p[kPadMemory];
    s.character = p[kPadCharacter];
    s.tone = p[kPadTone];
    return s;
}

void EffectChain::prepare(double sampleRate, const ParamStore& params) {
    mSampleRate = sampleRate;
    const float fs = static_cast<float>(sampleRate);

    for (auto* v : {&buf, &dry, &ampInBuf, &ampOutBuf, &dryL, &dryR, &pairIn, &wetA, &wetB, &irBuf, &irBufR, &irOld, &irOldR, &diBuf}) v->assign(kMaxBlock, 0.0f);
    // stream fermo: nessuna dissolvenza fra IR in corso (una IR precedente rimasta in sospeso si restituisce)
    irSwapLen = std::max(1, static_cast<int>(std::lround(kIrSwapSeconds * sampleRate)));
    irSwapWarm = static_cast<int>(std::lround(kIrSwapWarmSeconds * sampleRate));
    for (int s = 0; s < kNumIrs; ++s) { mIr[s].donePrevious(); irSwapFrom[s] = nullptr; irSwapPos[s] = 0; irSwapUsed[s] = false; }

    dc.prepare(fs);
    gate.prepare(fs);
    comp.prepare(fs);
    dcomp.prepare(fs);
    mCompModeLast = 0;
    boost.prepare(fs);
    drive.prepare(fs, kMaxBlock);
    eq.prepare(fs);
    chorus.prepare(fs);
    phaser.prepare(fs);
    tremolo.prepare(fs);
    paramEq.prepare(fs);
    pitch.prepare(fs);
    wah.prepare(fs);
    rotary.prepare(fs, kMaxBlock);
    pad.prepare(sampleRate); // riavvio del motore o frequenza nuova: il congelato si svuota
    mEqModeLast = 0;
    delay.prepare(fs);
    reverb.prepare(fs, kMaxBlock);
    for (auto& s : mSlots) s.prepare(sampleRate, kMaxBlock);

    params.snapshot(p);
    inGain.reset(dsp::dbToGain(p[kInputGainDb]));
    masterGain.reset(dsp::dbToGain(p[kMasterDb]));
    for (int k = 0; k < kNumSlots; ++k) {
        ampIn[k].reset(1.0f); ampOut[k].reset(1.0f); ampBy[k].reset(false);
        irBy[k].reset(false); irGain[k].reset(dsp::dbToGain(p[k == 0 ? kAmp1IrDb : kAmp2IrDb]));
    }
    irFxAmt = 0.0f; irFxWasOff = true; irFxGain.reset(dsp::dbToGain(p[kIrFxLevelDb]));
    pedalBy.reset(false); pedalIn.reset(dsp::dbToGain(p[kPnamFxInDb])); pedalOut.reset(dsp::dbToGain(p[kPnamFxOutDb]));
    if (PnamVoice* pv = const_cast<PnamVoice*>(mPedal.owned())) pv->prepare(sampleRate);
    gateBy.reset(on(p[kGateOn]));
    compBy.reset(on(p[kCompOn]));
    boostBy.reset(on(p[kBoostOn]));
    driveBy.reset(on(p[kDriveOn]));
    eqBy.reset(on(p[kEqOn]));
    chorusBy.reset(on(p[kChorusOn]));
    phaserBy.reset(on(p[kPhaserOn]));
    pitchBy.reset(on(p[kPitchOn]));
    wahBy.reset(on(p[kWahOn]));
    // Rotary: rotori già alla velocità scelta (niente rampa all'avvio del motore)
    rotary.set(rotarySettings());
    rotary.resetMotion(idx(p[kRotarySpeed]));
    rotary.clear();
    rotaryBy.reset(on(p[kRotaryOn]));
    rotaryMixCur = std::clamp(p[kRotaryMix], 0.0f, 1.0f);
    for (Tail* t : {&delayTail, &reverbTail}) { t->feed.reset(false); t->active = false; t->quietSamples = 0; t->needsClear = false; }
    // hold del delay: il buffer è vuoto, la richiesta riparte da spenta (l'interfaccia la azzera all'avvio e all'arresto)
    mDelayHoldReq.store(false, std::memory_order_relaxed);
    mHoldReqPrev = false; mHoldRefused = false;
    delayHoldState.store(0, std::memory_order_relaxed);
    tailHoldSamples = static_cast<int>(0.5 * sampleRate);
    serialBlend.reset(std::clamp(p[kAmpSerialBlend], 0.0f, 1.0f));
    parallelBlend.reset(std::clamp(p[kAmpParallelBlend], 0.0f, 1.0f));

    // a stream fermo l'ordine richiesto si adotta subito, senza dissolvenza
    const uint64_t ord = mRequestedOrder.load(std::memory_order_relaxed);
    unpackOrder(ord, mOrder);
    mActiveOrder.store(ord, std::memory_order_relaxed);
    mOrderPhase = 0; mOrderGain = 1.0f;
    mOrderStep = 1.0f / std::max(1.0f, 0.005f * fs); // 5 ms
}

static_assert(kNumBlocks <= 20, "l'indice di permutazione di più di 20 blocchi non sta in 64 bit");

// Codice di Lehmer: per ogni posizione, quanti dei blocchi non ancora usati hanno un indice più piccolo; le cifre
// (in base kNumBlocks, kNumBlocks-1, …, 1) formano un numero da 0 a kNumBlocks! - 1. Solo permutazioni valide (setOrder).
uint64_t EffectChain::packOrder(const int* blocks) noexcept {
    bool used[kNumBlocks] = {};
    uint64_t v = 0;
    for (int i = 0; i < kNumBlocks; ++i) {
        const int b = std::clamp(blocks[i], 0, kNumBlocks - 1);
        int digit = 0;
        for (int j = 0; j < b; ++j) if (!used[j]) ++digit;
        used[b] = true;
        v = v * static_cast<uint64_t>(kNumBlocks - i) + static_cast<uint64_t>(digit);
    }
    return v;
}

void EffectChain::unpackOrder(uint64_t packed, int* blocks) noexcept {
    int digits[kNumBlocks];
    for (int i = kNumBlocks - 1; i >= 0; --i) {
        const uint64_t base = static_cast<uint64_t>(kNumBlocks - i);
        digits[i] = static_cast<int>(packed % base);
        packed /= base;
    }
    bool used[kNumBlocks] = {};
    for (int i = 0; i < kNumBlocks; ++i) {
        int d = digits[i];
        for (int j = 0; j < kNumBlocks; ++j) {
            if (used[j]) continue;
            if (d-- == 0) { blocks[i] = j; used[j] = true; break; }
        }
    }
}

uint64_t EffectChain::defaultOrder() noexcept {
    int d[kNumBlocks];
    for (int i = 0; i < kNumBlocks; ++i) d[i] = i;
    return packOrder(d);
}

bool EffectChain::setOrder(const int* blocks, int n) noexcept {
    if (blocks == nullptr || n != kNumBlocks) return false;
    bool seen[kNumBlocks] = {};
    for (int i = 0; i < n; ++i) {
        if (blocks[i] < 0 || blocks[i] >= kNumBlocks || seen[blocks[i]]) return false;
        seen[blocks[i]] = true;
    }
    mRequestedOrder.store(packOrder(blocks), std::memory_order_relaxed);
    return true;
}

void EffectChain::process(const float* in, float* outL, float* outR, int n, const ParamStore& params) noexcept {
    params.snapshot(p); // una lettura atomica per parametro per callback
    float inPk = 0.0f, outPk = 0.0f, gr = 0.0f;
    for (int off = 0; off < n; off += kMaxBlock) {
        const int len = std::min(kMaxBlock, n - off);
        processBlock(in + off, outL + off, outR + off, len);
        inPk = std::max(inPk, inPeakHold);
        outPk = std::max(outPk, outPeakHold);
        gr = std::max(gr, grHold);
    }
    // Picchi "max-hold": l'UI li azzera leggendoli con exchange().
    if (inPk > inputPeak.load(std::memory_order_relaxed)) inputPeak.store(inPk, std::memory_order_relaxed);
    if (outPk > outputPeak.load(std::memory_order_relaxed)) outputPeak.store(outPk, std::memory_order_relaxed);
    if (gr > compGainReductionDb.load(std::memory_order_relaxed)) compGainReductionDb.store(gr, std::memory_order_relaxed);
    gateOpen.store(gate.isOpen() || !on(p[kGateOn]), std::memory_order_relaxed);
}

// Effetto mono in-place su "buf" con bypass a dissolvenza (zero CPU se spento).
template <typename F>
void EffectChain::mono(dsp::BypassRamp& by, int onId, int n, F&& fx) noexcept {
    by.set(on(p[onId]));
    if (by.fullyOff()) return;
    float* x = buf.data();
    if (by.fullyOn()) { fx(x, n); return; }
    std::memcpy(dry.data(), x, sizeof(float) * n);
    fx(x, n);
    by.crossfade(dry.data(), x, n);
}

template <typename F>
void EffectChain::stereo(dsp::BypassRamp& by, int onId, float* L, float* R, int n, F&& fx) noexcept {
    by.set(on(p[onId]));
    if (by.fullyOff()) return;
    if (by.fullyOn()) { fx(L, R, n); return; }
    std::memcpy(dryL.data(), L, sizeof(float) * n);
    std::memcpy(dryR.data(), R, sizeof(float) * n);
    fx(L, R, n);
    dsp::crossfadeStereo(by, dryL.data(), dryR.data(), L, R, n);
}

// Ritorna true se l'effetto con coda va elaborato in questo blocco.
bool EffectChain::updateTail(Tail& t, int onId, const float* L, const float* R, const float* dL, const float* dR,
                             int n) noexcept {
    // chiamata DOPO l'elaborazione: misura la coda prodotta (uscita - ingresso)
    if (on(p[onId]) || !t.active) { t.quietSamples = 0; return t.active; }
    float pk = 0.0f;
    for (int i = 0; i < n; ++i) pk = std::max(pk, std::max(std::fabs(L[i] - dL[i]), std::fabs(R[i] - dR[i])));
    if (pk < 1.0e-5f) t.quietSamples += n; else t.quietSamples = 0;
    if (t.quietSamples > tailHoldSamples) { t.active = false; t.needsClear = true; }
    return t.active;
}

void EffectChain::blendTail(Tail& t, bool isOn, float blend, float* L, float* R, const float* dL, const float* dR,
                            int n) noexcept {
    const float b = std::clamp(blend, 0.0f, 1.0f);
    // a effetto spento (coda che si spegne) la chitarra torna piena: il mix agisce solo a effetto acceso
    const float dryT = isOn ? std::min(1.0f, 2.0f * (1.0f - b)) : 1.0f;
    const float wetT = isOn ? std::min(1.0f, 2.0f * b) : 1.0f;
    if (t.dryG == 1.0f && t.wetG == 1.0f && dryT == 1.0f && wetT == 1.0f) return;
    const float inv = 1.0f / static_cast<float>(n);
    const float di = (dryT - t.dryG) * inv, wi = (wetT - t.wetG) * inv;
    float dg = t.dryG, wg = t.wetG;
    for (int i = 0; i < n; ++i) {
        dg += di; wg += wi;
        L[i] = dg * dL[i] + wg * (L[i] - dL[i]);
        R[i] = dg * dR[i] + wg * (R[i] - dR[i]);
    }
    t.dryG = dryT; t.wetG = wetT;
}

void EffectChain::irRun(int s, dsp::IrFilter* f, bool wasRunning, const float* L, const float* R, float* w, float* wr, int n) noexcept {
    f->conv.process(L, w, n);
    if (R) f->convR.process(R, wr, n);
    dsp::IrFilter* old = mIr[s].previous();
    if (old == nullptr || !wasRunning) return; // a fine blocco la precedente (se c'è) si restituisce
    if (old != irSwapFrom[s]) { irSwapFrom[s] = old; irSwapPos[s] = -std::min(f->taps, irSwapWarm); } // scambio appena avvenuto
    irSwapUsed[s] = true;
    // la precedente continua con la sua memoria (stessa entrata); la nuova, partita da zero, prima si riempie (pos < 0: si sente
    // solo la precedente), poi in 20 ms si passa dall'una all'altra, a somma costante (segnali simili e in fase: niente buchi)
    float* o = irOld.data();
    old->conv.process(L, o, n);
    float* orr = irOldR.data();
    if (R) { if (old->convR.ready()) old->convR.process(R, orr, n); else std::memcpy(orr, o, sizeof(float) * n); }
    const float inv = 1.0f / static_cast<float>(irSwapLen);
    int pos = irSwapPos[s];
    for (int i = 0; i < n; ++i) {
        const float t = std::clamp(static_cast<float>(++pos) * inv, 0.0f, 1.0f);
        const float g = 0.5f - 0.5f * std::cos(dsp::kPi * t);
        w[i] = o[i] + (w[i] - o[i]) * g;
        if (R) wr[i] = orr[i] + (wr[i] - orr[i]) * g;
    }
    irSwapPos[s] = pos;
    if (pos >= irSwapLen) { mIr[s].donePrevious(); irSwapFrom[s] = nullptr; irSwapUsed[s] = false; }
}

bool EffectChain::ampWet(int k, const float* in, float* out, int n, float& r0, float& r1) noexcept {
    const LoadedModel* model = mSlots[k].acquire(); // adotta un nuovo modello se pubblicato
    const int onId = k == 0 ? kAmp1On : kAmp2On;
    const int inId = k == 0 ? kAmp1InDb : kAmp2InDb;
    const int outId = k == 0 ? kAmp1OutDb : kAmp2OutDb;
    r0 = r1 = 0.0f;

    if (model == nullptr || !model->playable()) { ampBy[k].reset(false); return false; }
    ampBy[k].set(on(p[onId]));
    if (ampBy[k].fullyOff()) return false; // slot spento: zero CPU

    const float norm = on(p[kAmpNormalize]) ? model->normGain : 1.0f;
    ampIn[k].setTarget(dsp::dbToGain(p[inId]));
    ampOut[k].setTarget(dsp::dbToGain(p[outId]) * norm);

    float* a = ampInBuf.data();
    std::memcpy(a, in, sizeof(float) * n);
    ampIn[k].apply(a, n);
    if (model->pnam) model->pnam->process(a, out, n, &p[pnamCtlBase(k)]); // NAM parametrico: manopole del modello dal ParamStore
    else model->dsp->process(&a, &out, n); // inferenza A2 (fast-path) in float32
    ampOut[k].apply(out, n);

    // IR (cabinet) dopo il modello: zero latenza, dissolvenza all'accensione/spegnimento, ferma (0 CPU) quando è spenta
    if (dsp::IrFilter* f = mIr[k].acquire()) {
        const bool wantOn = on(p[k == 0 ? kAmp1IrOn : kAmp2IrOn]);
        const bool wasRunning = !irBy[k].fullyOff();
        if (!wasRunning && wantOn) f->conv.reset(); // era ferma: la memoria è vecchia
        irBy[k].set(wantOn);
        if (!irBy[k].fullyOff()) {
            float* w = irBuf.data();
            irRun(k, f, wasRunning, out, nullptr, w, nullptr, n);
            irGain[k].setTarget(dsp::dbToGain(p[k == 0 ? kAmp1IrDb : kAmp2IrDb]));
            irGain[k].apply(w, n);
            if (irBy[k].fullyOn()) std::memcpy(out, w, sizeof(float) * n);
            else { irBy[k].crossfade(out, w, n); std::memcpy(out, w, sizeof(float) * n); }
        }
    } else {
        irBy[k].reset(false);
    }

    r0 = ampBy[k].current; r1 = ampBy[k].target;
    ampBy[k].current = ampBy[k].target;
    return true;
}

void EffectChain::runAmp(int k, int n) noexcept {
    float r0, r1;
    float* b = ampOutBuf.data();
    if (!ampWet(k, buf.data(), b, n, r0, r1)) return;
    float* x = buf.data();
    if (r0 == 1.0f && r1 == 1.0f) { std::memcpy(x, b, sizeof(float) * n); return; }
    const float inc = (r1 - r0) / static_cast<float>(n);
    float m = r0;
    for (int i = 0; i < n; ++i) { m += inc; x[i] += (b[i] - x[i]) * m; }
}

// Due NAM affiancati. Serie: out = (1-b)·primo + b·(primo→secondo). Parallelo (legge a potenza costante):
// out = cos(b·π/2)·primo + sin(b·π/2)·secondo; se uno dei due è spento o vuoto passa solo l'altro.
void EffectChain::runAmpPair(int first, int second, int n) noexcept {
    float* x = buf.data();
    if (idx(p[kAmpRouting]) == 0) {
        serialBlend.setTarget(std::clamp(p[kAmpSerialBlend], 0.0f, 1.0f));
        runAmp(first, n);
        if (serialBlend.isSteady() && serialBlend.current >= 1.0f) { runAmp(second, n); return; }
        float* y1 = pairIn.data();
        std::memcpy(y1, x, sizeof(float) * n);
        runAmp(second, n);
        const float g0 = serialBlend.current, inc = (serialBlend.target - g0) / static_cast<float>(n);
        float g = g0;
        for (int i = 0; i < n; ++i) { g += inc; x[i] = y1[i] + (x[i] - y1[i]) * g; }
        serialBlend.current = serialBlend.target;
        return;
    }

    parallelBlend.setTarget(std::clamp(p[kAmpParallelBlend], 0.0f, 1.0f));
    float* in = pairIn.data();
    std::memcpy(in, x, sizeof(float) * n);
    float a0, a1, b0, b1;
    const bool hasA = ampWet(first, in, wetA.data(), n, a0, a1);
    const bool hasB = ampWet(second, in, wetB.data(), n, b0, b1);
    const float bl0 = parallelBlend.current, bl1 = parallelBlend.target;
    parallelBlend.current = bl1;
    if (!hasA && !hasB) return; // entrambi spenti: passa il segnale
    const float* wa = hasA ? wetA.data() : in; // (peso nullo se assente)
    const float* wb = hasB ? wetB.data() : in;
    const float h = 0.5f * dsp::kPi;
    const float gA0 = std::cos(bl0 * h), gA1 = std::cos(bl1 * h), gB0 = std::sin(bl0 * h), gB1 = std::sin(bl1 * h);
    const float inv = 1.0f / static_cast<float>(n);
    for (int i = 0; i < n; ++i) {
        const float t = static_cast<float>(i + 1) * inv;
        const float ra = a0 + (a1 - a0) * t, rb = b0 + (b1 - b0) * t;
        const float gA = gA0 + (gA1 - gA0) * t, gB = gB0 + (gB1 - gB0) * t;
        // interpolazione fra i quattro stati (entrambi / solo A / solo B / nessuno)
        x[i] = ra * rb * (gA * wa[i] + gB * wb[i]) + ra * (1.0f - rb) * wa[i] + (1.0f - ra) * rb * wb[i] +
               (1.0f - ra) * (1.0f - rb) * in[i];
    }
}

void EffectChain::toMono(const float* L, const float* R, int n) noexcept {
    float* x = buf.data();
    for (int i = 0; i < n; ++i) x[i] = 0.5f * (L[i] + R[i]);
    mStereo = false;
}

void EffectChain::toStereo(float* L, float* R, int n) noexcept {
    std::memcpy(L, buf.data(), sizeof(float) * n);
    std::memcpy(R, buf.data(), sizeof(float) * n);
    mStereo = true;
}

void EffectChain::runBlock(int block, float* L, float* R, int n) noexcept {
    switch (block) {
        case kBlkGate:
            if (!gateBy.fullyOff() || on(p[kGateOn])) {
                if (mStereo) toMono(L, R, n);
                mono(gateBy, kGateOn, n, [&](float* b, int len) {
                    gate.setThresholdDb(p[kGateThresholdDb]);
                    gate.setRelease(p[kGateReleaseMs]);
                    gate.process(b, len);
                });
            }
            break;
        case kBlkComp:
            if (!compBy.fullyOff() || on(p[kCompOn])) {
                if (mStereo) toMono(L, R, n);
                mono(compBy, kCompOn, n, [&](float* b, int len) {
                    const int mode = idx(p[kCompMode]);
                    if (mode != mCompModeLast) { comp.clear(); dcomp.clear(); mCompModeLast = mode; } // niente code del modo precedente
                    if (mode == 2) {
                        dcomp.set(p[kCompSustain], p[kCompLevelDb], p[kCompMix]);
                        dcomp.process(b, len);
                        grHold = dcomp.gainReductionDb();
                        return;
                    }
                    if (mode == 0) {
                        comp.setSimple(p[kCompSustain], p[kCompLevelDb], p[kCompMix]);
                    } else {
                        dsp::Compressor::Settings s;
                        s.thresholdDb = p[kCompThresholdDb];
                        s.ratio = p[kCompRatio];
                        s.attackMs = p[kCompAttackMs];
                        s.releaseMs = p[kCompReleaseMs];
                        s.kneeDb = p[kCompKneeDb];
                        s.makeupDb = p[kCompMakeupDb];
                        s.mix = p[kCompMix];
                        s.scHpfHz = p[kCompScHpfHz];
                        comp.setAdvanced(s);
                    }
                    comp.process(b, len);
                    grHold = comp.gainReductionDb();
                });
            }
            break;
        case kBlkBoost:
            if (!boostBy.fullyOff() || on(p[kBoostOn])) {
                if (mStereo) toMono(L, R, n);
                mono(boostBy, kBoostOn, n, [&](float* b, int len) {
                    boost.setParams(idx(p[kBoostType]), p[kBoostGainDb]);
                    boost.process(b, len);
                });
            }
            break;
        case kBlkDrive:
            if (!driveBy.fullyOff() || on(p[kDriveOn])) {
                if (mStereo) toMono(L, R, n);
                mono(driveBy, kDriveOn, n, [&](float* b, int len) {
                    drive.setParams(idx(p[kDriveType]), p[kDriveGain], p[kDriveTone], p[kDriveLevelDb], p[kDriveMix]);
                    drive.process(b, len);
                });
            }
            break;
        case kBlkNam1:
        case kBlkNam2: {
            const int k = block == kBlkNam1 ? 0 : 1;
            // il downmix serve solo se il modello suonerà davvero (slot vuoto o spento: niente)
            if (mStereo && (mSlots[k].acquire() != nullptr) && (on(p[k == 0 ? kAmp1On : kAmp2On]) || !ampBy[k].fullyOff()))
                toMono(L, R, n);
            if (!mStereo) runAmp(k, n);
            break;
        }
        case kBlkEq:
            if (!eqBy.fullyOff() || on(p[kEqOn])) {
                if (mStereo) toMono(L, R, n);
                mono(eqBy, kEqOn, n, [&](float* b, int len) {
                    const int mode = idx(p[kEqMode]);
                    if (mode != mEqModeLast) { eq.clear(); paramEq.clear(); mEqModeLast = mode; } // niente code del modo precedente
                    if (mode == 1) {
                        dsp::ParamEq::Settings q;
                        q.hpfHz = p[kEqHpfHz]; q.lpfHz = p[kEqLpfHz];
                        q.lsHz = p[kEqLsHz]; q.lsDb = p[kEqLsDb];
                        q.p1Hz = p[kEqP1Hz]; q.p1Db = p[kEqP1Db]; q.p1Q = p[kEqP1Q];
                        q.p2Hz = p[kEqP2Hz]; q.p2Db = p[kEqP2Db]; q.p2Q = p[kEqP2Q];
                        q.hsHz = p[kEqHsHz]; q.hsDb = p[kEqHsDb]; q.levelDb = p[kEqLevelDb];
                        paramEq.setParams(q);
                        paramEq.process(b, len);
                    } else {
                        eq.setParams(p[kEqBassDb], p[kEqMidDb], p[kEqMidHz], p[kEqTrebleDb]);
                        eq.process(b, len);
                    }
                });
            }
            break;
        case kBlkChorus:
            // Chorus: mono -> stereo (anche il dry diventa stereo identico L=R)
            chorusBy.set(on(p[kChorusOn]));
            if (!chorusBy.fullyOff()) {
                if (mStereo) toMono(L, R, n);
                const float* x = buf.data();
                chorus.setParams(idx(p[kChorusMode]), p[kChorusRateHz], p[kChorusDepth], p[kChorusMix]);
                chorus.process(x, L, R, n);
                if (!chorusBy.fullyOn()) dsp::crossfadeStereo(chorusBy, x, x, L, R, n);
                mStereo = true;
            }
            break;
        case kBlkPhaser:
            if (!phaserBy.fullyOff() || on(p[kPhaserOn])) {
                if (!mStereo) toStereo(L, R, n);
                stereo(phaserBy, kPhaserOn, L, R, n, [&](float* l, float* r, int len) {
                    phaser.setParams(idx(p[kPhaserStages]), p[kPhaserRateHz], p[kPhaserDepth], p[kPhaserFeedback], p[kPhaserMix]);
                    phaser.process(l, r, len);
                });
            }
            break;
        case kBlkWah:
            if (!wahBy.fullyOff() || on(p[kWahOn])) {
                if (mStereo) toMono(L, R, n);
                if (wahBy.fullyOff()) wah.clear(); // era spento: lo stato del filtro è vecchio
                mono(wahBy, kWahOn, n, [&](float* b, int len) {
                    dsp::AutoWah::Settings q;
                    q.mode = idx(p[kWahMode]); q.type = idx(p[kWahType]);
                    q.freq01 = p[kWahFreq]; q.range01 = p[kWahRange]; q.sens01 = p[kWahSens]; q.q01 = p[kWahQ];
                    q.rateHz = p[kWahRateHz]; q.attackMs = p[kWahAttackMs]; q.decayMs = p[kWahDecayMs];
                    q.down = on(p[kWahDirection]); q.mix01 = p[kWahMix]; q.voice = idx(p[kWahVoice]);
                    wah.set(q);
                    wah.process(b, len);
                });
            }
            break;
        case kBlkPitch:
            if (!pitchBy.fullyOff() || on(p[kPitchOn])) {
                if (mStereo) toMono(L, R, n);
                if (pitchBy.fullyOff()) pitch.clear(); // era spento: le linee di ritardo sono vecchie
                mono(pitchBy, kPitchOn, n, [&](float* b, int len) {
                    dsp::Octaver::Settings q;
                    q.mode = idx(p[kPitchMode]); q.dry = p[kPitchDry]; q.m1 = p[kPitchM1]; q.m2 = p[kPitchM2];
                    q.p1 = p[kPitchP1]; q.p2 = p[kPitchP2]; q.detuneCents = p[kPitchDetune];
                    q.attack01 = p[kPitchAttack]; q.filter01 = p[kPitchFilter]; q.drive01 = p[kPitchDrive];
                    q.shiftSemis = p[kPitchShift]; q.shiftMix = p[kPitchShiftMix];
                    q.q01 = p[kPitchQ]; q.dryFx = idx(p[kPitchDryFx]);
                    pitch.set(q);
                    pitch.process(b, len);
                });
            }
            break;
        case kBlkTremolo: {
            // Tremolo: mono finché non serve il secondo canale (auto-pan o L/R sfasati); spento = niente CPU
            const bool isOn = on(p[kTremoloOn]);
            tremolo.setParams(idx(p[kTremoloMode]), idx(p[kTremoloWave]), p[kTremoloRateHz], p[kTremoloDepth],
                              p[kTremoloSmooth], p[kTremoloDuty], p[kTremoloStereo], isOn);
            if (tremolo.idle()) break;
            if (mStereo || tremolo.needsStereo()) {
                if (!mStereo) toStereo(L, R, n);
                tremolo.processStereo(L, R, n);
            } else {
                tremolo.processMono(buf.data(), n);
            }
            break;
        }
        case kBlkRotary: {
            // Rotary (Leslie): un ingresso (un segnale stereo davanti si somma, come nel mobile vero), due microfoni in
            // uscita: rende stereo. Spento e dissolto = zero CPU, segnale invariato. All'accensione dissolvenza dal segnale
            // com'era (anche stereo) a quello del rotary; i rotori ripartono dalla velocità e dall'angolo in cui erano.
            const bool isOn = on(p[kRotaryOn]);
            if (rotaryBy.fullyOff() && !isOn) break;
            rotary.set(rotarySettings());
            if (rotaryBy.fullyOff()) rotary.clear(); // era spento: linee di ritardo e filtri hanno memoria vecchia
            rotaryBy.set(isOn);
            const bool wasStereo = mStereo;
            // Mix: il segnale com'era (stereo o mono) contro quello del Leslie; si somma alla dissolvenza di accensione
            const float mixT = std::clamp(p[kRotaryMix], 0.0f, 1.0f);
            const bool needDry = !rotaryBy.fullyOn() || mixT < 1.0f || rotaryMixCur < 1.0f;
            if (wasStereo) {
                if (needDry) {
                    std::memcpy(dryL.data(), L, sizeof(float) * n);
                    std::memcpy(dryR.data(), R, sizeof(float) * n);
                }
                toMono(L, R, n);
            }
            const float* x = buf.data();
            rotary.process(x, L, R, n);
            if (needDry) {
                const float* dL = wasStereo ? dryL.data() : x;
                const float* dR = wasStereo ? dryR.data() : x;
                const float invN = 1.0f / static_cast<float>(n);
                const float incB = (rotaryBy.target - rotaryBy.current) * invN;
                const float incM = (mixT - rotaryMixCur) * invN;
                float b = rotaryBy.current, mx = rotaryMixCur;
                for (int i = 0; i < n; ++i) {
                    b += incB; mx += incM;
                    const float m = b * mx;
                    L[i] = dL[i] + (L[i] - dL[i]) * m;
                    R[i] = dR[i] + (R[i] - dR[i]) * m;
                }
                rotaryBy.current = rotaryBy.target;
            }
            rotaryMixCur = mixT;
            mStereo = true;
            break;
        }
        case kBlkPad: {
            // Pad (7z21): il pulito passa invariato (anche stereo); il congelato è mono, preso da (L+R)/2 se arriva stereo, ed
            // è uguale sui due canali. Spento, fuori dalla Board e senza strati né catture: zero CPU, segnale invariato. Sulla
            // Board l'anello e il rivelatore d'attacchi (sul DI) girano anche da spento. Gli strati continuano anche a Pad
            // spento (cambio di preset): sono una coda.
            const bool isOn = on(p[kPadOn]);
            const bool board = mPadOnBoard.load(std::memory_order_relaxed);
            if (!isOn && !board && !pad.busy()) break;
            const dsp::Pad::Settings s = padSettings();
            if (mStereo) {
                float* m = wetA.data();
                for (int i = 0; i < n; ++i) m[i] = 0.5f * (L[i] + R[i]);
                pad.process(diBuf.data(), m, L, R, n, s, isOn, board);
            } else {
                float* x = buf.data();
                pad.process(diBuf.data(), x, x, nullptr, n, s, isOn, board);
            }
            break;
        }
        case kBlkDelay: {
            // Delay con code
            Tail& t = delayTail;
            const bool isOn = on(p[kDelayOn]);
            // Hold (7z20): con il delay spento e già silenzioso non c'è niente da tenere. La richiesta si rifiuta finché non
            // torna a zero: niente aggancio a sorpresa quando il delay si riaccende.
            const bool holdReq = mDelayHoldReq.load(std::memory_order_relaxed);
            if (!holdReq) mHoldRefused = false;
            else if (!mHoldReqPrev && !t.active && !isOn) mHoldRefused = true;
            mHoldReqPrev = holdReq;
            t.feed.set(isOn);
            if (isOn && !t.active) {
                if (t.needsClear) { delay.clear(); t.needsClear = false; } // raro: riattivato prima del termine della pulizia
                t.active = true; t.quietSamples = 0;
            }
            if (t.active) {
                if (!mStereo) toStereo(L, R, n);
                std::memcpy(dryL.data(), L, sizeof(float) * n);
                std::memcpy(dryR.data(), R, sizeof(float) * n);
                delay.setHold(holdReq && !mHoldRefused, mDelayHoldElastic.load(std::memory_order_relaxed));
                delay.setParams(idx(p[kDelayModel]), p[kDelayTimeMs], p[kDelayFeedback], p[kDelayMix], p[kDelayTone],
                                p[kDelayMod], on(p[kDelayPingPong]), on(p[kDelayMulti]), idx(p[kDelayPattern]),
                                p[kDelayShimmer], p[kDelayDuck], p[kDelayDuckRelease]);
                delay.process(L, R, n, t.feed.current, t.feed.target);
                t.feed.current = t.feed.target;
                // con l'hold attivo il loop non è mai silenzioso: il blocco resta attivo anche a delay spento (coda infinita)
                const bool live = updateTail(t, kDelayOn, L, R, dryL.data(), dryR.data(), n); // misura PRIMA del mix
                blendTail(t, isOn, p[kDelayBlend], L, R, dryL.data(), dryR.data(), n);
                if (!live) {
                    delay.beginIncrementalClear(); // spegne anche l'hold (loop silenzioso a delay spento)
                    if (holdReq) mHoldRefused = true;
                }
            } else if (t.needsClear) {
                if (delay.clearIncremental(16384)) t.needsClear = false; // pulizia distribuita a effetto inattivo
            }
            delayHoldState.store(mHoldRefused ? 3 : delay.holdState(), std::memory_order_relaxed);
            break;
        }
        case kBlkReverb: {
            // Riverbero con code
            Tail& t = reverbTail;
            const bool isOn = on(p[kReverbOn]);
            t.feed.set(isOn);
            if (isOn && !t.active) {
                if (t.needsClear) { reverb.clear(); t.needsClear = false; } // buffer piccoli: pulizia immediata
                t.active = true; t.quietSamples = 0;
            }
            if (t.active) {
                if (!mStereo) toStereo(L, R, n);
                std::memcpy(dryL.data(), L, sizeof(float) * n);
                std::memcpy(dryR.data(), R, sizeof(float) * n);
                reverb.setParams(idx(p[kReverbType]), p[kReverbSize], p[kReverbDecay], p[kReverbDamp],
                                 p[kReverbPredelayMs], p[kReverbMix], p[kReverbShimmer],
                                 p[kReverbSwellMs], idx(p[kReverbInterval]), p[kReverbMod]);
                reverb.process(L, R, n, t.feed.current, t.feed.target);
                t.feed.current = t.feed.target;
                updateTail(t, kReverbOn, L, R, dryL.data(), dryR.data(), n); // misura PRIMA del mix
                blendTail(t, isOn, p[kReverbBlend], L, R, dryL.data(), dryR.data(), n);
            }
            break;
        }
        case kBlkPnam: {
            // Pedale NAM parametrico. Vuoto o spento (e dissolto) = zero CPU. Mono come i NAM.
            PnamVoice* v = mPedal.acquire();
            if (v == nullptr) { pedalBy.reset(false); break; }
            if (!pedalBy.fullyOff() || on(p[kPnamFxOn])) {
                if (mStereo) toMono(L, R, n);
                mono(pedalBy, kPnamFxOn, n, [&](float* b, int len) {
                    pedalIn.setTarget(dsp::dbToGain(p[kPnamFxInDb]));
                    pedalIn.apply(b, len);
                    float* w = wetA.data();
                    v->process(b, w, len, &p[pnamCtlBase(kPnamFxInstance)]);
                    pedalOut.setTarget(dsp::dbToGain(p[kPnamFxOutDb]));
                    pedalOut.apply(w, len);
                    std::memcpy(b, w, sizeof(float) * len);
                });
            }
            break;
        }
        case kBlkIr: {
            // IR libera. Spenta (e dissolta) = zero CPU. Il segnale resta mono o stereo com'è; con segnale stereo i due canali
            // passano nella stessa IR (due filtri con la stessa risposta). out = originale + (IR·livello − originale)·quota.
            dsp::IrFilter* f = mIr[kIrFxSlot].acquire();
            if (!f) { irFxAmt = 0.0f; irFxWasOff = true; break; }
            const float target = on(p[kIrFxOn]) ? std::clamp(p[kIrFxMix], 0.0f, 1.0f) : 0.0f;
            if (irFxAmt == 0.0f && target == 0.0f) { irFxWasOff = true; break; }
            const bool wasRunning = !irFxWasOff;
            if (irFxWasOff) { f->conv.reset(); f->convR.reset(); irFxWasOff = false; } // era ferma: la memoria è vecchia
            irFxGain.setTarget(dsp::dbToGain(p[kIrFxLevelDb]));
            const float g0 = irFxGain.current;
            const float a0 = irFxAmt, inc = (target - a0) / static_cast<float>(n);
            auto mixInto = [&](float* x, const float* w) {
                float a = a0;
                for (int i = 0; i < n; ++i) { a += inc; x[i] += (w[i] - x[i]) * a; }
            };
            float* w = irBuf.data();
            if (mStereo) {
                float* wr = irBufR.data();
                irRun(kIrFxSlot, f, wasRunning, L, R, w, wr, n);
                irFxGain.current = g0; irFxGain.apply(w, n);
                irFxGain.current = g0; irFxGain.apply(wr, n); // stesso guadagno su entrambi i canali
                mixInto(L, w);
                mixInto(R, wr);
            } else {
                float* x = buf.data();
                irRun(kIrFxSlot, f, wasRunning, x, nullptr, w, nullptr, n);
                irFxGain.apply(w, n);
                mixInto(x, w);
            }
            irFxAmt = target;
            break;
        }
        default: break;
    }
}

void EffectChain::processBlock(const float* in, float* L, float* R, int n) noexcept {
    float* x = buf.data();
    std::memcpy(x, in, sizeof(float) * n);
    // IR nuove adottate qui, anche se il loro blocco oggi non suona (modello spento o assente): install() non resta in attesa
    for (auto& h : mIr) h.acquire();

    dc.process(x, n);
    inGain.setTarget(dsp::dbToGain(p[kInputGainDb]));
    inGain.apply(x, n);
    inPeakHold = dsp::peakOf(x, n);
    // il DI calibrato per il rivelatore d'attacchi del Pad (solo se il Pad può ascoltare)
    if (on(p[kPadOn]) || mPadOnBoard.load(std::memory_order_relaxed) || pad.busy()) std::memcpy(diBuf.data(), x, sizeof(float) * n);
    grHold = 0.0f;

    // Nuovo ordine: dissolvenza in uscita, cambio, dissolvenza in entrata (niente click)
    const uint64_t want = mRequestedOrder.load(std::memory_order_relaxed);
    if (mOrderPhase == 0 && want != mActiveOrder.load(std::memory_order_relaxed)) mOrderPhase = 1;
    if (mOrderPhase == 1 && mOrderGain <= 0.0f) {
        unpackOrder(want, mOrder);
        mActiveOrder.store(want, std::memory_order_relaxed);
        mOrderPhase = 2;
    }

    mStereo = false;
    for (int i = 0; i < kNumBlocks; ++i) {
        const int b = mOrder[i];
        const bool nam = b == kBlkNam1 || b == kBlkNam2;
        const int next = i + 1 < kNumBlocks ? mOrder[i + 1] : -1;
        if (nam && (next == kBlkNam1 || next == kBlkNam2)) {
            // due NAM affiancati: serie o parallelo con blend (sempre in mono)
            const int k1 = b == kBlkNam1 ? 0 : 1, k2 = 1 - k1;
            const bool any = (mSlots[0].acquire() != nullptr) || (mSlots[1].acquire() != nullptr);
            if (mStereo && any) toMono(L, R, n);
            if (!mStereo) runAmpPair(k1, k2, n);
            ++i;
            continue;
        }
        runBlock(b, L, R, n);
    }
    if (!mStereo) toStereo(L, R, n);

    // --------------------------- Master + limitatore di sicurezza ---------------------------
    masterGain.setTarget(dsp::dbToGain(p[kMasterDb]));
    {
        const float start = masterGain.current, end = masterGain.target;
        const float inc = (end - start) / static_cast<float>(n);
        float g = start, pk = 0.0f;
        float og = mOrderGain;
        const float ostep = mOrderPhase == 1 ? -mOrderStep : (mOrderPhase == 2 ? mOrderStep : 0.0f);
        for (int i = 0; i < n; ++i) {
            g += inc;
            og = std::clamp(og + ostep, 0.0f, 1.0f);
            const float l = dsp::safetyClip(L[i] * g * og);
            const float r = dsp::safetyClip(R[i] * g * og);
            L[i] = l; R[i] = r;
            pk = std::max(pk, std::max(std::fabs(l), std::fabs(r)));
        }
        mOrderGain = og;
        if (mOrderPhase == 2 && og >= 1.0f) mOrderPhase = 0;
        masterGain.current = end;
        outPeakHold = pk;
    }

    // IR precedenti non servite in questo blocco (IR spenta, modello spento, blocco saltato): si restituiscono subito
    for (int s = 0; s < kNumIrs; ++s) {
        if (!irSwapUsed[s] && mIr[s].previous() != nullptr) { mIr[s].donePrevious(); irSwapFrom[s] = nullptr; }
        irSwapUsed[s] = false;
    }
}

} // namespace engine
