// AAudioHost.h — il ciclo del driver USB nel thread di una callback AAudio, che Android mette in tempo reale.
#pragma once

#include <aaudio/AAudio.h>

#include <condition_variable>
#include <functional>
#include <mutex>
#include <string>

#include "UsbAudioDevice.h"

namespace usbaudio {

/// Fa girare il ciclo del driver nel thread della callback di uno stream AAudio d'uscita a bassa latenza, in
/// condivisione e silenzioso. Android mette quel thread in tempo reale (SCHED_FIFO) perché è un thread audio, cosa che
/// un'app non può chiedere per un thread suo: un thread normale, anche a nice -19, il telefono a volte lo lascia fermo
/// per 10 ms e oltre, più della coda degli URB (primo test con la Tascam: 27 pause oltre 3 ms in 51 s).
///
/// La prima callback non ritorna finché il driver non si ferma. Lo stream intanto resta senza dati e il mixer di
/// Android lo suona come silenzio: per questo è in condivisione (in esclusiva l'hardware rileggerebbe il buffer).
/// Se il thread non diventa in tempo reale entro 300 ms, o la callback non arriva entro 1,5 s, run() rinuncia e il
/// driver usa un thread suo. AAudio si carica a runtime (Android 8+): la libreria si carica anche su Android 7.
///
/// Dispositivo dello stream: va dato quello di un'uscita del telefono (l'altoparlante). Senza, Android lo manda dove va
/// la musica, cioè sulla scheda USB, che però ha preso il driver: con la Zoom H4n l'avvio dello stream faceva cadere il
/// servizio audio di Android (audioserver), con la Tascam partiva su una scheda che Android non può più usare.
class AAudioHost final : public LoopHost {
public:
    /// deviceId: id di AudioDeviceInfo dell'uscita del telefono su cui aprire lo stream silenzioso. 0 = il telefono non ne
    /// ha una: run() rinuncia e il driver usa un thread suo (lasciar scegliere Android manderebbe lo stream sulla scheda USB).
    explicit AAudioHost(int32_t deviceId = 0) : mDeviceId(deviceId) {}
    ~AAudioHost() override;
    AAudioHost(const AAudioHost&) = delete;
    AAudioHost& operator=(const AAudioHost&) = delete;

    bool run(std::function<void()> loop, std::string& why) override;
    void join() override;
    const char* name() const override { return "AAudio"; }

private:
    enum class State { Idle, Waiting, Running, Refused, Abandoned, Finished };

    static aaudio_data_callback_result_t onData(AAudioStream* stream, void* user, void* data, int32_t frames);
    static void onError(AAudioStream* stream, void* user, aaudio_result_t error);
    void closeStream();

    AAudioStream* mStream = nullptr;
    std::function<void()> mLoop;
    std::mutex mLock;
    std::condition_variable mCv;
    State mState = State::Idle; // sotto mLock
    int mPriority = 0;          // sotto mLock: priorità SCHED_FIFO/RR del thread della callback
    size_t mBytesPerFrame = 8;
    int32_t mDeviceId = 0;
};

} // namespace usbaudio
