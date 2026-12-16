// StreamGap.h — interruzioni del flusso USB: riconoscerle, quanto allungare la coda degli URB, quando riallineare la scheda.
//
// Se il thread USB resta fermo più a lungo della coda, sul bus non passa più niente per qualche millisecondo. La scheda
// intanto continua a prendere audio e a suonare quello che ha: alla ripresa i suoi buffer non sono più al livello di
// prima, e la latenza resta cambiata finché i flussi non ripartono da capo, anche se da lì in poi è tutto puntuale
// (Zoom H4 in sala prove, 15/12/2026). Qui ci sono solo le regole, senza USB né orologi: le prova usb_latency_tests.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace usbaudio {

/// Tempi di un verso del flusso visti dal thread USB. Gli URB di un verso durano tutti uguale e tornano in ordine, quindi
/// l'URB n finisce sul bus a base + n x durata. La consegna al thread ha un ritardo variabile ma mai negativo: la base è
/// l'arrivo più puntuale delle ultime due finestre. Un URB rimandato quando anche l'ultimo della coda è già finito vuol
/// dire che il bus è rimasto fermo.
class UrbClock {
public:
    static constexpr int kWindow = 16;            // arrivi per finestra
    static constexpr int64_t kShiftNs = 700000;   // spostamento che conta (sotto: rumore di consegna)
    static constexpr int kConfirm = 3;            // finestre di fila per confermare uno spostamento non previsto

    void reset(double urbMs, int queued) noexcept {
        mUrbNs = static_cast<int64_t>(std::llround(urbMs * 1e6));
        mQueued = queued;
        mNext = mValidFrom = 0;
        mCur = mPrev = mRef = kNone;
        mInWindow = mHigh = 0;
        mReported = 0;
    }

    /// Uno spostamento del flusso misurato dagli arrivi, rimasti tutti indietro di tanto.
    struct Shift {
        int64_t ns = 0;        // 0 = nessuno (quasi sempre)
        bool counted = false;  // true: il resto di un'interruzione già vista da holeNs() (il bus riparte qualche frame dopo l'invio);
                               // false: il bus è stato fermo senza che il thread risultasse in ritardo (URB rimandati sul filo
                               // della coda, controller che ha saltato dei frame)
    };

    /// È tornato l'URB successivo.
    Shift arrived(int64_t now) noexcept {
        if (mUrbNs <= 0) return {};
        const int64_t off = now - mNext * mUrbNs;
        const bool valid = mNext >= mValidFrom;
        ++mNext;
        if (!valid) return {};
        mCur = std::min(mCur, off);
        if (++mInWindow < kWindow) return {};
        const int64_t best = mCur;
        mPrev = mCur;
        mCur = kNone;
        mInWindow = 0;
        if (mRef != kNone && best >= mRef + kShiftNs) {
            if (++mHigh < kConfirm) return {};
            const Shift more{best - mRef - mReported, mReported > 0};
            follow(best);
            return more.ns > kShiftNs ? more : Shift{};
        }
        follow(best); // deriva lenta fra i due orologi: il riferimento la segue
        return {};
    }

    /// Di quanto l'URB appena tornato è in ritardo rispetto alla sua fine sul bus (0 anche se non si sa ancora).
    int64_t lateNs(int64_t now) const noexcept {
        const int64_t base = std::min(mPrev, mCur);
        return base == kNone || mNext == 0 ? 0 : std::max<int64_t>(0, now - (mNext - 1) * mUrbNs - base);
    }

    /// Bus rimasto fermo se l'URB appena tornato si rimanda adesso: nel frattempo sono finiti anche tutti gli altri. 0 = no.
    int64_t holeNs(int64_t now) const noexcept { return std::max<int64_t>(0, lateNs(now) - (mQueued - 1) * mUrbNs); }

    /// L'interruzione di holeNs() è stata contata: la base si rifà con gli URB rimandati da adesso.
    void restart(int64_t counted) noexcept {
        mValidFrom = mNext - 1 + mQueued;
        mCur = mPrev = kNone;
        mInWindow = 0;
        mHigh = kConfirm - 1; // la prima finestra dopo dice di quanto si è spostato davvero
        mReported += counted;
    }

