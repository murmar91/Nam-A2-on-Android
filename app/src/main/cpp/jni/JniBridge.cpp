// JniBridge.cpp — ponte tra Kotlin (org.nama2.android.NativeEngine) e il motore C++.
// Nessuna di queste funzioni viene chiamata dal thread audio.
#include <jni.h>

#include <algorithm>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "../engine/AudioEngine.h"
#include "../engine/DiagLog.h"
#include "../player/TrackAnalyzer.h"
#include "../rec/WavFile.h"
#include "../usbaudio/AAudioHost.h"
#include "../usbaudio/UsbfsTransport.h"
#include "Utf.h"

namespace {
std::once_flag gInit;
std::unique_ptr<engine::AudioEngine> gEngine;

engine::AudioEngine& eng() {
    std::call_once(gInit, [] { gEngine = std::make_unique<engine::AudioEngine>(); });
    return *gEngine;
}

// Testo fra C++ (UTF-8 standard) e Java (UTF-16) senza il Modified UTF-8 di NewStringUTF/GetStringUTFChars:
// un'emoji nel nome di un modello o in un percorso non fa più abortire l'app (CheckJNI) né sbaglia file. Vedi Utf.h.
jstring toJ(JNIEnv* env, const std::string& s) {
    const std::u16string u = jniutf::toUtf16(s);
    return env->NewString(reinterpret_cast<const jchar*>(u.data()), static_cast<jsize>(u.size()));
}

std::string fromJ(JNIEnv* env, jstring s) {
    if (s == nullptr) return {};
    const jsize n = env->GetStringLength(s);
    const jchar* c = env->GetStringChars(s, nullptr);
    if (c == nullptr) return {};
    std::string r = jniutf::toUtf8(reinterpret_cast<const char16_t*>(c), static_cast<size_t>(n));
    env->ReleaseStringChars(s, c);
    return r;
}

void putDoubles(JNIEnv* env, jdoubleArray out, const double* v, int n) {
    if (out == nullptr) return;
    const jsize m = std::min<jsize>(env->GetArrayLength(out), n);
    env->SetDoubleArrayRegion(out, 0, m, v);
}
} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeStart(JNIEnv* env, jobject, jint inputDeviceId, jint outputDeviceId,
                                               jint inputDeviceType, jint outputDeviceType, jint sampleRate,
                                               jint inputChannelCount, jint inputChannel, jint bufferBursts,
                                               jint autoStartBursts, jint firstAttempt, jint initialMargin, jboolean fixedRate) {
    engine::EngineConfig cfg;
    cfg.fixedRate = fixedRate == JNI_TRUE;
    cfg.inputDeviceId = inputDeviceId;
    cfg.outputDeviceId = outputDeviceId;
    cfg.inputDeviceType = inputDeviceType;
    cfg.outputDeviceType = outputDeviceType;
    cfg.sampleRate = sampleRate;
    cfg.inputChannelCount = inputChannelCount;
    cfg.inputChannel = inputChannel;
    cfg.bufferBursts = bufferBursts;
    cfg.autoStartBursts = autoStartBursts;
    cfg.firstAttempt = firstAttempt;
    cfg.initialMargin = initialMargin;
    return toJ(env, eng().start(cfg));
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeStop(JNIEnv*, jobject) { eng().stop(); }

// ---------------- scheda USB col driver dell'app (vedi usbaudio/) ----------------

/** Prende la scheda USB: fd di UsbDeviceConnection (resta dell'app Kotlin, che non deve chiuderla prima), descrittori e
 *  uscita del telefono (l'altoparlante) per lo stream silenzioso che presta il thread in tempo reale al driver. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeUsbOpen(JNIEnv* env, jobject, jint fd, jbyteArray descriptors, jint hostDevice) {
    const jsize n = descriptors != nullptr ? env->GetArrayLength(descriptors) : 0;
    std::vector<uint8_t> d(static_cast<size_t>(n));
    if (n > 0) env->GetByteArrayRegion(descriptors, 0, n, reinterpret_cast<jbyte*>(d.data()));
    return toJ(env, eng().usbOpen(std::make_unique<usbaudio::UsbfsTransport>(fd), d.data(), d.size(),
                                  std::make_unique<usbaudio::AAudioHost>(hostDevice))); // stream silenzioso sull'altoparlante
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeUsbClose(JNIEnv*, jobject) { eng().usbClose(); }

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeUsbInfo(JNIEnv* env, jobject) { return toJ(env, eng().usbInfoJson()); }

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeUsbStatus(JNIEnv* env, jobject) { return toJ(env, eng().usbStatusText()); }

/** Sessione appena finita, in una riga (una volta sola): dopo nativeStop, prima di nativeUsbClose. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeUsbSession(JNIEnv* env, jobject) { return toJ(env, eng().takeUsbSession()); }

/** Avvio sulla scheda USB aperta con nativeUsbOpen: frequenza (0 = 48 kHz se c'è), canale della chitarra, coda degli URB.
 *  keepQueue: se il driver l'ha allungata da solo nella sessione prima, si riparte da lì. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeStartUsb(JNIEnv* env, jobject, jint sampleRate, jint inputChannel, jint urbMicros,
                                                  jint urbCount, jboolean keepQueue) {
    engine::EngineConfig cfg;
    cfg.usbDirect = true;
    cfg.sampleRate = sampleRate;
    cfg.inputChannel = inputChannel;
    cfg.usbUrbMicros = urbMicros;
    cfg.usbUrbCount = urbCount;
    cfg.usbKeepQueue = keepQueue == JNI_TRUE;
    return toJ(env, eng().start(cfg));
}

/** Registro di diagnosi del motore (operazioni su stream, errori). */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeDiagLog(JNIEnv* env, jobject) { return toJ(env, diag::dump()); }

/** Controllo del segnale della sessione (salti nei quattro punti del percorso, CPU): "" se il motore non ha mai suonato. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeSignalText(JNIEnv* env, jobject) { return toJ(env, eng().signalText()); }

/** Operazione del motore in corso e da quanto ("" se nessuna): letta senza lock, anche se il motore è bloccato. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeDiagStage(JNIEnv* env, jobject) { return toJ(env, diag::stage()); }

/** Annotazione dall'app (ciclo di vita, dispositivi) nello stesso registro, per avere un'unica sequenza. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeDiagNote(JNIEnv* env, jobject, jstring text) {
    if (text == nullptr) return;
    diag::log("[app] %s", fromJ(env, text).c_str());
}

/* Scatola nera: cartella dei file delle sessioni, e una riga dell'app nella sessione in corso (niente se il motore è spento). */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeBlackBoxDir(JNIEnv* env, jobject, jstring dir) {
    if (dir != nullptr) eng().setBoxDir(fromJ(env, dir));
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeBlackBoxNote(JNIEnv* env, jobject, jstring text) {
    if (text != nullptr) eng().boxNote(fromJ(env, text));
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetParam(JNIEnv*, jobject, jint id, jfloat value) {
    eng().setParam(id, value);
}

/** Pad (7z21): comando della logica dei tocchi (dsp::Pad::Command: 1 Latch, 2 Moment, 3 rilascio, 4 svuota, 5 togli ultimo,
 *  6/7 tenuta dell'Auto). false se la coda è piena. */
JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativePadCommand(JNIEnv*, jobject, jint cmd) {
    return eng().padCommand(static_cast<int>(cmd)) ? JNI_TRUE : JNI_FALSE;
}

/** Pad sulla Board: ascolta anche da spento (FREEZE congela l'istante appena suonato). Fuori dalla Board: zero CPU da spento. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetPadOnBoard(JNIEnv*, jobject, jboolean onBoard) {
    eng().setPadOnBoard(onBoard == JNI_TRUE);
}

/** Ordine dei blocchi della pedalboard (vedi engine::Block). false = non è una permutazione valida. */
JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeSetChainOrder(JNIEnv* env, jobject, jintArray order) {
    if (order == nullptr) return JNI_FALSE;
    const jsize n = env->GetArrayLength(order);
    if (n != engine::kNumBlocks) return JNI_FALSE;
    jint v[engine::kNumBlocks];
    env->GetIntArrayRegion(order, 0, n, v);
    int b[engine::kNumBlocks];
    for (int i = 0; i < engine::kNumBlocks; ++i) b[i] = static_cast<int>(v[i]);
    return eng().setChainOrder(b, engine::kNumBlocks) ? JNI_TRUE : JNI_FALSE;
}

/** Split (7z31): la fila con i blocchi dei due esemplari e i segnaposti 40 (split), 41 (inizio del lato destro), 42 (mixer),
 *  in quest'ordine. false = fila non valida. */
JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeSetChainTopology(JNIEnv* env, jobject, jintArray items, jboolean split) {
    if (items == nullptr) return JNI_FALSE;
    constexpr int kMax = engine::EffectChain::kTopoSize;
    const jsize n = env->GetArrayLength(items);
    if (n != kMax) return JNI_FALSE;
    jint v[kMax];
    env->GetIntArrayRegion(items, 0, n, v);
    int b[kMax];
    for (int i = 0; i < kMax; ++i) b[i] = static_cast<int>(v[i]);
    return eng().setChainTopology(b, kMax, split == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

/** Pad del secondo esemplare (inst 1) o del primo (inst 0): comandi e «sulla Board», come nativePadCommand/nativeSetPadOnBoard. */
JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativePadCommandAt(JNIEnv*, jobject, jint inst, jint cmd) {
    return eng().padCommand(static_cast<int>(inst), static_cast<int>(cmd)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetPadOnBoardAt(JNIEnv*, jobject, jint inst, jboolean onBoard) {
    eng().setPadOnBoard(static_cast<int>(inst), onBoard == JNI_TRUE);
}

/** Hold del Delay dell'esemplare inst (lock-free). */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetDelayHoldAt(JNIEnv*, jobject, jint inst, jboolean on, jboolean elastic) {
    eng().setDelayHold(static_cast<int>(inst), on == JNI_TRUE, elastic == JNI_TRUE);
}

/** Pedale NAM parametrico dell'esemplare inst: come nativeLoadPedal/ClearPedal/PedalInfo/SetPedalSize. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeLoadPedalAt(JNIEnv* env, jobject, jint inst, jbyteArray data) {
    if (data == nullptr) return toJ(env, "File vuoto");
    const jsize len = env->GetArrayLength(data);
    std::string json(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(json.data()));
    return toJ(env, eng().loadPedal(static_cast<int>(inst), json));
}

JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeClearPedalAt(JNIEnv*, jobject, jint inst) {
    return eng().clearPedal(static_cast<int>(inst)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativePedalInfoAt(JNIEnv* env, jobject, jint inst) {
    return toJ(env, eng().pedalInfoJson(static_cast<int>(inst)));
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetPedalSizeAt(JNIEnv*, jobject, jint inst, jfloat size) {
    eng().setPedalSize(static_cast<int>(inst), size);
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeLoadModel(JNIEnv* env, jobject, jint slot, jbyteArray data) {
    if (data == nullptr) return toJ(env, "File vuoto");
    const jsize len = env->GetArrayLength(data);
    std::string json(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(json.data()));
    return toJ(env, eng().loadModel(slot, json));
}

JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeClearModel(JNIEnv*, jobject, jint slot) {
    return eng().clearModel(slot) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeLoadIr(JNIEnv* env, jobject, jint slot, jbyteArray data) {
    if (data == nullptr) return toJ(env, "File vuoto");
    const jsize len = env->GetArrayLength(data);
    std::vector<uint8_t> bytes(static_cast<size_t>(len));
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(bytes.data()));
    return toJ(env, eng().loadIr(slot, bytes.data(), bytes.size()));
}

JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeClearIr(JNIEnv*, jobject, jint slot) {
    return eng().clearIr(slot) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeIrInfo(JNIEnv* env, jobject, jint slot) {
    return toJ(env, eng().irInfoJson(slot));
}

JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeApplyIrLengths(JNIEnv*, jobject) {
    return eng().applyIrLengths() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeLoadPedal(JNIEnv* env, jobject, jbyteArray data) {
    if (data == nullptr) return toJ(env, "File vuoto");
    const jsize len = env->GetArrayLength(data);
    std::string json(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(json.data()));
    return toJ(env, eng().loadPedal(json));
}

JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativeClearPedal(JNIEnv*, jobject) {
    return eng().clearPedal() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativePedalInfo(JNIEnv* env, jobject) {
    return toJ(env, eng().pedalInfoJson());
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetPedalSize(JNIEnv*, jobject, jfloat size) {
    eng().setPedalSize(size);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetModelSize(JNIEnv*, jobject, jint slot, jfloat size) {
    eng().setModelSize(slot, size);
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeModelInfo(JNIEnv* env, jobject, jint slot) {
    return toJ(env, eng().modelInfoJson(slot));
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetBufferBursts(JNIEnv*, jobject, jint bursts) {
    eng().setBufferBursts(bursts);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetStrictDevices(JNIEnv*, jobject, jboolean input, jboolean output) {
    eng().setStrictDevices(input == JNI_TRUE, output == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetMinLatency(JNIEnv*, jobject, jboolean on) {
    eng().setMinLatency(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetInputOff(JNIEnv*, jobject, jboolean off) {
    eng().setInputOff(off == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeGetStats(JNIEnv* env, jobject, jfloatArray out) {
    float s[engine::kNumStats];
    eng().getStats(s, engine::kNumStats);
    const jsize n = std::min<jsize>(env->GetArrayLength(out), engine::kNumStats);
    env->SetFloatArrayRegion(out, 0, n, s);
}

/** Picchi di ogni canale d'ingresso dall'ultima lettura (la lettura azzera): al massimo 8. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeGetChannelPeaks(JNIEnv* env, jobject, jfloatArray out) {
    float p[engine::InputBridge::kMaxChannels] = {};
    const jsize n = std::min<jsize>(env->GetArrayLength(out), engine::InputBridge::kMaxChannels);
    eng().takeChannelPeaks(p, n);
    env->SetFloatArrayRegion(out, 0, n, p);
}

// ------------------------------------------------------------------ player play-along

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerBegin(JNIEnv*, jobject, jint sourceRate) {
    eng().playerBegin(static_cast<double>(sourceRate));
}

/** PCM 16 bit stereo interleaved; ritorna false se il brano supera la durata massima. */
JNIEXPORT jboolean JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerAppend(JNIEnv* env, jobject, jshortArray pcm, jint frames) {
    if (pcm == nullptr || frames <= 0) return JNI_TRUE;
    const jsize len = env->GetArrayLength(pcm);
    const int64_t n = std::min<int64_t>(frames, len / 2);
    auto* data = static_cast<jshort*>(env->GetPrimitiveArrayCritical(pcm, nullptr));
    if (data == nullptr) return JNI_FALSE;
    const bool ok = eng().player().append(reinterpret_cast<const int16_t*>(data), n);
    env->ReleasePrimitiveArrayCritical(pcm, data, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerFinish(JNIEnv*, jobject) { eng().player().finish(); }

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerClear(JNIEnv*, jobject) { eng().playerClear(); }

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSetPlaying(JNIEnv*, jobject, jboolean play) {
    eng().player().setPlaying(play == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSeek(JNIEnv*, jobject, jdouble seconds) {
    eng().player().seekSeconds(seconds);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSetLoop(JNIEnv*, jobject, jdouble a, jdouble b, jboolean enabled) {
    eng().player().setLoop(a, b, enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSetPitch(JNIEnv*, jobject, jfloat semitones) {
    eng().player().setPitchSemitones(semitones);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSetSpeed(JNIEnv*, jobject, jfloat speed) {
    eng().player().setSpeed(speed);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSetVolume(JNIEnv*, jobject, jfloat db) {
    eng().player().setVolumeDb(db);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerGetState(JNIEnv* env, jobject, jdoubleArray out) {
    double s[player::kNumPlayerState];
    eng().player().getState(s, player::kNumPlayerState);
    const jsize n = std::min<jsize>(env->GetArrayLength(out), player::kNumPlayerState);
    env->SetDoubleArrayRegion(out, 0, n, s);
}

// ------------------------------------------------------------------ analisi del brano (BPM, battiti, tonalità)
// Riceve lo stesso PCM della decodifica; finish da un thread di lavoro (mai dalla callback audio). Una sola analisi alla
// volta: un brano nuovo (begin) scarta quella in corso.

namespace {
std::mutex gAnalyzerMutex;
player::TrackAnalyzer gAnalyzer;
bool gAnalyzing = false;
std::vector<int16_t> gAnalyzerBuf;
} // namespace

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeAnalyzerBegin(JNIEnv*, jobject, jint sourceRate) {
    std::lock_guard<std::mutex> lock(gAnalyzerMutex);
    gAnalyzer.begin(static_cast<double>(sourceRate));
    gAnalyzing = true;
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeAnalyzerAppend(JNIEnv* env, jobject, jshortArray pcm, jint frames) {
    if (pcm == nullptr || frames <= 0) return;
    std::lock_guard<std::mutex> lock(gAnalyzerMutex);
    if (!gAnalyzing) return;
    const jsize len = env->GetArrayLength(pcm);
    const jsize n = std::min<jsize>(frames, len / 2);
    gAnalyzerBuf.resize(static_cast<size_t>(n) * 2);
    env->GetShortArrayRegion(pcm, 0, n * 2, reinterpret_cast<jshort*>(gAnalyzerBuf.data())); // copia: niente sezione critica lunga
    gAnalyzer.append(gAnalyzerBuf.data(), n);
}

/** Risultato (vedi AnalysisIndex in TrackAnalyzer.h); null se non c'era un'analisi in corso. */
JNIEXPORT jdoubleArray JNICALL
Java_org_nama2_android_NativeEngine_nativeAnalyzerFinish(JNIEnv* env, jobject) {
    std::vector<double> v;
    {
        std::lock_guard<std::mutex> lock(gAnalyzerMutex);
        if (!gAnalyzing) return nullptr;
        gAnalyzing = false;
        v = player::packAnalysis(gAnalyzer.finish());
        std::vector<int16_t>().swap(gAnalyzerBuf);
    }
    jdoubleArray out = env->NewDoubleArray(static_cast<jsize>(v.size()));
    if (out != nullptr) env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(v.size()), v.data());
    return out;
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeAnalyzerCancel(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(gAnalyzerMutex);
    gAnalyzer.clear(); // libera la memoria di lavoro senza calcolare
    gAnalyzing = false;
    std::vector<int16_t>().swap(gAnalyzerBuf);
}

// ---------------------------------------------------------------- accordatore

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeTunerSetEnabled(JNIEnv*, jobject, jboolean on) {
    eng().tuner().setEnabled(on == JNI_TRUE); // avvia/ferma il thread di analisi (attesa massima ~40 ms)
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeTunerGetState(JNIEnv* env, jobject, jfloatArray out) {
    float s[tuner::kNumTunerFields];
    eng().tuner().getState(s, tuner::kNumTunerFields);
    const jsize n = std::min<jsize>(env->GetArrayLength(out), tuner::kNumTunerFields);
    env->SetFloatArrayRegion(out, 0, n, s);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeTunerStartRecording(JNIEnv*, jobject, jfloat seconds) {
    eng().tuner().startRecording(seconds);
}

JNIEXPORT jfloatArray JNICALL
Java_org_nama2_android_NativeEngine_nativeTunerTakeRecording(JNIEnv* env, jobject) {
    std::vector<float> v;
    double rate = 0.0;
    if (!eng().tuner().takeRecording(v, rate) || v.empty()) return nullptr;
    jfloatArray a = env->NewFloatArray(static_cast<jsize>(v.size()));
    if (a == nullptr) return nullptr;
    env->SetFloatArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
    return a;
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetOutputMuted(JNIEnv*, jobject, jboolean muted) {
    eng().setOutputMuted(muted == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSetDelayHold(JNIEnv*, jobject, jboolean on, jboolean elastic) {
    eng().setDelayHold(on == JNI_TRUE, elastic == JNI_TRUE); // lock-free: sicuro dal main thread
}

// ---------------------------------------------------------------- registrazione (pagina Rec)

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeRecStart(JNIEnv* env, jobject, jstring di, jstring wet, jstring base, jboolean waitSession) {
    return toJ(env, eng().recStart(fromJ(env, di), fromJ(env, wet), fromJ(env, base), waitSession == JNI_TRUE));
}

/** Un giro del loop (§7z38): source 1 = sessione (passFrames = B - A), 2 = Player. "" se partito. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeRecStartLoop(JNIEnv* env, jobject, jstring di, jstring wet, jstring base, jint source,
                                                     jlong passFrames, jlong tailFrames, jboolean continuous) {
    return toJ(env, eng().recStartLoop(fromJ(env, di), fromJ(env, wet), fromJ(env, base), source, passFrames, tailFrames,
                                       continuous == JNI_TRUE));
}

/** Metronomo libero alla partenza dell'ultima registrazione libera (§7z39): valido, prossimo battito, numero, periodo, battiti per battuta. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeRecMetronome(JNIEnv* env, jobject, jdoubleArray out) {
    double v[5];
    eng().recMetronome(v);
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(5, env->GetArrayLength(out)), v);
}

/** Giri dell'overdub continuo: inizio nel file, orologio della sessione su A, picchi (DI, chitarra). Ritorna quanti. */
JNIEXPORT jint JNICALL
Java_org_nama2_android_NativeEngine_nativeRecPasses(JNIEnv* env, jobject, jlongArray bounds, jlongArray clocks, jfloatArray peaks) {
    const int max = std::min<int>(env->GetArrayLength(bounds), rec::Recorder::kMaxPasses);
    std::vector<int64_t> b(static_cast<size_t>(max)), c(static_cast<size_t>(max));
    std::vector<float> p(static_cast<size_t>(max) * 2);
    const int n = std::min(eng().recPasses(b.data(), c.data(), p.data(), max), max);
    if (n > 0) {
        std::vector<jlong> jb(b.begin(), b.begin() + n), jc(c.begin(), c.begin() + n);
        env->SetLongArrayRegion(bounds, 0, n, jb.data());
        if (env->GetArrayLength(clocks) >= n) env->SetLongArrayRegion(clocks, 0, n, jc.data());
        if (env->GetArrayLength(peaks) >= 2 * n) env->SetFloatArrayRegion(peaks, 0, 2 * n, p.data());
    }
    return n;
}

/** out: frame registrati, frame d'inizio nella sessione, frame persi, errore di scrittura (0/1), picco della base, frame della
 *  base, frame prima di A, lunghezza del giro, orologio della sessione su A, giro completo (0/1). */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeRecStop(JNIEnv* env, jobject, jdoubleArray out) {
    const rec::Recorder::Result r = eng().recStop();
    const double v[10] = {static_cast<double>(r.frames), static_cast<double>(r.startFrame), static_cast<double>(r.overflow),
                          r.writeError ? 1.0 : 0.0, static_cast<double>(r.basePeak), static_cast<double>(r.baseFrames),
                          static_cast<double>(r.preFrames), static_cast<double>(r.passFrames), static_cast<double>(r.startClock),
                          r.passDone ? 1.0 : 0.0};
    putDoubles(env, out, v, 10);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeRecGetState(JNIEnv* env, jobject, jdoubleArray out) {
    double v[rec::kNumRecorderState];
    eng().recorder().getState(v, rec::kNumRecorderState);
    putDoubles(env, out, v, rec::kNumRecorderState);
}

JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSetLayout(JNIEnv* env, jobject, jstring json) {
    return toJ(env, eng().sessionSetLayout(fromJ(env, json)));
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionClear(JNIEnv*, jobject) { eng().sessionClear(); }

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSetPlaying(JNIEnv*, jobject, jboolean play) {
    eng().session().setPlaying(play == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSeek(JNIEnv*, jobject, jlong frame) { eng().session().seek(frame); }

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSetTrack(JNIEnv*, jobject, jint index, jfloat gain, jboolean mute) {
    eng().session().setTrackGain(index, gain);
    eng().session().setTrackMute(index, mute == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSetReamp(JNIEnv*, jobject, jint index) { eng().session().setReamp(index); }

/**
 * Metronomo (§7z39): acceso, tempo libero (BPM), battiti per battuta, accento, volume 0..1, suono (0 clic, 1 legno,
 * 2 charleston), sui battiti del brano o della sessione che suonano.
 */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeMetronome(JNIEnv*, jobject, jboolean on, jdouble bpm, jint meter, jboolean accent, jfloat volume,
                                                   jint sound, jboolean follow) {
    eng().setMetronome(on == JNI_TRUE, bpm, meter, accent == JNI_TRUE, volume, sound, follow == JNI_TRUE);
}

// ---- loop station (§7z43) ----

/** Pagina della loop station aperta: la storia dell'ingresso gira e i primi 10 s del giro sono pronti. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLoopStationOpen(JNIEnv*, jobject, jboolean open) {
    eng().loopStation().setOpen(open == JNI_TRUE);
}

/**
 * Impostazioni salvate: modo (0 overdub, 1 un giro, 2 sostituisci), metronomo, BPM, battiti per battuta, battuta di
 * conteggio, clic anche sul loop, latenza andata e ritorno (frame), volume del loop; clic: volume, suono, accento.
 */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLoopStationSettings(JNIEnv*, jobject, jint mode, jboolean metronome, jdouble bpm, jint meter,
                                                             jboolean countIn, jboolean clickOnLoop, jlong latency, jfloat level,
                                                             jfloat clickVolume, jint clickSound, jboolean clickAccent) {
    engine::LoopStation& st = eng().loopStation();
    st.setSettings(mode, metronome == JNI_TRUE, bpm, meter, countIn == JNI_TRUE, clickOnLoop == JNI_TRUE, latency);
    st.setLevel(level);
    eng().setLoopClick(clickVolume, clickSound, clickAccent == JNI_TRUE);
}

/** Un comando (LoopStation::Cmd) con l'istante dell'evento (System.nanoTime, 0 = adesso). */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLoopStationCommand(JNIEnv*, jobject, jint cmd, jlong eventNanos) {
    eng().loopStation().command(cmd, eventNanos);
}

/** Stato (LoopStationStateIndex) in out. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLoopStationState(JNIEnv* env, jobject, jdoubleArray out) {
    double v[engine::kNumLoopStationState];
    eng().loopStation().getState(v, engine::kNumLoopStationState);
    putDoubles(env, out, v, engine::kNumLoopStationState);
}

/** Il loop come si sente in un WAV float stereo. "" se salvato. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeLoopStationSave(JNIEnv* env, jobject, jstring path) {
    return toJ(env, eng().loopStation().save(fromJ(env, path), eng().running()));
}

/** Pagina chiusa e loop vuoto: libera la memoria. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLoopStationRelease(JNIEnv*, jobject) {
    eng().loopStation().release(eng().running());
}

static std::vector<double> doublesOf(JNIEnv* env, jdoubleArray a) {
    std::vector<double> v;
    if (a == nullptr) return v;
    v.resize(static_cast<size_t>(env->GetArrayLength(a)));
    if (!v.empty()) env->GetDoubleArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
    return v;
}

/** Battiti del brano nel Player (secondi del brano) per il metronomo; vuoto = nessuno. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativePlayerSetBeats(JNIEnv* env, jobject, jdoubleArray beats, jint downbeat, jint meter) {
    eng().setPlayerBeats(doublesOf(env, beats), downbeat, meter);
}

/** Battiti della sessione (secondi di sessione) per il metronomo; vuoto = nessuno. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSetBeats(JNIEnv* env, jobject, jdoubleArray beats, jint downbeat, jint meter) {
    eng().setSessionBeats(doublesOf(env, beats), downbeat, meter);
}

/** Loop A-B della sessione in frame (§7z38). */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionSetLoop(JNIEnv*, jobject, jlong a, jlong b, jboolean on) {
    eng().session().setLoop(a, b, on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeSessionGetState(JNIEnv* env, jobject, jdoubleArray out) {
    double v[rec::kNumSessionState];
    eng().session().getState(v, rec::kNumSessionState);
    putDoubles(env, out, v, rec::kNumSessionState);
}

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLatencyProbeStart(JNIEnv*, jobject) { eng().latencyProbe().start(); }

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLatencyProbeCancel(JNIEnv*, jobject) { eng().latencyProbe().cancel(); }

/** out: stato (0 fermo, 1 in corso, 2 fatto, 3 non riuscito), ritardo in frame, clic ricevuti, dispersione in frame. */
JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeLatencyProbeState(JNIEnv* env, jobject, jdoubleArray out) {
    auto& p = eng().latencyProbe();
    const double v[4] = {static_cast<double>(p.status()), static_cast<double>(p.resultFrames()), static_cast<double>(p.detected()),
                         static_cast<double>(p.spread())};
    putDoubles(env, out, v, 4);
}

/** Bloccante: da chiamare da un thread in background. "" se ok. */
JNIEXPORT jstring JNICALL
Java_org_nama2_android_NativeEngine_nativeRender(JNIEnv* env, jobject, jstring job) {
    return toJ(env, eng().render(fromJ(env, job)));
}

JNIEXPORT jfloat JNICALL
Java_org_nama2_android_NativeEngine_nativeRenderProgress(JNIEnv*, jobject) { return eng().renderProgress(); }

JNIEXPORT void JNICALL
Java_org_nama2_android_NativeEngine_nativeRenderCancel(JNIEnv*, jobject) { eng().renderCancel(); }

/** Forma d'onda di un WAV registrato (picco ogni bucketFrames frame); null se il file non si legge. */
JNIEXPORT jfloatArray JNICALL
Java_org_nama2_android_NativeEngine_nativeWavPeaks(JNIEnv* env, jobject, jstring path, jint bucketFrames) {
    const std::vector<float> p = rec::wavPeaks(fromJ(env, path), bucketFrames);
    jfloatArray a = env->NewFloatArray(static_cast<jsize>(p.size()));
    if (a == nullptr) return nullptr;
    if (!p.empty()) env->SetFloatArrayRegion(a, 0, static_cast<jsize>(p.size()), p.data());
    return a;
}

/** Picchi (primi n valori) e valori efficaci (altri n) ogni bucketFrames frame (§7z38). */
JNIEXPORT jfloatArray JNICALL
Java_org_nama2_android_NativeEngine_nativeWavLevels(JNIEnv* env, jobject, jstring path, jint bucketFrames, jlong from, jlong to) {
    const std::vector<float> p = rec::wavPeaksRms(fromJ(env, path), bucketFrames, from, to);
    jfloatArray a = env->NewFloatArray(static_cast<jsize>(p.size()));
    if (a == nullptr) return nullptr;
    if (!p.empty()) env->SetFloatArrayRegion(a, 0, static_cast<jsize>(p.size()), p.data());
    return a;
}

/** Tempo, battiti, tonalità e accordatura di un WAV (la base registrata di una sessione, §7z38); null se non leggibile. */
JNIEXPORT jdoubleArray JNICALL
Java_org_nama2_android_NativeEngine_nativeAnalyzeWav(JNIEnv* env, jobject, jstring path) {
    rec::WavReader r;
    std::string err;
    if (!r.open(fromJ(env, path), err) || r.frames() <= 0) return nullptr;
    player::TrackAnalyzer an;
    an.begin(static_cast<double>(r.sampleRate()));
    const int ch = r.channels();
    constexpr int64_t kBlock = 1 << 14;
    std::vector<float> buf(static_cast<size_t>(kBlock * ch));
    std::vector<int16_t> pcm(static_cast<size_t>(kBlock * 2));
    for (int64_t pos = 0; pos < r.frames(); pos += kBlock) {
        const int64_t n = std::min(kBlock, r.frames() - pos);
        r.read(pos, n, buf.data());
        for (int64_t i = 0; i < n; ++i) {
            const float l = buf[static_cast<size_t>(i * ch)];
            const float rr = ch > 1 ? buf[static_cast<size_t>(i * ch + 1)] : l;
            pcm[static_cast<size_t>(2 * i)] = static_cast<int16_t>(std::max(-32768.0f, std::min(32767.0f, l * 32767.0f)));
            pcm[static_cast<size_t>(2 * i + 1)] = static_cast<int16_t>(std::max(-32768.0f, std::min(32767.0f, rr * 32767.0f)));
        }
        an.append(pcm.data(), n);
    }
    const std::vector<double> v = player::packAnalysis(an.finish());
    jdoubleArray a = env->NewDoubleArray(static_cast<jsize>(v.size()));
    if (a == nullptr) return nullptr;
    env->SetDoubleArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
    return a;
}

/** Ripara l'intestazione di un WAV interrotto; ritorna i frame (-1 = non leggibile). */
JNIEXPORT jlong JNICALL
Java_org_nama2_android_NativeEngine_nativeWavRepair(JNIEnv* env, jobject, jstring path) {
    return static_cast<jlong>(rec::repairWav(fromJ(env, path)));
}

JNIEXPORT jint JNICALL
Java_org_nama2_android_NativeEngine_nativeEngineRate(JNIEnv*, jobject) { return eng().sampleRate(); }

} // extern "C"
