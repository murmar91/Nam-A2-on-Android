// Handoff.h — consegna lock-free di un oggetto dal thread di controllo al thread audio (stesso protocollo di NamSlot).
//
//  * l'oggetto si costruisce e si prepara nel thread di controllo;
//  * il thread audio lo adotta all'inizio del blocco seguente con acquire() (nessun lock, nessuna allocazione);
//  * il vecchio oggetto viene distrutto dal thread di controllo SOLO dopo la conferma dello scambio.
//
// KeepPrevious = true (IR): dopo lo scambio il thread audio può continuare a usare per un po' l'oggetto precedente
// (dissolvenza incrociata fra vecchia e nuova IR mentre si suona) e lo restituisce con donePrevious(); install() lo
// distrugge solo dopo. Il flag mPrevBusy si alza nel thread di controllo PRIMA di pubblicare, così non c'è un istante in cui
// l'oggetto vecchio è adottato come «precedente» ma il thread di controllo lo crede libero.
#pragma once

#include <atomic>
#include <chrono>
#include <memory>
#include <thread>

namespace engine {

template <typename T, bool KeepPrevious = false>
class Handoff {
public:
    /// Thread audio: adotta l'eventuale oggetto in attesa. nullptr = niente.
    T* acquire() noexcept {
        if (mPending.load(std::memory_order_acquire) != nullptr) {
            T* p = mPending.exchange(nullptr, std::memory_order_acq_rel);
            if (p != nullptr) {
                T* old = mActive.load(std::memory_order_relaxed);
                T* now = p == clearTag() ? nullptr : p;
                mActive.store(now, std::memory_order_relaxed);
                if constexpr (KeepPrevious) {
                    if (old != nullptr && now != nullptr) mPrev = old; // resta utilizzabile fino a donePrevious()
                    else { mPrev = nullptr; mPrevBusy.store(false, std::memory_order_release); }
                }
            }
        }
        return mActive.load(std::memory_order_relaxed);
    }

    /// Thread audio (solo KeepPrevious): oggetto sostituito dall'ultimo scambio e ancora utilizzabile, oppure nullptr.
    T* previous() const noexcept { return mPrev; }
    /// Thread audio (solo KeepPrevious): l'oggetto precedente non serve più; il thread di controllo può distruggerlo.
    void donePrevious() noexcept {
        if (mPrev == nullptr) return;
        mPrev = nullptr;
        mPrevBusy.store(false, std::memory_order_release);
    }

    /// Thread di controllo. Ritorna false se il thread audio non ha risposto entro il timeout.
    bool install(std::unique_ptr<T> obj, bool audioRunning) {
        if (!obj) return false;
        if (!publish(obj.get(), audioRunning)) return false;
        waitPrevious(audioRunning);
        mOwned = std::move(obj); // il vecchio oggetto si libera qui, fuori dal thread audio
        return true;
    }

    bool clear(bool audioRunning) {
        if (!mOwned) return true;
        if (!publish(clearTag(), audioRunning)) return false;
        waitPrevious(audioRunning);
        mOwned.reset();
        return true;
    }

    bool has() const { return mOwned != nullptr; }
    const T* owned() const { return mOwned.get(); }

private:
    static T* clearTag() noexcept {
        alignas(T) static unsigned char tag[sizeof(T)];
        return reinterpret_cast<T*>(tag); // solo un indirizzo distinto: non viene mai letto
    }

    /// Dopo uno scambio confermato: aspetta che il thread audio restituisca l'oggetto precedente (dissolvenza di qualche
    /// decina di ms). Se non lo fa entro 1 s (stream fermato a metà) il vecchio oggetto non si distrugge: meglio perderlo
    /// che rischiare che il thread audio lo usi ancora.
    void waitPrevious(bool audioRunning) {
        if constexpr (KeepPrevious) {
            if (!audioRunning) return;
            const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1000);
            while (mPrevBusy.load(std::memory_order_acquire)) {
                if (std::chrono::steady_clock::now() > deadline) { (void)mOwned.release(); return; }
                std::this_thread::sleep_for(std::chrono::milliseconds(1));
            }
        } else {
            (void)audioRunning;
        }
    }

    bool publish(T* p, bool audioRunning) {
        if (!audioRunning) {
            mActive.store(p == clearTag() ? nullptr : p, std::memory_order_release);
            if constexpr (KeepPrevious) { mPrev = nullptr; mPrevBusy.store(false, std::memory_order_release); } // nessun thread audio
            return true;
        }
        if constexpr (KeepPrevious) mPrevBusy.store(true, std::memory_order_release);
        mPending.store(p, std::memory_order_release);
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1000);
        while (mPending.load(std::memory_order_acquire) != nullptr) {
            if (std::chrono::steady_clock::now() > deadline) {
                T* back = mPending.exchange(nullptr, std::memory_order_acq_rel);
                if (back == nullptr) return true; // adottato proprio ora
                if constexpr (KeepPrevious) mPrevBusy.store(false, std::memory_order_release); // ritirato: nessuno scambio
                return false;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        return true;
    }

    std::unique_ptr<T> mOwned;
    std::atomic<T*> mPending{nullptr};
    std::atomic<T*> mActive{nullptr};
    T* mPrev = nullptr;                  // solo thread audio (o con lo stream fermo)
    std::atomic<bool> mPrevBusy{false};  // true dalla pubblicazione finché il thread audio non restituisce il precedente
};

} // namespace engine
