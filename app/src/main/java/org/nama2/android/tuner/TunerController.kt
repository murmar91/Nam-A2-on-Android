package org.nama2.android.tuner

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.NativeEngine
import org.nama2.android.TunerField
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

private val SHARPS = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
private val FLATS = listOf("C", "D♭", "D", "E♭", "E", "F", "G♭", "G", "A♭", "A", "B♭", "B")

fun noteName(midi: Int, flats: Boolean = false): String = (if (flats) FLATS else SHARPS)[((midi % 12) + 12) % 12]
fun noteOctave(midi: Int): Int = floor(midi / 12.0).toInt() - 1

/** Lettura cromatica: nota più vicina e scarto. */
data class MonoReading(val midi: Int, val cents: Float, val freq: Float, val live: Boolean, val age: Float)

/** Diagnosi del motore dell'accordatore (riga "Diagnosi" della pagina). */
data class TunerDiag(
    val analysesPerSec: Float,
    val bufferSec: Float,
    val sampleRate: Float,
    val analysisMs: Float,
    /** -1 nessuna registrazione, 0..1 in corso, 1 pronta */
    val record: Float,
)

/**
 * Stato e comandi dell'accordatore cromatico. L'analisi gira nel motore nativo (thread dedicato, attivo solo
 * quando l'accordatore è aperto); qui si leggono i risultati e si conservano le preferenze.
 */
class TunerController(private val prefs: SharedPreferences) {
    var open by mutableStateOf(false); private set
    var a4 by mutableFloatStateOf(prefs.getFloat("tuner_a4", 440f).coerceIn(A4_MIN, A4_MAX)); private set
    var mute by mutableStateOf(prefs.getBoolean("tuner_mute", true)); private set
    private var state by mutableStateOf(FloatArray(TunerField.COUNT))
    private val buf = FloatArray(TunerField.COUNT)

    /** Registrazione di diagnosi in corso (avviata da questa pagina). */
    var recording by mutableStateOf(false); private set
    /** La registrazione è finita: la pagina chiede dove salvarla. */
    var recordingReady by mutableStateOf(false)
    private var rateCount = 0f
    private var rateTime = 0L
    private var analysesPerSec by mutableFloatStateOf(0f)

    val levelDb: Float get() = state[TunerField.LEVEL_DB]

    fun open() {
        if (open) return
        open = true
        NativeEngine.nativeTunerSetEnabled(true)
        NativeEngine.nativeSetOutputMuted(mute)
    }

    fun close() {
        if (!open) return
        open = false
        recording = false
        NativeEngine.nativeTunerSetEnabled(false)
        NativeEngine.nativeSetOutputMuted(false)
    }

    /** Da chiamare ~30 volte al secondo mentre l'accordatore è visibile. */
    fun poll() {
        if (!open) return
        NativeEngine.nativeTunerGetState(buf)
        state = buf.copyOf()
        // analisi al secondo, misurate sull'ultimo secondo
        val now = System.nanoTime()
        val count = buf[TunerField.DIAG_BASE + TunerField.D_ANALYSES]
        if (rateTime == 0L || count < rateCount) { rateTime = now; rateCount = count }
        else if (now - rateTime >= 1_000_000_000L) {
            analysesPerSec = (count - rateCount) / ((now - rateTime) / 1e9f)
            rateTime = now
            rateCount = count
        }
        if (recording && buf[TunerField.DIAG_BASE + TunerField.D_RECORD] >= 1f) {
            recording = false
            recordingReady = true
        }
    }

    fun diag(): TunerDiag {
        val d = TunerField.DIAG_BASE
        return TunerDiag(
            analysesPerSec = analysesPerSec,
            bufferSec = state[d + TunerField.D_BUFFER_SEC],
            sampleRate = state[d + TunerField.D_SAMPLE_RATE],
            analysisMs = state[d + TunerField.D_ANALYSIS_MS],
            record = state[d + TunerField.D_RECORD],
        )
    }

    /** Registra l'ingresso grezzo (quello che analizza l'accordatore) per la diagnosi. */
    fun startRecording(seconds: Float = RECORD_SECONDS) {
        if (!open) return
        recordingReady = false
        recording = true
        NativeEngine.nativeTunerStartRecording(seconds)
    }

    /** Campioni della registrazione finita (null se non c'è). */
    fun takeRecording(): Pair<FloatArray, Int>? {
        val rate = state[TunerField.DIAG_BASE + TunerField.D_SAMPLE_RATE].toInt()
        val data = NativeEngine.nativeTunerTakeRecording() ?: return null
        return data to rate
    }

    /** Come si vede lo scarto: scala con indicatore oppure stroboscopio (disegno che gira e si ferma). */
    var displayStyle by mutableIntStateOf(prefs.getInt("display_style", STYLE_LED).coerceIn(0, 1)); private set
    val strobe: Boolean get() = displayStyle == STYLE_STROBE

    fun chooseDisplayStyle(s: Int) {
        displayStyle = s.coerceIn(0, 1)
        prefs.edit().putInt("display_style", displayStyle).apply()
    }

    /** La4 di riferimento: la nota e lo scarto si calcolano qui dalla frequenza misurata ([mono]). */
    fun chooseA4(hz: Float) {
        a4 = (hz.roundToInt().toFloat()).coerceIn(A4_MIN, A4_MAX)
        prefs.edit().putFloat("tuner_a4", a4).apply()
    }

    fun chooseMute(on: Boolean) {
        mute = on
        prefs.edit().putBoolean("tuner_mute", on).apply()
        if (open) NativeEngine.nativeSetOutputMuted(on)
    }

    /** null se non è mai stata rilevata una nota. */
    fun mono(): MonoReading? {
        val f = state[TunerField.MONO_FREQ]
        if (f <= 0f) return null
        val m = 69.0 + 12.0 * ln(f / a4.toDouble()) / ln(2.0)
        val n = m.roundToInt()
        return MonoReading(n, ((m - n) * 100.0).toFloat(), f, state[TunerField.MONO_ACTIVE] > 0.5f, state[TunerField.MONO_AGE])
    }

    companion object {
        const val STYLE_LED = 0
        const val STYLE_STROBE = 1
        const val RECORD_SECONDS = 10f
        const val A4_MIN = 415f
        const val A4_MAX = 466f
        /** Entro questo scarto la nota è considerata intonata (verde). */
        const val IN_TUNE_CENTS = 2f
        fun inTune(cents: Float) = abs(cents) <= IN_TUNE_CENTS
    }
}
