package org.nama2.android

import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * La coda dei comandi al motore audio: **un solo thread** li esegue, uno alla volta, nell'ordine in cui arrivano.
 *
 * Perché. Avvio, arresto, caricamento di modelli e IR, layout della sessione e partenza della registrazione prendono il mutex
 * di controllo del motore (fino a 4 s di attesa) e un avvio con la scheda USB che non risponde può durare 10 s. Chiamati
 * dal thread principale congelano lo schermo (ANR); chiamati da thread diversi non hanno un ordine garantito (un modello
 * poteva arrivare prima di un arresto richiesto prima). Con la coda il thread principale non aspetta mai e l'ordine è quello dei comandi.
 *
 * Senza dipendenze da Android: [deliver] riporta il risultato dove serve (nell'app: il thread principale); nei test è diretto.
 * Il thread audio in tempo reale non passa di qui: i parametri, i livelli e i comandi senza mutex restano chiamate dirette.
 */
class EngineQueue(private val deliver: (() -> Unit) -> Unit = { it() }, private val clock: () -> Long = System::currentTimeMillis) {

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "engine-cmd").apply { isDaemon = true } }
    private val lock = Any()
    private val waiting = ArrayList<Task>()
    private var running: Task? = null
    private var runningSince = 0L
    private val counter = AtomicInteger()

    private class Task(val id: Int, val label: String, val key: String?, val body: () -> Unit)

    /** Cosa sta facendo la coda: comando in corso (con da quanto), comandi in attesa. Per la diagnosi e per l'interfaccia. */
    class Snapshot(val current: String?, val runningForMs: Long, val queued: List<String>)

    fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(running?.label, if (running != null) clock() - runningSince else 0L, waiting.map { it.label })
    }

    val isIdle: Boolean get() = synchronized(lock) { running == null && waiting.isEmpty() }

    /**
     * Mette in coda [op]; il risultato (o l'eccezione) va a [onDone] tramite [deliver].
     * Con [onceKey]: se un comando con la stessa chiave è già in coda e non è ancora partito, non se ne aggiunge un altro
     * (quello in attesa leggerà lo stato più recente quando parte): per i comandi del tipo «applica la scelta attuale».
     * Restituisce false se è stato scartato per questo motivo.
     */
    fun <T> submit(label: String, onceKey: String? = null, op: () -> T, onDone: ((Result<T>) -> Unit)? = null): Boolean {
        val task = Task(counter.incrementAndGet(), label, onceKey) {
            val r = runCatching(op)
            if (onDone != null) deliver { onDone(r) }
        }
        synchronized(lock) {
            if (onceKey != null && waiting.any { it.key == onceKey }) return false
            waiting += task
        }
        executor.execute { runNext() }
        return true
    }

    private fun runNext() {
        val task = synchronized(lock) {
            val t = waiting.removeFirstOrNull() ?: return
            running = t; runningSince = clock(); t
        }
        try { task.body() } finally { synchronized(lock) { running = null } }
    }

    /** Come [submit], ma per le coroutine: sospende finché il comando non è finito e restituisce il risultato (o rilancia l'errore). */
    suspend fun <T> await(label: String, op: () -> T): T = suspendCancellableCoroutine { cont ->
        submit(label, null, op) { r -> if (cont.isActive) cont.resumeWith(r) }
    }
}
