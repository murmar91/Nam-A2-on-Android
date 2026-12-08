package org.nama2.android.diag

import android.util.Log
import org.nama2.android.NativeEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro di diagnosi dell'app, salvato in un file (sopravvive a chiusure, blocchi e crash) e
 * copiato anche nel registro del motore, così il rapporto mostra un'unica sequenza di eventi.
 *
 * Registra: ciclo di vita dell'app, schede audio collegate/scollegate, avvii e arresti del motore con
 * la durata, errori, eccezioni non gestite. Più un "segnalibro" dell'operazione del motore in corso:
 * se l'app viene chiusa mentre un'operazione è bloccata, al riavvio lo si sa.
 */
object AppLog {
    private const val TAG = "NamA2App"
    private const val MAX_FILE_BYTES = 300 * 1024
    private const val MAX_MEMORY_LINES = 800

    private var file: File? = null
    private var opFile: File? = null
    private val memory = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("dd/MM HH:mm:ss.SSS", Locale.ROOT)

    /** Operazione rimasta "in corso" alla fine dell'esecuzione precedente (bloccata o app chiusa a metà). */
    var interruptedOp: String? = null
        private set

    @Synchronized
    fun init(dir: File) {
        if (file != null) return
        val f = File(dir, "diagnostica.log")
        // tiene il file sotto il limite: si conserva la seconda metà (gli eventi più recenti)
        runCatching {
            if (f.length() > MAX_FILE_BYTES) {
                val keep = f.readText().takeLast(MAX_FILE_BYTES / 2)
                f.writeText("…\n" + keep.substringAfter('\n'))
            }
        }
        file = f
        opFile = File(dir, "operazione_in_corso.txt")
        interruptedOp = runCatching { opFile?.takeIf { it.exists() }?.readText()?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        runCatching { opFile?.delete() }

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            log("CRASH nel thread ${t.name}: ${Log.getStackTraceString(e).take(4000)}")
            previous?.uncaughtException(t, e)
        }
    }

    @Synchronized
    fun log(message: String) {
        val line = "${stamp.format(Date())}  $message"
        memory.addLast(line)
        while (memory.size > MAX_MEMORY_LINES) memory.removeFirst()
        runCatching { file?.appendText(line + "\n") }
        Log.i(TAG, message)
        runCatching { NativeEngine.nativeDiagNote(message) }
    }

    /** Segna l'inizio di un'operazione del motore che potrebbe bloccarsi (scritta subito su file). */
    @Synchronized
    fun beginOp(name: String) {
        runCatching { opFile?.writeText("$name (iniziata ${stamp.format(Date())})") }
    }

    @Synchronized
    fun endOp() {
        runCatching { opFile?.delete() }
    }

    /** Contenuto del file (anche delle esecuzioni precedenti). */
    @Synchronized
    fun fileText(): String = runCatching { file?.readText() }.getOrNull() ?: memory.joinToString("\n")
}
