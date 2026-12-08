package org.nama2.android.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Memoria per scheda: modo d'avvio, buffer automatico e margine d'ingresso imparati sessione dopo sessione. */
class StartMemoryTest {
    private val stamp = "123-456"
    private fun out(
        attempt: Int = 0, sys: Int = 0, auto: Boolean = true, minLat: Boolean = false, bursts: Int = 2, raises: Int = 0,
        margin: Int = 84, und: Int = 0, secs: Double = 120.0,
    ) = SessionOutcome(attempt, sys, auto, minLat, bursts, raises, margin, und, secs)

    @Test
    fun codificaEDecodifica() {
        val p = StartProfile(attempt = 2, bursts = 3, margin = 132, clean = 1)
        assertEquals(p, StartMemory.decode(StartMemory.encode(p, stamp), stamp))
    }

    @Test
    fun altraVersioneOIlleggibileSiRiparteDaZero() {
        val enc = StartMemory.encode(StartProfile(attempt = 2), stamp)
        assertNull(StartMemory.decode(enc, "124-456"))   // app aggiornata
        assertNull(StartMemory.decode(enc, "123-999"))   // Android aggiornato
        assertNull(StartMemory.decode("v1;123-456;x;2;3;4", stamp))
        assertNull(StartMemory.decode("", stamp))
        assertNull(StartMemory.decode(null, stamp))
    }

    @Test
    fun valoriAssurdiRestanoNeiLimiti() {
        val p = StartMemory.decode("v1;$stamp;99;40;-7;500", stamp)!!
        assertEquals(StartProfile(attempt = 31, bursts = 8, margin = -1, clean = 100), p)
    }

    @Test
    fun ilModoRiuscitoSiRicordaSoloSeLAvvioEPulito() {
        assertEquals(2, StartMemory.afterStart(StartProfile(), 2, 0).attempt)
        // la scheda è sparita durante l'avvio (H4n): il modo raggiunto non è affidabile
        assertEquals(-1, StartMemory.afterStart(StartProfile(), 6, 1).attempt)
        assertEquals(0, StartMemory.afterStart(StartProfile(attempt = 0), 6, 2).attempt)
    }

    @Test
    fun bufferEMargineSalgonoSubitoSeServono() {
        val p = StartMemory.afterSession(StartProfile(), out(bursts = 3, raises = 1, margin = 132, und = 1, secs = 5.0))
        assertEquals(3, p.bursts)
        assertEquals(132, p.margin)
        assertEquals(0, p.clean)
    }

    @Test
    fun conBufferFissoOLatenzaMinimaNonSiImparaIlBuffer() {
        assertEquals(0, StartMemory.afterSession(StartProfile(), out(auto = false, bursts = 4, raises = 1)).bursts)
        val m = StartMemory.afterSession(StartProfile(bursts = 3, margin = 100), out(minLat = true, bursts = 1, raises = 2, margin = 48, und = 3))
        assertEquals(3, m.bursts)   // in «Latenza minima» si riparte sempre dal minimo: la memoria normale non si tocca
        assertEquals(100, m.margin)
    }

    @Test
    fun dopoTreSessioniPuliteSiScendeDiUnGradino() {
        var p = StartProfile(attempt = 0, bursts = 4, margin = 200)
        repeat(2) { p = StartMemory.afterSession(p, out(bursts = 4, margin = 200)) }
        assertEquals(4, p.bursts)
        assertEquals(2, p.clean)
        p = StartMemory.afterSession(p, out(bursts = 4, margin = 200))
        assertEquals(3, p.bursts)
        assertEquals(150, p.margin)
        assertEquals(0, p.clean)
        // sessioni brevi non contano come pulite
        val q = StartMemory.afterSession(StartProfile(bursts = 4, clean = 2), out(bursts = 4, secs = 20.0))
        assertEquals(4, q.bursts)
        assertEquals(2, q.clean)
        // sotto 2 burst non si scende da soli
        var r = StartProfile(bursts = 2, clean = 2)
        r = StartMemory.afterSession(r, out(bursts = 2))
        assertEquals(2, r.bursts)
    }

    @Test
    fun unaSessioneConProblemiAzzeraIlConteggio() {
        val p = StartMemory.afterSession(StartProfile(bursts = 3, clean = 2), out(bursts = 4, raises = 1))
        assertEquals(4, p.bursts)
        assertEquals(0, p.clean)
    }
}