    /// I prossimi arrivi sono di prima di un buco già noto (avvio in ritardo): la base si fa con quelli dopo.
    void skip(int urbs) noexcept { mValidFrom = mNext + urbs; }

private:
    static constexpr int64_t kNone = INT64_MAX;
    void follow(int64_t best) noexcept {
        mRef = best;
        mHigh = 0;
        mReported = 0;
    }
    int64_t mUrbNs = 0, mNext = 0, mValidFrom = 0;
    int64_t mCur = kNone, mPrev = kNone, mRef = kNone, mReported = 0;
    int mQueued = 0, mInWindow = 0, mHigh = 0;
};

/// Audio arretrato. Una scheda che conserva quello che nessuno ha letto lo manda appena la si interroga di nuovo, con pacchetti
/// più grandi, finché è in pari: copiato sull'uscita resterebbe nei suoi buffer come latenza in più. A ogni (ri)avvio si comincia
/// quindi dal primo blocco di 2 ms senza eccesso; quello arrivato in più prima è l'arretrato, e si butta.
class BacklogMeter {
public:
    static constexpr double kBlockMs = 2.0;
    static constexpr double kMaxMs = 60.0; // di più non si aspetta: si comincia comunque

    /// packetFrames: frame di un pacchetto normale, packetMs: la sua durata.
    void start(double packetFrames, double packetMs) noexcept {
        *this = BacklogMeter{};
        mNominal = packetFrames;
        mBlock = std::max(1, static_cast<int>(std::lround(kBlockMs / packetMs)));
        mMax = static_cast<int>(kMaxMs / packetMs);
    }
    /// Un pacchetto d'ingresso; si conta dal primo che ha dei frame. true = da qui il flusso è regolare (o si è aspettato abbastanza).
    bool packet(int frames) noexcept {
        if (mPackets == 0 && frames <= 0) return false;
        ++mPackets;
        mFrames += frames;
        if (++mInBlock < mBlock) return false;
        const double normal = mBlock * mNominal, over = mFrames - normal;
        const bool regular = over <= std::max(2.0, 0.25 * normal); // il doppio mentre recupera; un frame in più o in meno è normale
        if (!regular) mExtra += over;
        mFrames = 0.0;
        mInBlock = 0;
        return regular || mPackets >= mMax;
    }
    double extraFrames() const noexcept { return mExtra; }
    int packets() const noexcept { return mPackets; } // 0 = la scheda non ha ancora mandato niente

private:
    double mNominal = 0.0, mFrames = 0.0, mExtra = 0.0;
    int mBlock = 1, mMax = 0, mInBlock = 0, mPackets = 0;
};

/// URB in coda dopo un'interruzione: quanti ne servono per reggere una pausa come quella vista (lateNs), con 1,5 ms di
/// margine se ci stanno in maxCount. Una pausa che nemmeno la coda più lunga reggerebbe la allunga solo di due URB: averla
/// al massimo costerebbe latenza a ogni nota senza evitare il buco. Un blocco molto più lungo (app congelata, telefono in
/// affanno per un attimo) non dice niente su quanto deve essere lunga: resta com'è.
inline int queueAfterPause(int count, int64_t lateNs, double urbMs, int maxCount) noexcept {
    if (count >= maxCount || urbMs <= 0.0) return count;
    const double late = static_cast<double>(lateNs) / 1e6;
    if (late > 2.5 * maxCount * urbMs) return count;
    const double need = std::ceil((late + 1.5) / urbMs) + 1.0; // la coda regge una pausa di un URB più corta di lei
    int next = count + 2;
    if (need <= maxCount) next = std::max(count + 1, static_cast<int>(need));
    else if (late <= (maxCount - 1) * urbMs) next = maxCount;
    return std::min(next, maxCount);
}

/// Quando riallineare la scheda (flussi fermati e riattivati, come a un avvio: qualche decina di ms senza audio).
/// - Interruzione lunga: subito. Il buco nel suono c'è già e diventa solo un po' più lungo.
/// - Interruzioni piccole, o arrivate quando non si poteva (registrazione in corso, riallineamento appena fatto): al primo
///   silenzio in uscita. Se insieme spostano la latenza in modo udibile non si aspetta più di qualche secondo.
class RealignPolicy {
public:
    static constexpr int64_t kMs = 1000000;
    static constexpr int64_t kAudibleNs = 3 * kMs;      // spostamento per cui vale la pena anche mentre si suona
    static constexpr int64_t kSameNs = 20 * kMs;        // senza altri buchi per tanto, il prossimo è un'altra interruzione
    static constexpr int64_t kSameLateNs = 100 * kMs;   // ...o se lo dicono gli arrivi (UrbClock::Shift), qualche finestra dopo
    static constexpr int64_t kCalmNs = 300 * kMs;       // senza altre interruzioni, per quelli rimandati
    static constexpr int64_t kQuietNs = 60 * kMs;       // uscita muta da tanto: non si sente
    static constexpr int64_t kPatienceNs = 3000 * kMs;  // attesa del silenzio, poi si fa lo stesso con una sfumatura
    static constexpr int64_t kSlowNs = 150 * kMs;       // scheda lenta a ripartire: solo nel silenzio
    static constexpr int64_t kGapNs = 2000 * kMs;       // distanza fra due riallineamenti
    static constexpr int64_t kFullGapNs = 10000 * kMs;  // ...con la coda già al massimo; raddoppia se non basta
    static constexpr int64_t kFullGapMaxNs = 60000 * kMs;

