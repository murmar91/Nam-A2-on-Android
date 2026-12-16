package org.nama2.android.diag

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import org.nama2.android.NativeEngine
import java.io.File
import java.util.Locale

/**
 * Scatola nera, lato app (§7z46). Il motore scrive da solo un file per ogni sessione audio (`engine/BlackBox.h`): qui si
 * aggiunge quello che sa solo l'app — controller MIDI, tocchi, preset, temperatura, batteria, schermo — perché quando il flusso
 * audio si ferma per qualche millisecondo la domanda è cosa stava succedendo nel telefono. Senza una sessione in corso le
 * righe si perdono e basta.
 */
object BlackBox {
    private const val DIR = "scatola"
    /** Spazio delle sessioni nel rapporto, dalla più recente: una serata di prove e quello che si è fatto dopo. */
    const val REPORT_CHARS = 600_000
    const val ENVIRONMENT_EVERY_MS = 60_000L

    private var dir: File? = null
    private var environmentAt = 0L
    private var status = -1
    private var app = "?"

    /** [version]: quella di adesso; nel rapporto possono esserci sessioni di una build di prima. */
    fun init(context: Context, version: String) {
        app = version
        val d = File(context.filesDir, DIR)
        dir = d
        runCatching { NativeEngine.nativeBlackBoxDir(d.path) }
    }

    fun note(text: String) { runCatching { NativeEngine.nativeBlackBoxNote(text) } }

    /** A motore spento: così ogni sessione comincia con la sua riga [environment]. */
    fun idle() { environmentAt = 0L }

    /** A motore acceso, quante volte si vuole: scrive una riga al minuto, o appena cambia lo stato termico. */
    fun environment(context: Context, now: Long, foreground: Boolean) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val thermal = runCatching { pm.currentThermalStatus }.getOrDefault(-1)
        if (environmentAt > 0 && now - environmentAt < ENVIRONMENT_EVERY_MS && thermal == status) return
        environmentAt = now
        status = thermal
        val battery = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        fun extra(name: String) = battery?.getIntExtra(name, -1) ?: -1
        val headroom = if (Build.VERSION.SDK_INT >= 30) runCatching { pm.getThermalHeadroom(0) }.getOrDefault(Float.NaN) else Float.NaN
        note("ambiente: calore $thermal (${"%.2f".format(Locale.ROOT, headroom)}), batteria ${extra(BatteryManager.EXTRA_LEVEL)} % a " +
            "${"%.1f".format(Locale.ROOT, extra(BatteryManager.EXTRA_TEMPERATURE) / 10f)} gradi, in carica ${yes(extra(BatteryManager.EXTRA_PLUGGED) > 0)}, " +
            "risparmio ${yes(pm.isPowerSaveMode)}, schermo ${yes(pm.isInteractive)}, primo piano ${yes(foreground)}, " +
            "pulizie di memoria ${Debug.getRuntimeStat("art.gc.gc-count") ?: "?"}, app $app")
    }

    private fun yes(b: Boolean) = if (b) "sì" else "no"

    fun report(): String = dir?.let { d -> text(d.listFiles()?.toList().orEmpty(), REPORT_CHARS) { it.readText() } } ?: NOTHING

    const val NOTHING = "nessuna sessione registrata\n"

    /**
     * Le sessioni dei [files] (il nome comincia con la data), dalla più recente, intere finché stanno in [budget] caratteri; poi
     * senza le pause brevi. La più recente c'è comunque: se da sola è troppo lunga se ne tengono l'inizio e la fine.
     */
    fun text(files: List<File>, budget: Int, read: (File) -> String): String {
        val sessions = files.filter { it.name.firstOrNull()?.isDigit() == true && it.name.endsWith(".txt") }.sortedByDescending { it.name }
        if (sessions.isEmpty()) return NOTHING
        val out = StringBuilder()
        var left = budget
        for ((i, f) in sessions.withIndex()) {
            var t = runCatching { read(f) }.getOrElse { "illeggibile: $it\n" }
            if (t.length > left) t = withoutShortPauses(t)
            if (t.length > left) {
                if (i > 0) {
                    out.append("(altre ${sessions.size - i} sessioni più vecchie non ci stanno)\n")
                    break
                }
                t = t.take(budget / 4).substringBeforeLast('\n') + "\n(…)\n" + t.takeLast(budget * 3 / 4).substringAfter('\n')
            }
            left -= t.length
            out.append("--- sessione ").append(f.name.removeSuffix(".txt")).append(" ---\n").append(t)
            if (!t.endsWith("\n")) out.append('\n')
        }
        return out.toString()
    }

    /**
     * Le pause sotto i 3 ms sono quasi tutte le righe di una serata e non fanno danni (la coda più corta le regge): quante sono
     * lo dicono i numeri del minuto.
     */
    private fun withoutShortPauses(t: String): String {
        fun short(line: String): Boolean {
            val part = line.split(' ', limit = 4) // «1234.5 P 2.31 a 7>4 …»
            return part.size >= 3 && part[1] == "P" && (part[2].toFloatOrNull() ?: return false) < 3f
        }
        val kept = t.lines().filterNot(::short)
        return if (kept.size == t.lines().size) t else kept.joinToString("\n").trimEnd('\n') + "\n# senza le pause sotto i 3 ms, per far posto\n"
    }
}
