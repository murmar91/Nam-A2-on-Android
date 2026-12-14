#include "WavFile.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <sys/stat.h>

namespace rec {

namespace {

void put16(uint8_t* p, uint32_t v) { p[0] = v & 0xFF; p[1] = (v >> 8) & 0xFF; }
void put32(uint8_t* p, uint32_t v) { for (int i = 0; i < 4; ++i) p[i] = (v >> (8 * i)) & 0xFF; }
uint32_t get16(const uint8_t* p) { return p[0] | (p[1] << 8); }
uint32_t get32(const uint8_t* p) { return p[0] | (p[1] << 8) | (p[2] << 16) | (static_cast<uint32_t>(p[3]) << 24); }

int bytesPerSample(SampleFormat f) { return f == SampleFormat::Pcm16 ? 2 : (f == SampleFormat::Pcm24 ? 3 : 4); }
int64_t dataOffset(SampleFormat f) { return f == SampleFormat::Float32 ? 56 : 44; } // il float ha anche il chunk "fact"

int64_t fileSize(FILE* f) {
    const long cur = std::ftell(f);
    std::fseek(f, 0, SEEK_END);
    const long end = std::ftell(f);
    std::fseek(f, cur, SEEK_SET);
    return end;
}

inline int32_t toInt(float x, float scale, int32_t lo, int32_t hi) {
    const float v = std::round(x * scale);
    if (!(v == v)) return 0; // NaN
    return static_cast<int32_t>(std::clamp(v, static_cast<float>(lo), static_cast<float>(hi)));
}

} // namespace

// ------------------------------------------------------------------------------------------- scrittura

WavWriter::~WavWriter() { close(); }

bool WavWriter::open(const std::string& path, int channels, int sampleRate, SampleFormat fmt, std::string& err) {
    close();
    mChannels = std::clamp(channels, 1, 2);
    mRate = sampleRate;
    mFmt = fmt;
    mFrames = 0;
    mFailed = false;
    mFile = std::fopen(path.c_str(), "w+b");
    if (!mFile) { err = "impossibile creare " + path; return false; }
    if (!writeHeader()) { err = "scrittura dell'intestazione non riuscita"; std::fclose(mFile); mFile = nullptr; return false; }
    return true;
}

bool WavWriter::writeHeader() {
    uint8_t h[56] = {};
    const int bps = bytesPerSample(mFmt);
    const int align = bps * mChannels;
    const int64_t off = dataOffset(mFmt);
    const uint64_t data = static_cast<uint64_t>(mFrames) * align;
    const uint32_t data32 = data > 0xFFFFFFF0ull ? 0xFFFFFFF0u : static_cast<uint32_t>(data);
    std::memcpy(h, "RIFF", 4);
    put32(h + 4, static_cast<uint32_t>(off - 8) + data32);
    std::memcpy(h + 8, "WAVE", 4);
    std::memcpy(h + 12, "fmt ", 4);
    put32(h + 16, 16);
    put16(h + 20, mFmt == SampleFormat::Float32 ? 3 : 1);
    put16(h + 22, mChannels);
    put32(h + 24, mRate);
    put32(h + 28, mRate * align);
    put16(h + 32, align);
    put16(h + 34, bps * 8);
    uint8_t* d = h + 36;
    if (mFmt == SampleFormat::Float32) {
        std::memcpy(h + 36, "fact", 4);
        put32(h + 40, 4);
        put32(h + 44, static_cast<uint32_t>(std::min<int64_t>(mFrames, 0xFFFFFFFFll)));
        d = h + 48;
    }
    std::memcpy(d, "data", 4);
    put32(d + 4, data32);
    if (std::fseek(mFile, 0, SEEK_SET) != 0) return false;
    if (std::fwrite(h, 1, static_cast<size_t>(off), mFile) != static_cast<size_t>(off)) return false;
    return std::fseek(mFile, static_cast<long>(off + static_cast<int64_t>(data)), SEEK_SET) == 0;
}

bool WavWriter::write(const float* x, int64_t frames) {
    if (!mFile || mFailed || frames <= 0) return !mFailed;
    const int64_t n = frames * mChannels;
    size_t bytes = 0;
    const void* src = x;
    if (mFmt == SampleFormat::Float32) {
        bytes = static_cast<size_t>(n) * 4;
    } else {
        const int bps = bytesPerSample(mFmt);
        mConv.resize(static_cast<size_t>(n) * bps);
        uint8_t* p = mConv.data();
        if (mFmt == SampleFormat::Pcm16) {
            for (int64_t i = 0; i < n; ++i, p += 2) put16(p, static_cast<uint16_t>(toInt(x[i], 32767.0f, -32768, 32767)));
        } else {
            for (int64_t i = 0; i < n; ++i, p += 3) {
                const uint32_t v = static_cast<uint32_t>(toInt(x[i], 8388607.0f, -8388608, 8388607));
                p[0] = v & 0xFF; p[1] = (v >> 8) & 0xFF; p[2] = (v >> 16) & 0xFF;
            }
        }
        bytes = mConv.size();
        src = mConv.data();
    }
    if (std::fwrite(src, 1, bytes, mFile) != bytes) { mFailed = true; return false; }
    mFrames += frames;
    return true;
}

bool WavWriter::updateHeader() {
    if (!mFile) return false;
    const bool ok = writeHeader();
    std::fflush(mFile);
    return ok && !mFailed;
}

bool WavWriter::flush() {
    if (!mFile) return false;
    return std::fflush(mFile) == 0 && !mFailed;
}

bool WavWriter::close() {
    if (!mFile) return true;
    const bool ok = writeHeader();
    std::fflush(mFile);
    const bool closed = std::fclose(mFile) == 0;
    mFile = nullptr;
    return ok && closed && !mFailed;
}

// ------------------------------------------------------------------------------------------- lettura

namespace {
struct Parsed {
    int channels = 0, rate = 0, bits = 0;
    bool isFloat = false;
    int64_t dataOffset = 0, dataBytes = 0;
    int64_t dataSizeField = 0; // posizione del campo dimensione del chunk data (per la riparazione)
};

bool parse(FILE* f, Parsed& p, std::string& err) {
    uint8_t h[12];
    std::fseek(f, 0, SEEK_SET);
    if (std::fread(h, 1, 12, f) != 12 || std::memcmp(h, "RIFF", 4) != 0 || std::memcmp(h + 8, "WAVE", 4) != 0) {
        err = "non è un file WAV";
        return false;
    }
    const int64_t size = fileSize(f);
    int64_t pos = 12;
    bool haveFmt = false;
    while (pos + 8 <= size) {
        uint8_t c[8];
        std::fseek(f, static_cast<long>(pos), SEEK_SET);
        if (std::fread(c, 1, 8, f) != 8) break;
        const uint32_t len = get32(c + 4);
        if (std::memcmp(c, "fmt ", 4) == 0) {
            uint8_t fm[40] = {};
            const size_t want = std::min<uint32_t>(len, 40);
            if (std::fread(fm, 1, want, f) < 16) break;
            uint32_t tag = get16(fm);
            p.channels = static_cast<int>(get16(fm + 2));
            p.rate = static_cast<int>(get32(fm + 4));
            p.bits = static_cast<int>(get16(fm + 14));
            if (tag == 0xFFFE && want >= 26) tag = get16(fm + 24); // WAVE_FORMAT_EXTENSIBLE: sottoformato
            p.isFloat = tag == 3;
            if (!(tag == 1 || tag == 3)) { err = "formato WAV non supportato"; return false; }
            haveFmt = true;
        } else if (std::memcmp(c, "data", 4) == 0) {
            p.dataSizeField = pos + 4;
            p.dataOffset = pos + 8;
            int64_t bytes = len;
            // registrazione interrotta: dimensione assente o sbagliata -> quella reale del file
            if (bytes == 0 || bytes >= 0xFFFFFFF0ll || p.dataOffset + bytes > size) bytes = size - p.dataOffset;
            p.dataBytes = bytes;
            break;
        }
        pos += 8 + len + (len & 1);
    }
    if (!haveFmt || p.dataOffset == 0) { err = "WAV incompleto"; return false; }
    if (p.channels < 1 || p.channels > 8 || p.rate <= 0) { err = "WAV non valido"; return false; }
    if (!(p.bits == 16 || p.bits == 24 || p.bits == 32) || (p.isFloat && p.bits != 32)) { err = "profondità non supportata"; return false; }
    return true;
}
} // namespace

WavReader::~WavReader() { close(); }

void WavReader::close() {
    if (mFile) std::fclose(mFile);
    mFile = nullptr;
    mFrames = 0;
    mFilePos = -1;
}

bool WavReader::open(const std::string& path, std::string& err) {
    close();
    mFile = std::fopen(path.c_str(), "rb");
    if (!mFile) { err = "impossibile aprire " + path; return false; }
    Parsed p;
    if (!parse(mFile, p, err)) { close(); return false; }
    mChannels = p.channels;
    mRate = p.rate;
    mBits = p.bits;
    mFloat = p.isFloat;
    mDataOffset = p.dataOffset;
    mFrames = p.dataBytes / (static_cast<int64_t>(mBits / 8) * mChannels);
    mFilePos = -1;
    return true;
}

int64_t WavReader::refreshFrames() {
    if (!mFile) return 0;
    struct stat st {};
    if (fstat(fileno(mFile), &st) != 0) return mFrames;
    const int64_t fb = static_cast<int64_t>(mBits / 8) * mChannels;
    const int64_t f = (static_cast<int64_t>(st.st_size) - mDataOffset) / fb;
    if (f > mFrames) {
        mFrames = f;
        mFilePos = -1; // il prossimo read riposiziona il file (e ne toglie lo stato di fine)
    }
    return mFrames;
}

void WavReader::read(int64_t pos, int64_t n, float* out) {
    const int ch = mChannels;
    std::fill(out, out + n * ch, 0.0f);
    if (!mFile || n <= 0) return;
    int64_t a = std::max<int64_t>(pos, 0), b = std::min<int64_t>(pos + n, mFrames);
    if (b <= a) return;
    const int bps = mBits / 8;
    const int64_t count = b - a;
    mRaw.resize(static_cast<size_t>(count * ch * bps));
    if (mFilePos != a) {
        if (std::fseek(mFile, static_cast<long>(mDataOffset + a * ch * bps), SEEK_SET) != 0) { mFilePos = -1; return; }
    }
    const size_t got = std::fread(mRaw.data(), 1, mRaw.size(), mFile);
    const int64_t framesGot = static_cast<int64_t>(got) / (ch * bps);
    mFilePos = a + framesGot;
    float* dst = out + (a - pos) * ch;
    const uint8_t* s = mRaw.data();
    const int64_t m = framesGot * ch;
    if (mFloat) {
        std::memcpy(dst, s, static_cast<size_t>(m) * 4);
        for (int64_t i = 0; i < m; ++i) if (!std::isfinite(dst[i])) dst[i] = 0.0f;
    } else if (bps == 2) {
        for (int64_t i = 0; i < m; ++i) dst[i] = static_cast<float>(static_cast<int16_t>(get16(s + 2 * i))) * (1.0f / 32768.0f);
    } else if (bps == 3) {
        for (int64_t i = 0; i < m; ++i) {
            const uint8_t* q = s + 3 * i;
            int32_t v = q[0] | (q[1] << 8) | (q[2] << 16);
            if (v & 0x800000) v |= ~0xFFFFFF;
            dst[i] = static_cast<float>(v) * (1.0f / 8388608.0f);
        }
    } else {
        for (int64_t i = 0; i < m; ++i) dst[i] = static_cast<float>(static_cast<int32_t>(get32(s + 4 * i))) * (1.0f / 2147483648.0f);
    }
}

int64_t repairWav(const std::string& path) {
    FILE* f = std::fopen(path.c_str(), "r+b");
    if (!f) return -1;
    Parsed p;
    std::string err;
    if (!parse(f, p, err)) { std::fclose(f); return -1; }
    const int align = (p.bits / 8) * p.channels;
    int64_t bytes = p.dataBytes - (p.dataBytes % align); // un frame scritto a metà si scarta
    const uint32_t b32 = bytes > 0xFFFFFFF0ll ? 0xFFFFFFF0u : static_cast<uint32_t>(bytes);
    uint8_t v[4];
    put32(v, b32);
    std::fseek(f, static_cast<long>(p.dataSizeField), SEEK_SET);
    std::fwrite(v, 1, 4, f);
    put32(v, static_cast<uint32_t>(p.dataOffset - 8) + b32);
    std::fseek(f, 4, SEEK_SET);
    std::fwrite(v, 1, 4, f);
    std::fclose(f);
    return bytes / align;
}

std::vector<float> wavPeaks(const std::string& path, int bucketFrames) {
    std::vector<float> peaks;
    WavReader r;
    std::string err;
    if (!r.open(path, err) || bucketFrames <= 0) return peaks;
    const int ch = r.channels();
    const int64_t total = r.frames();
    peaks.reserve(static_cast<size_t>(total / bucketFrames + 1));
    constexpr int64_t kBlock = 1 << 15;
    std::vector<float> buf(static_cast<size_t>(kBlock * ch));
    float cur = 0.0f;
    int inBucket = 0;
    for (int64_t pos = 0; pos < total; pos += kBlock) {
        const int64_t n = std::min(kBlock, total - pos);
        r.read(pos, n, buf.data());
        for (int64_t i = 0; i < n; ++i) {
            for (int c = 0; c < ch; ++c) cur = std::max(cur, std::fabs(buf[static_cast<size_t>(i * ch + c)]));
            if (++inBucket == bucketFrames) { peaks.push_back(cur); cur = 0.0f; inBucket = 0; }
        }
    }
    if (inBucket > 0) peaks.push_back(cur);
    return peaks;
}

std::vector<float> wavPeaksRms(const std::string& path, int bucketFrames, int64_t from, int64_t to) {
    std::vector<float> peaks, rms;
    WavReader r;
    std::string err;
    if (!r.open(path, err) || bucketFrames <= 0) return peaks;
    const int ch = r.channels();
    const int64_t first = std::max<int64_t>(0, from);
    const int64_t total = to < 0 ? r.frames() : std::min(r.frames(), to);
    if (total <= first) return peaks;
    peaks.reserve(static_cast<size_t>((total - first) / bucketFrames + 1));
    rms.reserve(peaks.capacity());
    constexpr int64_t kBlock = 1 << 15;
    std::vector<float> buf(static_cast<size_t>(kBlock * ch));
    float cur = 0.0f;
    double energy = 0.0;
    int inBucket = 0;
    for (int64_t pos = first; pos < total; pos += kBlock) {
        const int64_t n = std::min(kBlock, total - pos);
        r.read(pos, n, buf.data());
        for (int64_t i = 0; i < n; ++i) {
            float mono = 0.0f;
            for (int c = 0; c < ch; ++c) {
                const float v = buf[static_cast<size_t>(i * ch + c)];
                cur = std::max(cur, std::fabs(v));
                mono += v;
            }
            mono /= static_cast<float>(ch);
            energy += static_cast<double>(mono) * mono;
            if (++inBucket == bucketFrames) {
                peaks.push_back(cur);
                rms.push_back(static_cast<float>(std::sqrt(energy / bucketFrames)));
                cur = 0.0f; energy = 0.0; inBucket = 0;
            }
        }
    }
    if (inBucket > 0) { peaks.push_back(cur); rms.push_back(static_cast<float>(std::sqrt(energy / inBucket))); }
    peaks.insert(peaks.end(), rms.begin(), rms.end());
    return peaks;
}

} // namespace rec
