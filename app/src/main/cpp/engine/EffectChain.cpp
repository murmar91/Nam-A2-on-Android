#include "EffectChain.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "NAM/dsp.h"

namespace engine {

static_assert(sizeof(NAM_SAMPLE) == sizeof(float),
              "Compilare NeuralAmpModelerCore con NAM_SAMPLE_FLOAT (vedi CMakeLists.txt)");

namespace {
inline bool on(float v) noexcept { return v > 0.5f; }
inline int idx(float v) noexcept { return static_cast<int>(v + 0.5f); }
} // namespace

dsp::Rotary::Settings EffectChain::rotarySettings(const float* q) noexcept {
    dsp::Rotary::Settings s;
    s.speed = idx(q[kRotarySpeed]);
    s.drive01 = q[kRotaryDrive];
    s.volumeDb = q[kRotaryVolumeDb];
    s.balance01 = q[kRotaryBalance];
    return s;
}

dsp::Pad::Settings EffectChain::padSettings(const float* q) noexcept {
    dsp::Pad::Settings s;
    s.mode = std::clamp(idx(q[kPadMode]), 0, 2);
    s.dryDb = q[kPadDryDb];
    s.effectDb = q[kPadEffectDb];
    s.speed = q[kPadSpeed];
    s.gliss = q[kPadGliss];
    s.autoAttack = on(q[kPadAutoAttack]);
    s.sens = q[kPadSens];
    s.memory = q[kPadMemory];
    s.character = q[kPadCharacter];
    s.tone = q[kPadTone];
    return s;
}

EffectChain::EffectChain() {
    const Topology t = defaultTopology();
    for (auto& s : mTopoSlots) s = t;
    mTopoLast = t;
    adoptTopology(t, false);
}

void EffectChain::prepare(double sampleRate, const ParamStore& params) {
    mSampleRate = sampleRate;
    const float fs = static_cast<float>(sampleRate);

    for (auto* v : {&buf, &dry, &ampInBuf, &ampOutBuf, &dryL, &dryR, &pairIn, &wetA, &wetB, &irBuf, &irBufR, &irOld, &irOldR, &diBuf,
                    &splitIn, &splitInR, &leftL, &leftR}) v->assign(kMaxBlock, 0.0f);
    // stream fermo: nessuna dissolvenza fra IR in corso (una IR precedente rimasta in sospeso si restituisce)
    irSwapLen = std::max(1, static_cast<int>(std::lround(kIrSwapSeconds * sampleRate)));
    irSwapWarm = static_cast<int>(std::lround(kIrSwapWarmSeconds * sampleRate));
    for (int s = 0; s < kNumIrs; ++s) { mIr[s].donePrevious(); irSwapFrom[s] = nullptr; irSwapPos[s] = 0; irSwapUsed[s] = false; }

    params.snapshot(p);
    p2 = p;
    for (int r = 0; r < kFxParamCount; ++r) p2[static_cast<size_t>(kFxParamIds[static_cast<size_t>(r)])] = p[static_cast<size_t>(kFx2Base + r)];
    for (const auto& e : kFxExtra) p2[static_cast<size_t>(e[0])] = p[static_cast<size_t>(e[1])];

    dc.prepare(fs);
    for (int k = 0; k < 2; ++k) {
        FxSet& F = fx[static_cast<size_t>(k)];
        const float* q = k == 0 ? p.data() : p2.data();
        F.gate.prepare(fs);
        F.comp.prepare(fs);
        F.dcomp.prepare(fs);
        F.compModeLast = 0;
        F.boost.prepare(fs);
        F.drive.prepare(fs, kMaxBlock);
        F.eq.prepare(fs);
        F.chorus.prepare(fs);
        F.phaser.prepare(fs);
        F.tremolo.prepare(fs);
        F.paramEq.prepare(fs);
        F.pitch.prepare(fs);
        F.wah.prepare(fs);
        F.rotary.prepare(fs, kMaxBlock);
        F.pad.prepare(sampleRate); // riavvio del motore o frequenza nuova: il congelato si svuota
        F.eqModeLast = 0;
        F.delay.prepare(fs);
        F.reverb.prepare(fs, kMaxBlock);
        F.irFxAmt = 0.0f; F.irFxWasOff = true; F.irFxGain.reset(dsp::dbToGain(q[kIrFxLevelDb]));
        F.pedalBy.reset(false); F.pedalIn.reset(dsp::dbToGain(q[kPnamFxInDb])); F.pedalOut.reset(dsp::dbToGain(q[kPnamFxOutDb]));
        if (PnamVoice* pv = const_cast<PnamVoice*>(F.pedal.owned())) pv->prepare(sampleRate);
        F.gateBy.reset(on(q[kGateOn]));
        F.compBy.reset(on(q[kCompOn]));
        F.boostBy.reset(on(q[kBoostOn]));
        F.driveBy.reset(on(q[kDriveOn]));
        F.eqBy.reset(on(q[kEqOn]));
        F.chorusBy.reset(on(q[kChorusOn]));
        F.phaserBy.reset(on(q[kPhaserOn]));
        F.pitchBy.reset(on(q[kPitchOn]));
        F.wahBy.reset(on(q[kWahOn]));
        // Rotary: rotori già alla velocità scelta (niente rampa all'avvio del motore)
        F.rotary.set(rotarySettings(q));
        F.rotary.resetMotion(idx(q[kRotarySpeed]));
        F.rotary.clear();
        F.rotaryBy.reset(on(q[kRotaryOn]));
        F.rotaryMixCur = std::clamp(q[kRotaryMix], 0.0f, 1.0f);
        for (Tail* t : {&F.delayTail, &F.reverbTail}) { t->feed.reset(false); t->active = false; t->quietSamples = 0; t->needsClear = false; }
        // hold del delay: il buffer è vuoto, la richiesta riparte da spenta (l'interfaccia la azzera all'avvio e all'arresto)
        F.holdReq.store(false, std::memory_order_relaxed);
        F.holdReqPrev = false; F.holdRefused = false;
    }
    delayHoldState.store(0, std::memory_order_relaxed);
    delayHoldState2.store(0, std::memory_order_relaxed);
    for (auto& s : mSlots) s.prepare(sampleRate, kMaxBlock);

    inGain.reset(dsp::dbToGain(p[kInputGainDb]));
    masterGain.reset(dsp::dbToGain(p[kMasterDb]));
    for (int k = 0; k < kNumSlots; ++k) {
        ampIn[k].reset(1.0f); ampOut[k].reset(1.0f); ampBy[k].reset(false);
        irBy[k].reset(false); irGain[k].reset(dsp::dbToGain(p[k == 0 ? kAmp1IrDb : kAmp2IrDb]));
    }
    tailHoldSamples = static_cast<int>(0.5 * sampleRate);
    serialBlend.reset(std::clamp(p[kAmpSerialBlend], 0.0f, 1.0f));
    parallelBlend.reset(std::clamp(p[kAmpParallelBlend], 0.0f, 1.0f));
    mMixInit = false;

    // a stream fermo la fila richiesta si adotta subito, senza dissolvenza
    if (mTopoMid.load(std::memory_order_acquire) & 4) mTopoFront = mTopoMid.exchange(mTopoFront, std::memory_order_acq_rel) & 3;
    adoptTopology(mTopoSlots[static_cast<size_t>(mTopoFront)], false);
    mOrderPhase = 0; mOrderGain = 1.0f;
    mOrderStep = 1.0f / std::max(1.0f, 0.005f * fs); // 5 ms
}

// ------------------------------------------------ la fila ------------------------------------------------

EffectChain::Topology EffectChain::defaultTopology() noexcept {
    int d[kNumBlocks];
    for (int i = 0; i < kNumBlocks; ++i) d[i] = i;
    return topologyFromOrder(d);
}

EffectChain::Topology EffectChain::topologyFromOrder(const int* blocks) noexcept {
    Topology t;
    for (int i = 0; i < kNumBlocks; ++i) t.item[t.n++] = static_cast<int8_t>(blocks[i]);
    for (int b = kBlk2Base; b < kNumBlocksAll; ++b) t.item[t.n++] = static_cast<int8_t>(b);
    t.item[t.n++] = kMarkSplit;
    t.item[t.n++] = kMarkRight;
    t.item[t.n++] = kMarkMix;
    t.split = false;
    return t;
}

bool EffectChain::validTopology(const int* items, int n) noexcept {
    if (items == nullptr || n != kTopoSize) return false;
    bool seen[kNumBlocksAll] = {};
    int marks = 0; // segnaposti visti, nell'ordine SPLIT, B, MIX
    for (int i = 0; i < n; ++i) {
        const int it = items[i];
        if (it == kMarkSplit || it == kMarkRight || it == kMarkMix) {
            const int want = marks == 0 ? kMarkSplit : (marks == 1 ? kMarkRight : kMarkMix);
            if (it != want) return false;
            ++marks;
            continue;
        }
        if (it < 0 || it >= kNumBlocksAll || seen[it]) return false;
        seen[it] = true;
    }
    return marks == 3;
}

bool EffectChain::setOrder(const int* blocks, int n) noexcept {
    if (blocks == nullptr || n != kNumBlocks) return false;
    bool seen[kNumBlocks] = {};
    for (int i = 0; i < n; ++i) {
        if (blocks[i] < 0 || blocks[i] >= kNumBlocks || seen[blocks[i]]) return false;
        seen[blocks[i]] = true;
    }
    const Topology t = topologyFromOrder(blocks);
    int items[kTopoSize];
    for (int i = 0; i < t.n; ++i) items[i] = t.item[i];
    return setTopology(items, t.n, false);
}

bool EffectChain::setTopology(const int* items, int n, bool split) noexcept {
    if (!validTopology(items, n)) return false;
    std::lock_guard<std::mutex> lock(mTopoWrite);
    Topology& t = mTopoSlots[static_cast<size_t>(mTopoBack)];
    t.n = n;
    for (int i = 0; i < n; ++i) t.item[i] = static_cast<int8_t>(items[i]);
    t.split = split;
    mTopoLast = t;
    // pubblica la copia scritta (bit 4 = nuova) e riprende quella che c'era in mezzo
    mTopoBack = mTopoMid.exchange(mTopoBack | 4, std::memory_order_acq_rel) & 3;
    return true;
}

EffectChain::Topology EffectChain::requestedTopology() const {
    std::lock_guard<std::mutex> lock(mTopoWrite);
    return mTopoLast;
}

void EffectChain::adoptTopology(const Topology& t, bool resetNew) noexcept {
    mTopoActive = t;
    mSplitOn = t.split;
    for (int& c : mSecN) c = 0;
    mPadInBranch[0] = mPadInBranch[1] = false;
    bool runs[kNumBlocksAll] = {};
    int sec = 0;
    for (int i = 0; i < t.n; ++i) {
        const int it = t.item[i];
        if (it == kMarkSplit) { sec = 1; continue; }
        if (it == kMarkRight) { sec = 2; continue; }
        if (it == kMarkMix) { sec = 3; continue; }
        if (it < 0 || it >= kNumBlocksAll) continue;
        // split spento: la fila senza il lato destro, in un pezzo solo
        const int s = mSplitOn ? sec : (sec == 2 ? -1 : 0);
        if (s < 0) continue;
        mSec[s][mSecN[s]++] = static_cast<int8_t>(it);
        runs[it] = true;
        // Solo pad (7z32) vale solo con il Pad in uno dei due rami
        if (mSplitOn && (s == 1 || s == 2) && blockKind(it) == kBlkPad) mPadInBranch[blockInst(it)] = true;
    }
    for (int b = 0; b < kNumBlocksAll; ++b) {
        if (resetNew && runs[b] && !mRan[b]) resetBlock(b);
        mRan[b] = runs[b];
    }
}

void EffectChain::resetBlock(int block) noexcept {
    FxSet& F = fx[static_cast<size_t>(blockInst(block))];
    switch (blockKind(block)) {
        case kBlkDelay:
            F.delay.clear();
            F.delayTail.active = false; F.delayTail.needsClear = false; F.delayTail.quietSamples = 0; F.delayTail.feed.reset(false);
            break;
        case kBlkReverb:
            F.reverb.clear();
            F.reverbTail.active = false; F.reverbTail.needsClear = false; F.reverbTail.quietSamples = 0; F.reverbTail.feed.reset(false);
            break;
        case kBlkRotary: F.rotary.clear(); break;
        case kBlkIr: F.irFxWasOff = true; F.irFxAmt = 0.0f; break;
        default: break;
    }
}

// ------------------------------------------------ audio ------------------------------------------------

void EffectChain::process(const float* in, float* outL, float* outR, int n, const ParamStore& params) noexcept {
    params.snapshot(p); // una lettura atomica per parametro per callback
    // vista del secondo esemplare: i suoi valori ai posti dei parametri del primo
    p2 = p;
    for (int r = 0; r < kFxParamCount; ++r) p2[static_cast<size_t>(kFxParamIds[static_cast<size_t>(r)])] = p[static_cast<size_t>(kFx2Base + r)];
    for (const auto& e : kFxExtra) p2[static_cast<size_t>(e[0])] = p[static_cast<size_t>(e[1])];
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
    gateOpen.store(fx[0].gate.isOpen() || !on(p[kGateOn]), std::memory_order_relaxed);
}

// Effetto mono in-place su "buf" con bypass a dissolvenza (zero CPU se spento).
template <typename F>
void EffectChain::mono(dsp::BypassRamp& by, int onId, int n, F&& f) noexcept {
    by.set(on(P[onId]));
    if (by.fullyOff()) return;
    float* x = buf.data();
    if (by.fullyOn()) { f(x, n); return; }
    std::memcpy(dry.data(), x, sizeof(float) * n);
    f(x, n);
    by.crossfade(dry.data(), x, n);
}

template <typename F>
void EffectChain::stereo(dsp::BypassRamp& by, int onId, float* L, float* R, int n, F&& f) noexcept {
    by.set(on(P[onId]));
    if (by.fullyOff()) return;
    if (by.fullyOn()) { f(L, R, n); return; }
    std::memcpy(dryL.data(), L, sizeof(float) * n);
    std::memcpy(dryR.data(), R, sizeof(float) * n);
    f(L, R, n);
    dsp::crossfadeStereo(by, dryL.data(), dryR.data(), L, R, n);
}

// Ritorna true se l'effetto con coda va elaborato in questo blocco.
bool EffectChain::updateTail(Tail& t, int onId, const float* L, const float* R, const float* dL, const float* dR,
                             int n) noexcept {
    // chiamata DOPO l'elaborazione: misura la coda prodotta (uscita - ingresso)
    if (on(P[onId]) || !t.active) { t.quietSamples = 0; return t.active; }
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
    const int inst = blockInst(block);
    FxSet& F = fx[static_cast<size_t>(inst)];
    P = inst == 0 ? p.data() : p2.data();
    switch (blockKind(block)) {
        case kBlkGate:
            if (!F.gateBy.fullyOff() || on(P[kGateOn])) {
                if (mStereo) toMono(L, R, n);
                mono(F.gateBy, kGateOn, n, [&](float* b, int len) {
                    F.gate.setThresholdDb(P[kGateThresholdDb]);
                    F.gate.setRelease(P[kGateReleaseMs]);
                    F.gate.process(b, len);
                });
            }
            break;
        case kBlkComp:
            if (!F.compBy.fullyOff() || on(P[kCompOn])) {
                if (mStereo) toMono(L, R, n);
                mono(F.compBy, kCompOn, n, [&](float* b, int len) {
                    const int mode = idx(P[kCompMode]);
                    if (mode != F.compModeLast) { F.comp.clear(); F.dcomp.clear(); F.compModeLast = mode; } // niente code del modo precedente
                    if (mode == 2) {
                        F.dcomp.set(P[kCompSustain], P[kCompLevelDb], P[kCompMix]);
                        F.dcomp.process(b, len);
                        grHold = std::max(grHold, F.dcomp.gainReductionDb());
                        return;
                    }
                    if (mode == 0) {
                        F.comp.setSimple(P[kCompSustain], P[kCompLevelDb], P[kCompMix]);
                    } else {
                        dsp::Compressor::Settings s;
                        s.thresholdDb = P[kCompThresholdDb];
                        s.ratio = P[kCompRatio];
                        s.attackMs = P[kCompAttackMs];
                        s.releaseMs = P[kCompReleaseMs];
                        s.kneeDb = P[kCompKneeDb];
                        s.makeupDb = P[kCompMakeupDb];
                        s.mix = P[kCompMix];
                        s.scHpfHz = P[kCompScHpfHz];
                        F.comp.setAdvanced(s);
                    }
                    F.comp.process(b, len);
                    grHold = std::max(grHold, F.comp.gainReductionDb());
                });
            }
            break;
        case kBlkBoost:
            if (!F.boostBy.fullyOff() || on(P[kBoostOn])) {
                if (mStereo) toMono(L, R, n);
                mono(F.boostBy, kBoostOn, n, [&](float* b, int len) {
                    F.boost.setParams(idx(P[kBoostType]), P[kBoostGainDb]);
                    F.boost.process(b, len);
                });
            }
            break;
        case kBlkDrive:
            if (!F.driveBy.fullyOff() || on(P[kDriveOn])) {
                if (mStereo) toMono(L, R, n);
                mono(F.driveBy, kDriveOn, n, [&](float* b, int len) {
                    F.drive.setParams(idx(P[kDriveType]), P[kDriveGain], P[kDriveTone], P[kDriveLevelDb], P[kDriveMix]);
                    F.drive.process(b, len);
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
            if (!F.eqBy.fullyOff() || on(P[kEqOn])) {
                if (mStereo) toMono(L, R, n);
                mono(F.eqBy, kEqOn, n, [&](float* b, int len) {
                    const int mode = idx(P[kEqMode]);
                    if (mode != F.eqModeLast) { F.eq.clear(); F.paramEq.clear(); F.eqModeLast = mode; } // niente code del modo precedente
                    if (mode == 1) {
                        dsp::ParamEq::Settings q;
                        q.hpfHz = P[kEqHpfHz]; q.lpfHz = P[kEqLpfHz];
                        q.lsHz = P[kEqLsHz]; q.lsDb = P[kEqLsDb];
                        q.p1Hz = P[kEqP1Hz]; q.p1Db = P[kEqP1Db]; q.p1Q = P[kEqP1Q];
                        q.p2Hz = P[kEqP2Hz]; q.p2Db = P[kEqP2Db]; q.p2Q = P[kEqP2Q];
                        q.hsHz = P[kEqHsHz]; q.hsDb = P[kEqHsDb]; q.levelDb = P[kEqLevelDb];
                        F.paramEq.setParams(q);
                        F.paramEq.process(b, len);
                    } else {
                        F.eq.setParams(P[kEqBassDb], P[kEqMidDb], P[kEqMidHz], P[kEqTrebleDb]);
                        F.eq.process(b, len);
                    }
                });
            }
            break;
        case kBlkChorus:
            // Chorus: mono -> stereo (anche il dry diventa stereo identico L=R)
            F.chorusBy.set(on(P[kChorusOn]));
            if (!F.chorusBy.fullyOff()) {
                if (mStereo) toMono(L, R, n);
                const float* x = buf.data();
                F.chorus.setParams(idx(P[kChorusMode]), P[kChorusRateHz], P[kChorusDepth], P[kChorusMix]);
                F.chorus.process(x, L, R, n);
                if (!F.chorusBy.fullyOn()) dsp::crossfadeStereo(F.chorusBy, x, x, L, R, n);
                mStereo = true;
            }
            break;
        case kBlkPhaser:
            if (!F.phaserBy.fullyOff() || on(P[kPhaserOn])) {
                if (!mStereo) toStereo(L, R, n);
                stereo(F.phaserBy, kPhaserOn, L, R, n, [&](float* l, float* r, int len) {
                    F.phaser.setParams(idx(P[kPhaserStages]), P[kPhaserRateHz], P[kPhaserDepth], P[kPhaserFeedback], P[kPhaserMix]);
                    F.phaser.process(l, r, len);
                });
            }
            break;
        case kBlkWah:
            if (!F.wahBy.fullyOff() || on(P[kWahOn])) {
                if (mStereo) toMono(L, R, n);
                if (F.wahBy.fullyOff()) F.wah.clear(); // era spento: lo stato del filtro è vecchio
                mono(F.wahBy, kWahOn, n, [&](float* b, int len) {
                    dsp::AutoWah::Settings q;
                    q.mode = idx(P[kWahMode]); q.type = idx(P[kWahType]);
                    q.freq01 = P[kWahFreq]; q.range01 = P[kWahRange]; q.sens01 = P[kWahSens]; q.q01 = P[kWahQ];
                    q.rateHz = P[kWahRateHz]; q.attackMs = P[kWahAttackMs]; q.decayMs = P[kWahDecayMs];
                    q.down = on(P[kWahDirection]); q.mix01 = P[kWahMix]; q.voice = idx(P[kWahVoice]);
                    F.wah.set(q);
                    F.wah.process(b, len);
                });
            }
            break;
        case kBlkPitch:
            if (!F.pitchBy.fullyOff() || on(P[kPitchOn])) {
                if (mStereo) toMono(L, R, n);
                if (F.pitchBy.fullyOff()) F.pitch.clear(); // era spento: le linee di ritardo sono vecchie
                mono(F.pitchBy, kPitchOn, n, [&](float* b, int len) {
                    dsp::Octaver::Settings q;
                    q.mode = idx(P[kPitchMode]); q.dry = P[kPitchDry]; q.m1 = P[kPitchM1]; q.m2 = P[kPitchM2];
                    q.p1 = P[kPitchP1]; q.p2 = P[kPitchP2]; q.detuneCents = P[kPitchDetune];
                    q.attack01 = P[kPitchAttack]; q.filter01 = P[kPitchFilter]; q.drive01 = P[kPitchDrive];
                    q.shiftSemis = P[kPitchShift]; q.shiftMix = P[kPitchShiftMix];
                    q.q01 = P[kPitchQ]; q.dryFx = idx(P[kPitchDryFx]);
                    F.pitch.set(q);
                    F.pitch.process(b, len);
                });
            }
            break;
        case kBlkTremolo: {
            // Tremolo: mono finché non serve il secondo canale (auto-pan o L/R sfasati); spento = niente CPU
            const bool isOn = on(P[kTremoloOn]);
            F.tremolo.setParams(idx(P[kTremoloMode]), idx(P[kTremoloWave]), P[kTremoloRateHz], P[kTremoloDepth],
                                P[kTremoloSmooth], P[kTremoloDuty], P[kTremoloStereo], isOn);
            if (F.tremolo.idle()) break;
            if (mStereo || F.tremolo.needsStereo()) {
                if (!mStereo) toStereo(L, R, n);
                F.tremolo.processStereo(L, R, n);
            } else {
                F.tremolo.processMono(buf.data(), n);
            }
            break;
        }
        case kBlkRotary: {
            // Rotary (Leslie): un ingresso (un segnale stereo davanti si somma, come nel mobile vero), due microfoni in
            // uscita: rende stereo. Spento e dissolto = zero CPU, segnale invariato. All'accensione dissolvenza dal segnale
            // com'era (anche stereo) a quello del rotary; i rotori ripartono dalla velocità e dall'angolo in cui erano.
            const bool isOn = on(P[kRotaryOn]);
            if (F.rotaryBy.fullyOff() && !isOn) break;
            F.rotary.set(rotarySettings(P));
            if (F.rotaryBy.fullyOff()) F.rotary.clear(); // era spento: linee di ritardo e filtri hanno memoria vecchia
            F.rotaryBy.set(isOn);
            const bool wasStereo = mStereo;
            // Mix: il segnale com'era (stereo o mono) contro quello del Leslie; si somma alla dissolvenza di accensione
            const float mixT = std::clamp(P[kRotaryMix], 0.0f, 1.0f);
            const bool needDry = !F.rotaryBy.fullyOn() || mixT < 1.0f || F.rotaryMixCur < 1.0f;
            if (wasStereo) {
                if (needDry) {
                    std::memcpy(dryL.data(), L, sizeof(float) * n);
                    std::memcpy(dryR.data(), R, sizeof(float) * n);
                }
                toMono(L, R, n);
            }
            const float* x = buf.data();
            F.rotary.process(x, L, R, n);
            if (needDry) {
                const float* dL = wasStereo ? dryL.data() : x;
                const float* dR = wasStereo ? dryR.data() : x;
                const float invN = 1.0f / static_cast<float>(n);
                const float incB = (F.rotaryBy.target - F.rotaryBy.current) * invN;
                const float incM = (mixT - F.rotaryMixCur) * invN;
                float b = F.rotaryBy.current, mx = F.rotaryMixCur;
                for (int i = 0; i < n; ++i) {
                    b += incB; mx += incM;
                    const float m = b * mx;
                    L[i] = dL[i] + (L[i] - dL[i]) * m;
                    R[i] = dR[i] + (R[i] - dR[i]) * m;
                }
                F.rotaryBy.current = F.rotaryBy.target;
            }
            F.rotaryMixCur = mixT;
            mStereo = true;
            break;
        }
        case kBlkPad: {
            // Pad (7z21): il pulito passa invariato (anche stereo); il congelato è mono, preso da (L+R)/2 se arriva stereo, ed
            // è uguale sui due canali. Spento, fuori dalla Board e senza strati né catture: zero CPU, segnale invariato. Sulla
            // Board l'anello e il rivelatore d'attacchi (sul DI) girano anche da spento. Gli strati continuano anche a Pad
            // spento (cambio di preset): sono una coda.
            const bool isOn = on(P[kPadOn]);
            const bool board = F.padOnBoard.load(std::memory_order_relaxed);
            if (!isOn && !board && !F.pad.busy()) break;
            dsp::Pad::Settings s = padSettings(P);
            // Solo pad (7z32): split acceso, Pad in un ramo, Latch o Moment: a Pad acceso il pulito non passa, resta il pad
            if (on(P[kPadSolo]) && s.mode != dsp::Pad::kAuto && mPadInBranch[inst]) s.dryDb = dsp::Pad::kMinDb;
            // Mute on bypass (7z51): Latch o Moment, Pad sulla Board: a Pad spento il pulito non passa (l'ascolto continua sul
            // segnale in ingresso, le code del congelato suonano). Fuori dalla Board non vale: muterebbe senza farsi vedere.
            s.muteWhenOff = on(P[kPadMute]) && s.mode != dsp::Pad::kAuto && board;
            if (mStereo) {
                float* m = wetA.data();
                for (int i = 0; i < n; ++i) m[i] = 0.5f * (L[i] + R[i]);
                F.pad.process(diBuf.data(), m, L, R, n, s, isOn, board);
            } else {
                float* x = buf.data();
                F.pad.process(diBuf.data(), x, x, nullptr, n, s, isOn, board);
            }
            break;
        }
        case kBlkDelay: {
            // Delay con code
            Tail& t = F.delayTail;
            const bool isOn = on(P[kDelayOn]);
            // Hold (7z20): con il delay spento e già silenzioso non c'è niente da tenere. La richiesta si rifiuta finché non
            // torna a zero: niente aggancio a sorpresa quando il delay si riaccende.
            const bool holdReq = F.holdReq.load(std::memory_order_relaxed);
            if (!holdReq) F.holdRefused = false;
            else if (!F.holdReqPrev && !t.active && !isOn) F.holdRefused = true;
            F.holdReqPrev = holdReq;
            t.feed.set(isOn);
            if (isOn && !t.active) {
                if (t.needsClear) { F.delay.clear(); t.needsClear = false; } // raro: riattivato prima del termine della pulizia
                t.active = true; t.quietSamples = 0;
            }
            if (t.active) {
                if (!mStereo) toStereo(L, R, n);
                std::memcpy(dryL.data(), L, sizeof(float) * n);
                std::memcpy(dryR.data(), R, sizeof(float) * n);
                F.delay.setHold(holdReq && !F.holdRefused, F.holdElastic.load(std::memory_order_relaxed));
                F.delay.setParams(idx(P[kDelayModel]), P[kDelayTimeMs], P[kDelayFeedback], P[kDelayMix], P[kDelayTone],
                                  P[kDelayMod], on(P[kDelayPingPong]), on(P[kDelayMulti]), idx(P[kDelayPattern]),
                                  P[kDelayShimmer], P[kDelayDuck], P[kDelayDuckRelease]);
                F.delay.process(L, R, n, t.feed.current, t.feed.target);
                t.feed.current = t.feed.target;
                // con l'hold attivo il loop non è mai silenzioso: il blocco resta attivo anche a delay spento (coda infinita)
                const bool live = updateTail(t, kDelayOn, L, R, dryL.data(), dryR.data(), n); // misura PRIMA del mix
                blendTail(t, isOn, P[kDelayBlend], L, R, dryL.data(), dryR.data(), n);
                if (!live) {
                    F.delay.beginIncrementalClear(); // spegne anche l'hold (loop silenzioso a delay spento)
                    if (holdReq) F.holdRefused = true;
                }
            } else if (t.needsClear) {
                if (F.delay.clearIncremental(16384)) t.needsClear = false; // pulizia distribuita a effetto inattivo
            }
            (inst == 0 ? delayHoldState : delayHoldState2)
                .store(F.holdRefused ? 3 : F.delay.holdState(), std::memory_order_relaxed);
            break;
        }
        case kBlkReverb: {
            // Riverbero con code
            Tail& t = F.reverbTail;
            const bool isOn = on(P[kReverbOn]);
            t.feed.set(isOn);
            if (isOn && !t.active) {
                if (t.needsClear) { F.reverb.clear(); t.needsClear = false; } // buffer piccoli: pulizia immediata
                t.active = true; t.quietSamples = 0;
            }
            if (t.active) {
                if (!mStereo) toStereo(L, R, n);
                std::memcpy(dryL.data(), L, sizeof(float) * n);
                std::memcpy(dryR.data(), R, sizeof(float) * n);
                F.reverb.setParams(idx(P[kReverbType]), P[kReverbSize], P[kReverbDecay], P[kReverbDamp],
                                   P[kReverbPredelayMs], P[kReverbMix], P[kReverbShimmer],
                                   P[kReverbSwellMs], idx(P[kReverbInterval]), P[kReverbMod]);
                F.reverb.process(L, R, n, t.feed.current, t.feed.target);
                t.feed.current = t.feed.target;
                updateTail(t, kReverbOn, L, R, dryL.data(), dryR.data(), n); // misura PRIMA del mix
                blendTail(t, isOn, P[kReverbBlend], L, R, dryL.data(), dryR.data(), n);
            }
            break;
        }
        case kBlkPnam: {
            // Pedale NAM parametrico. Vuoto o spento (e dissolto) = zero CPU. Mono come i NAM.
            PnamVoice* v = F.pedal.acquire();
            if (v == nullptr) { F.pedalBy.reset(false); break; }
            if (!F.pedalBy.fullyOff() || on(P[kPnamFxOn])) {
                if (mStereo) toMono(L, R, n);
                mono(F.pedalBy, kPnamFxOn, n, [&](float* b, int len) {
                    F.pedalIn.setTarget(dsp::dbToGain(P[kPnamFxInDb]));
                    F.pedalIn.apply(b, len);
                    float* w = wetA.data();
                    v->process(b, w, len, &P[pnamCtlBase(kPnamFxInstance)]); // vista dell'esemplare: i suoi controlli
                    F.pedalOut.setTarget(dsp::dbToGain(P[kPnamFxOutDb]));
                    F.pedalOut.apply(w, len);
                    std::memcpy(b, w, sizeof(float) * len);
                });
            }
            break;
        }
        case kBlkIr: {
            // IR libera. Spenta (e dissolta) = zero CPU. Il segnale resta mono o stereo com'è; con segnale stereo i due canali
            // passano nella stessa IR (due filtri con la stessa risposta). out = originale + (IR·livello − originale)·quota.
            const int slot = irFxSlot(inst);
            dsp::IrFilter* f = mIr[slot].acquire();
            if (!f) { F.irFxAmt = 0.0f; F.irFxWasOff = true; break; }
            const float target = on(P[kIrFxOn]) ? std::clamp(P[kIrFxMix], 0.0f, 1.0f) : 0.0f;
            if (F.irFxAmt == 0.0f && target == 0.0f) { F.irFxWasOff = true; break; }
            const bool wasRunning = !F.irFxWasOff;
            if (F.irFxWasOff) { f->conv.reset(); f->convR.reset(); F.irFxWasOff = false; } // era ferma: la memoria è vecchia
            F.irFxGain.setTarget(dsp::dbToGain(P[kIrFxLevelDb]));
            const float g0 = F.irFxGain.current;
            const float a0 = F.irFxAmt, inc = (target - a0) / static_cast<float>(n);
            auto mixInto = [&](float* x, const float* w) {
                float a = a0;
                for (int i = 0; i < n; ++i) { a += inc; x[i] += (w[i] - x[i]) * a; }
            };
            float* w = irBuf.data();
            if (mStereo) {
                float* wr = irBufR.data();
                irRun(slot, f, wasRunning, L, R, w, wr, n);
                F.irFxGain.current = g0; F.irFxGain.apply(w, n);
                F.irFxGain.current = g0; F.irFxGain.apply(wr, n); // stesso guadagno su entrambi i canali
                mixInto(L, w);
                mixInto(R, wr);
            } else {
                float* x = buf.data();
                irRun(slot, f, wasRunning, x, nullptr, w, nullptr, n);
                F.irFxGain.apply(w, n);
                mixInto(x, w);
            }
            F.irFxAmt = target;
            break;
        }
        default: break;
    }
}

void EffectChain::runSeq(const int8_t* items, int count, float* L, float* R, int n) noexcept {
    for (int i = 0; i < count; ++i) {
        const int b = items[i];
        const bool nam = b == kBlkNam1 || b == kBlkNam2;
        const int next = i + 1 < count ? items[i + 1] : -1;
        if (nam && (next == kBlkNam1 || next == kBlkNam2)) {
            // due NAM affiancati nella stessa sezione: serie o parallelo con blend (sempre in mono)
            const int k1 = b == kBlkNam1 ? 0 : 1, k2 = 1 - k1;
            const bool any = (mSlots[0].acquire() != nullptr) || (mSlots[1].acquire() != nullptr);
            if (mStereo && any) toMono(L, R, n);
            if (!mStereo) runAmpPair(k1, k2, n);
            ++i;
            continue;
        }
        runBlock(b, L, R, n);
    }
}

void EffectChain::sideTargets(float levelDb, bool stereoSide, float pan, float c[4]) noexcept {
    const float g = levelDb <= -40.0f ? 0.0f : dsp::dbToGain(levelDb);
    const float pc = std::clamp(pan, -1.0f, 1.0f);
    // bilanciamento: il lato verso cui si va resta a 0 dB, l'altro scende con cos(|pan|·π/2); agli estremi 0 esatto
    const float gl = pc <= 0.0f ? 1.0f : (pc >= 1.0f ? 0.0f : std::cos(0.5f * dsp::kPi * pc));
    const float gr = pc >= 0.0f ? 1.0f : (pc <= -1.0f ? 0.0f : std::cos(-0.5f * dsp::kPi * pc));
    if (stereoSide) {
        c[0] = g * gl; c[1] = 0.0f;       // uscita L = l
        c[2] = 0.0f;   c[3] = g * gr;     // uscita R = r
    } else {
        c[0] = c[1] = 0.5f * g * gl;      // uscita L = (l + r)/2
        c[2] = c[3] = 0.5f * g * gr;      // uscita R = (l + r)/2
    }
}

void EffectChain::mixSides(bool leftStereo, bool rightStereo, float* L, float* R, int n) noexcept {
    float tgt[2][4];
    sideTargets(p[kSplitLevelL], on(p[kSplitStereoL]), p[kSplitPanL], tgt[0]);
    sideTargets(p[kSplitLevelR], on(p[kSplitStereoR]), p[kSplitPanR], tgt[1]);
    if (!mMixInit) {
        for (int s = 0; s < 2; ++s) for (int j = 0; j < 4; ++j) mMixC[s][j] = tgt[s][j];
        mMixInit = true;
    }
    const float* al = leftL.data();
    const float* ar = leftStereo ? leftR.data() : leftL.data();
    const float* bl = rightStereo ? L : buf.data();
    const float* br = rightStereo ? R : buf.data();
    float c0[2][4], dc[2][4];
    bool steady = true;
    const float inv = 1.0f / static_cast<float>(n);
    for (int s = 0; s < 2; ++s)
        for (int j = 0; j < 4; ++j) {
            c0[s][j] = mMixC[s][j];
            dc[s][j] = (tgt[s][j] - mMixC[s][j]) * inv;
            steady = steady && dc[s][j] == 0.0f;
        }
    for (int i = 0; i < n; ++i) {
        // si legge tutto prima di scrivere: il lato destro può stare proprio in L/R
        const float a0 = al[i], a1 = ar[i], b0 = bl[i], b1 = br[i];
        if (steady) {
            L[i] = c0[0][0] * a0 + c0[0][1] * a1 + c0[1][0] * b0 + c0[1][1] * b1;
            R[i] = c0[0][2] * a0 + c0[0][3] * a1 + c0[1][2] * b0 + c0[1][3] * b1;
        } else {
            const float t = static_cast<float>(i + 1);
            float c[2][4];
            for (int s = 0; s < 2; ++s) for (int j = 0; j < 4; ++j) c[s][j] = c0[s][j] + dc[s][j] * t;
            L[i] = c[0][0] * a0 + c[0][1] * a1 + c[1][0] * b0 + c[1][1] * b1;
            R[i] = c[0][2] * a0 + c[0][3] * a1 + c[1][2] * b0 + c[1][3] * b1;
        }
    }
    for (int s = 0; s < 2; ++s) for (int j = 0; j < 4; ++j) mMixC[s][j] = tgt[s][j];
    mStereo = true;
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
    // il DI calibrato per il rivelatore d'attacchi del Pad (solo se un Pad può ascoltare)
    bool padListens = false;
    for (int k = 0; k < 2; ++k)
        padListens = padListens || fx[static_cast<size_t>(k)].padOnBoard.load(std::memory_order_relaxed) ||
                     fx[static_cast<size_t>(k)].pad.busy();
    if (on(p[kPadOn]) || on(p2[kPadOn]) || padListens) std::memcpy(diBuf.data(), x, sizeof(float) * n);
    grHold = 0.0f;

    // Fila nuova: dissolvenza in uscita, cambio, dissolvenza in entrata (niente click)
    if (mOrderPhase == 0 && (mTopoMid.load(std::memory_order_acquire) & 4)) mOrderPhase = 1;
    if (mOrderPhase == 1 && mOrderGain <= 0.0f) {
        mTopoFront = mTopoMid.exchange(mTopoFront, std::memory_order_acq_rel) & 3;
        adoptTopology(mTopoSlots[static_cast<size_t>(mTopoFront)], true);
        mOrderPhase = 2;
    }

    mStereo = false;
    if (!mSplitOn) {
        runSeq(mSec[0], mSecN[0], L, R, n);
    } else {
        runSeq(mSec[0], mSecN[0], L, R, n);   // comune, prima dello split
        // lo stesso segnale entra nei due lati: si tiene da parte per il destro
        const bool inStereo = mStereo;
        if (inStereo) {
            std::memcpy(splitIn.data(), L, sizeof(float) * n);
            std::memcpy(splitInR.data(), R, sizeof(float) * n);
        } else {
            std::memcpy(splitIn.data(), buf.data(), sizeof(float) * n);
        }
        runSeq(mSec[1], mSecN[1], L, R, n);   // lato sinistro
        const bool leftStereo = mStereo;
        if (leftStereo) {
            std::memcpy(leftL.data(), L, sizeof(float) * n);
            std::memcpy(leftR.data(), R, sizeof(float) * n);
        } else {
            std::memcpy(leftL.data(), buf.data(), sizeof(float) * n);
        }
        mStereo = inStereo;                    // lato destro: dallo stesso ingresso
        if (inStereo) {
            std::memcpy(L, splitIn.data(), sizeof(float) * n);
            std::memcpy(R, splitInR.data(), sizeof(float) * n);
        } else {
            std::memcpy(buf.data(), splitIn.data(), sizeof(float) * n);
        }
        runSeq(mSec[2], mSecN[2], L, R, n);
        mixSides(leftStereo, mStereo, L, R, n);
        runSeq(mSec[3], mSecN[3], L, R, n);   // comune, dopo il mixer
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
