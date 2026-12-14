package org.nama2.android.playalong

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.NativeEngine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Metronomo (DECISIONI §7z39). Il clic va solo in uscita: non entra nelle registrazioni né nelle esportazioni. Suona al
 * tempo scelto; quando il brano o la sessione suonano e se ne conoscono i battiti, il motore lo mette su quei battiti (al
 * campione, anche nel loop e con la velocità cambiata) e qui si mostra il loro tempo ([followBpm]).
 *
 * [loopBars] = loop sul metronomo: senza brano, Rec registra su un loop di tante battute dopo una battuta di conteggio.
 */
class Metronome(private val prefs: SharedPreferences) {
    var on by mutableStateOf(false); private set
    var bpm by mutableIntStateOf(prefs.getInt("met_bpm", 100).coerceIn(MIN_BPM, MAX_BPM)); private set
    var meter by mutableIntStateOf(prefs.getInt("met_meter", 4).coerceIn(2, 7)); private set
    var accent by mutableStateOf(prefs.getBoolean("met_accent", true)); private set
    var volume by mutableFloatStateOf(prefs.getFloat("met_volume", 0.6f).coerceIn(0f, 1f)); private set
    var sound by mutableIntStateOf(prefs.getInt("met_sound", 0).coerceIn(0, 2)); private set
    var loopBars by mutableIntStateOf(prefs.getInt("met_loop", 0)); private set
    /** Sui battiti del brano o della sessione che suonano (se se ne conoscono i battiti), invece che al tempo scelto qui. */
    var followSong by mutableStateOf(prefs.getBoolean("met_follow", true)); private set
    /** Tempo che si sente del brano o della sessione che il clic segue (0 = nessuno: tempo scelto qui). */
    var followBpm by mutableDoubleStateOf(0.0); private set
    var followMeter by mutableIntStateOf(0); private set
    private val taps = ArrayDeque<Long>()

    init { push() }

    /** Battiti del metronomo salvati nella sessione: si seguono anche senza [followSong]. */
    private var followAlways by mutableStateOf(false)

    /** Il clic segue il brano o la sessione: il tempo è il loro ([followBpm]). */
    val following: Boolean get() = (followSong || followAlways) && followBpm > 0

    fun toggle() { on = !on; push() }
    fun stepBpm(dir: Int) = chooseBpm(bpm + dir)

    fun chooseBpm(v: Int) {
        bpm = v.coerceIn(MIN_BPM, MAX_BPM)
        prefs.edit().putInt("met_bpm", bpm).apply()
        push()
    }

    /** Tempo battuto: la media degli ultimi colpi (dopo una pausa di 2 s si ricomincia). */
    fun tap() {
        val now = SystemClock.uptimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.addLast(now)
        while (taps.size > 6) taps.removeFirst()
        if (taps.size >= 3) chooseBpm((60000.0 * (taps.size - 1) / (taps.last() - taps.first()).coerceAtLeast(1)).roundToInt())
    }

    fun chooseMeter(m: Int) { meter = m.coerceIn(2, 7); prefs.edit().putInt("met_meter", meter).apply(); push() }
    fun chooseAccent(a: Boolean) { accent = a; prefs.edit().putBoolean("met_accent", a).apply(); push() }
    fun chooseSound(s: Int) { sound = s.coerceIn(0, 2); prefs.edit().putInt("met_sound", sound).apply(); push() }
    fun chooseFollow(f: Boolean) { followSong = f; prefs.edit().putBoolean("met_follow", f).apply(); push() }
    fun chooseLoopBars(b: Int) { loopBars = b.coerceIn(0, 64); prefs.edit().putInt("met_loop", loopBars).apply() }

    /** [save] = fine del trascinamento: il valore si ricorda. */
    fun chooseVolume(v: Float, save: Boolean) {
        volume = v.coerceIn(0f, 1f)
        if (save) prefs.edit().putFloat("met_volume", volume).apply()
        push()
    }

    /** Tempo e battiti per battuta del brano o della sessione che si sentono ([bpm] 0 = nessuno); [always] = battiti del metronomo. */
    fun follow(bpm: Double, meter: Int, always: Boolean = false) {
        if (abs(bpm - followBpm) < 0.005 && meter == followMeter && always == followAlways) return
        followBpm = bpm
        followMeter = meter
        followAlways = always
        push()
    }

    /** Il loop sul metronomo fa il conteggio col clic: si accende. */
    fun ensureOn() { if (!on) toggle() }

    private fun push() = NativeEngine.nativeMetronome(
        on, if (following) followBpm else bpm.toDouble(), if (following && followMeter > 0) followMeter else meter, accent, volume, sound,
        followSong || followAlways,
    )

    companion object {
        const val MIN_BPM = 30
        const val MAX_BPM = 300
        /** Battiti per battuta che si possono scegliere. */
        val METERS = listOf(2, 3, 4, 5, 6, 7)
        /** Battute del loop sul metronomo (0 = niente loop). */
        val LOOP_BARS = listOf(0, 1, 2, 4, 8, 16)
    }
}
