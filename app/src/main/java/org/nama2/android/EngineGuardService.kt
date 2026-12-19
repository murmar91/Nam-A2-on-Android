package org.nama2.android

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import org.nama2.android.audio.UsbDriver
import org.nama2.android.diag.AppLog

/**
 * Ferma il motore audio quando l'app viene tolta dall'elenco delle app recenti (swipe).
 *
 * In quel caso Android uccide il processo senza chiamare onDestroy: gli stream USB restavano aperti e il sistema
 * audio lasciava la scheda (es. Zoom H4) in uno stato in cui ogni apertura successiva falliva con ErrorDisconnected
 * fino al riavvio del telefono (rapporti del 28/10). Un servizio con stopWithTask="false" riceve onTaskRemoved
 * prima della fine del processo e chiude gli stream per bene.
 */
class EngineGuardService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onTaskRemoved(rootIntent: Intent?) {
        AppLog.log("App tolta dalle recenti: arresto del motore")
        // anche la scheda col driver dell'app torna ad Android: se il processo morisse con la scheda presa, Android non
        // la rivedrebbe fino al ricollegamento del cavo
        stopEngineBriefly("task rimosso", releaseUsb = true)
        stopSelf()
    }

    override fun onDestroy() {
        stopEngineBriefly("servizio terminato")
        super.onDestroy()
    }

    /** Arresto fuori dal thread principale (un sistema audio che non risponde non deve causare un ANR), attesa max 3 s. */
    private fun stopEngineBriefly(why: String, releaseUsb: Boolean = false) {
        val t0 = SystemClock.elapsedRealtime()
        val t = Thread {
            // una take in corso: si chiudono i file (intestazioni a posto); al riavvio la sessione la recupera
            runCatching { NativeEngine.nativeRecStop(DoubleArray(5)) }
            runCatching { NativeEngine.nativeStop() }
            UsbDriver.logSession(why)
            // anche il driver del processo (§7z49): un'Activity nuova nello stesso processo non deve crederla ancora aperta
            if (releaseUsb) runCatching { UsbDriver.releaseProcess() }
        }
        t.start()
        runCatching { t.join(3_000) }
        AppLog.log("Motore fermato ($why) in ${SystemClock.elapsedRealtime() - t0} ms${if (t.isAlive) " — ANCORA IN CORSO" else ""}")
    }
}