    enum class Action { None, Now, AfterFade };

    void reset() noexcept { *this = RealignPolicy{}; }

    /// Bus rimasto fermo per holeNs nel verso dir (0 ingresso, 1 uscita), con un URB in ritardo di lateNs. I due versi vedono
    /// la stessa pausa: le durate si sommano per verso e vale il più lungo. Entro `sameNs` dall'ultima volta è ancora la
    /// stessa interruzione; true se è nuova.
    bool hole(int dir, int64_t now, int64_t holeNs, int64_t lateNs, int64_t sameNs = kSameNs) noexcept {
        const bool fresh = !mHasHole || now - mLastHole >= sameNs;
        if (fresh) mEvent[0] = mEvent[1] = 0;
        mSum[dir] += holeNs;
        mEvent[dir] += holeNs;
        mLate = std::max(mLate, lateNs);
        mLastHole = now;
        mHasHole = true;
        mWaitSince = -1;
        return fresh;
    }
    /// Durata dell'ultima interruzione.
    int64_t eventNs() const noexcept { return std::max(mEvent[0], mEvent[1]); }

    /// Subito dopo hole(): riallineare adesso?
    bool atHole(int64_t now, bool allowed, bool fullQueue) const noexcept {
        return allowed && !mSlow && pendingNs() >= kAudibleNs && rested(now, fullQueue);
    }

    /// Per quelli rimandati, a ogni URB d'ingresso (blockNs) finché pendingNs() > 0.
    Action poll(int64_t now, int64_t blockNs, bool quiet, bool allowed, bool fullQueue) noexcept {
        if (pendingNs() <= 0) return Action::None;
        mQuiet = quiet ? mQuiet + blockNs : 0;
        if (!allowed || now - mLastHole < kCalmNs || !rested(now, fullQueue)) {
            mWaitSince = -1;
            return Action::None;
        }
        if (mWaitSince < 0) mWaitSince = now;
        if (mQuiet >= kQuietNs) return Action::Now;
        return !mSlow && pendingNs() >= kAudibleNs && now - mWaitSince >= kPatienceNs ? Action::AfterFade : Action::None;
    }

    /// Flussi riattivati adesso: quello che è successo prima non conta più.
    void realigned(int64_t now, bool fullQueue) noexcept {
        if (fullQueue) mFullGap = mHasRealign && now - mLastRealign < kFullGapMaxNs ? std::min(2 * mFullGap, kFullGapMaxNs) : kFullGapNs;
        mLastRealign = now;
        mHasRealign = true;
        mSum[0] = mSum[1] = mEvent[0] = mEvent[1] = 0;
        mLate = mQuiet = 0;
        mHasHole = false;
        mWaitSince = -1;
    }
    /// Primi frame dopo tookNs dalla fine dei flussi vecchi: una scheda lenta a ripartire si riallinea solo nel silenzio.
    void restarted(int64_t tookNs) noexcept { mSlow = tookNs > kSlowNs; }

    /// Interruzioni non ancora riallineate: la latenza vera può essere più alta della stima fino a tanto.
    int64_t pendingNs() const noexcept { return std::max(mSum[0], mSum[1]); }
    /// Ritardo più lungo del thread dall'ultimo riallineamento (per queueAfterPause).
    int64_t lateNs() const noexcept { return mLate; }

private:
    bool rested(int64_t now, bool fullQueue) const noexcept { return !mHasRealign || now - mLastRealign >= (fullQueue ? mFullGap : kGapNs); }

    int64_t mSum[2] = {0, 0}, mEvent[2] = {0, 0};
    int64_t mLate = 0, mLastHole = 0, mLastRealign = 0, mQuiet = 0, mWaitSince = -1, mFullGap = kFullGapNs;
    bool mHasHole = false, mHasRealign = false, mSlow = false;
};

} // namespace usbaudio
