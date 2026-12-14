// WavFile.h — file WAV per la registrazione: scrittura a flusso (con intestazione aggiornata spesso, così un file
// interrotto da una chiusura improvvisa resta leggibile), lettura a posizione arbitraria, riparazione e picchi.
// Nessuna dipendenza da Android: provato anche sul PC.
#pragma once

#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

namespace rec {

enum class SampleFormat { Float32, Pcm16, Pcm24 };

class WavWriter {
public:
    WavWriter() = default;
    ~WavWriter();
    WavWriter(const WavWriter&) = delete;
    WavWriter& operator=(const WavWriter&) = delete;

    bool open(const std::string& path, int channels, int sampleRate, SampleFormat fmt, std::string& err);
    /// frames interleaved; float in ingresso, convertiti nel formato del file.
    bool write(const float* interleaved, int64_t frames);
    /// Riscrive le dimensioni nell'intestazione e scarica sul file (resta aperto).
    bool updateHeader();
    /// Scarica sul file i campioni scritti finora, senza toccare l'intestazione: chi legge il file mentre cresce
    /// (la take del loop, §7z38) li vede subito invece che una volta al secondo.
    bool flush();
    bool close();
    bool isOpen() const { return mFile != nullptr; }
    int64_t frames() const { return mFrames; }
    int channels() const { return mChannels; }

private:
    bool writeHeader();
    FILE* mFile = nullptr;
    int mChannels = 1, mRate = 48000;
    SampleFormat mFmt = SampleFormat::Float32;
    int64_t mFrames = 0;
    bool mFailed = false;
    std::vector<uint8_t> mConv;
};

class WavReader {
public:
    WavReader() = default;
    ~WavReader();
    WavReader(const WavReader&) = delete;
    WavReader& operator=(const WavReader&) = delete;

    bool open(const std::string& path, std::string& err);
    void close();
    bool isOpen() const { return mFile != nullptr; }
    int channels() const { return mChannels; }
    int sampleRate() const { return mRate; }
    int64_t frames() const { return mFrames; }

    /// File che cresce mentre lo si legge: rilegge la lunghezza dalla dimensione del file (i dati scaricati finora).
    /// Ritorna i frame leggibili.
    int64_t refreshFrames();
    /// Legge n frame a partire dal frame pos (anche negativo o oltre la fine: lì restituisce silenzio).
    /// out: n * channels() float interleaved.
    void read(int64_t pos, int64_t n, float* out);

private:
    FILE* mFile = nullptr;
    int mChannels = 1, mRate = 48000, mBits = 32;
    bool mFloat = true;
    int64_t mDataOffset = 0, mFrames = 0;
    int64_t mFilePos = -1; // posizione corrente nel file (in frame), per evitare seek inutili
    std::vector<uint8_t> mRaw;
};

/// Corregge le dimensioni dell'intestazione in base alla lunghezza reale del file (registrazione interrotta).
/// Ritorna i frame contenuti, -1 se il file non è un WAV leggibile.
int64_t repairWav(const std::string& path);

/// Picco assoluto (tutti i canali) ogni bucketFrames frame: la forma d'onda per l'interfaccia.
std::vector<float> wavPeaks(const std::string& path, int bucketFrames);
/// Picchi e valore efficace (media dei canali) ogni bucketFrames frame: i primi n valori sono i picchi, gli altri n
/// i valori efficaci (la forma d'onda delle tracce con la stessa scala del Player, §7z38).
/// from/to: solo il tratto [from, to) del file (to < 0 = fino alla fine): uno strato dell'overdub continuo.
std::vector<float> wavPeaksRms(const std::string& path, int bucketFrames, int64_t from = 0, int64_t to = -1);

} // namespace rec
