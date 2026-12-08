package org.nama2.android.rig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hold del delay (7z20): regole del tasto (Auto, Momentaneo, Fisso) e parametri del Delay in attesa del rilascio. */
class DelayHoldTest {
    /** Applica press/release a uno stato condiviso, come fa l'app. */
    private class Sim(val mode: HoldMode) {
        var on = false
        val key = HoldKey()
        fun press(t: Long) { on = key.press(mode, on, t) }
        fun release(t: Long) { on = key.release(mode, on, t) }
    }

    @Test fun autoToccoBreveRestaAcceso() {
        val s = Sim(HoldMode.AUTO)
        s.press(0); assertTrue(s.on)          // parte alla pressione, senza aspettare
        s.release(200); assertTrue(s.on)      // rilasciato prima di 0,5 s: resta acceso
        s.press(3000); assertFalse(s.on)      // la pressione successiva lo spegne subito
        s.release(3100); assertFalse(s.on)    // e il suo rilascio non fa niente
    }

    @Test fun autoTenutoValeFinchePremi() {
        val s = Sim(HoldMode.AUTO)
        s.press(0); assertTrue(s.on)
        s.release(HoldKey.AUTO_THRESHOLD_MS); assertFalse(s.on) // tenuto fino alla soglia: si spegne al rilascio
        s.press(2000); s.release(4500); assertFalse(s.on)
    }

    @Test fun momentaneoAccesoSoloFinchePremi() {
        val s = Sim(HoldMode.MOMENT)
        s.press(0); assertTrue(s.on)
        s.release(100); assertFalse(s.on)     // anche un tocco breve
        s.press(1000); s.release(5000); assertFalse(s.on)
    }

    @Test fun fissoComeIlTimeFactor() {
        val s = Sim(HoldMode.LATCH)
        s.press(0); assertTrue(s.on)
        s.release(5000); assertTrue(s.on)     // il rilascio non conta, anche dopo molto
        s.press(6000); assertFalse(s.on)
        s.release(6100); assertFalse(s.on)
    }

    @Test fun rilascioRipetutoNonFaNiente() {
        val s = Sim(HoldMode.AUTO)
        s.press(0); s.release(100); assertTrue(s.on)
        s.release(900); assertTrue(s.on)      // un rilascio doppio dal Bluetooth arrivato dopo la soglia
    }

    @Test fun resetDimenticaLaPressioneInCorso() {
        val s = Sim(HoldMode.MOMENT)
        s.press(0); assertTrue(s.key.held)
        s.on = false; s.key.reset()           // l'hold è finito da fuori (delay spento a mano)
        assertFalse(s.key.held)
        s.release(100); assertFalse(s.on)
    }

    @Test fun dueTastiSiAlternano() {
        // pulsante a schermo in Auto e tasto MIDI in Fisso sullo stesso hold
        var on = false
        val screen = HoldKey(); val midi = HoldKey()
        on = screen.press(HoldMode.AUTO, on, 0); on = screen.release(HoldMode.AUTO, on, 100)
        assertTrue(on)
        on = midi.press(HoldMode.LATCH, on, 1000); on = midi.release(HoldMode.LATCH, on, 1100)
        assertFalse(on)
    }

    @Test fun modiNelloStessoOrdineDelTasto() {
        assertEquals(HoldMode.MOMENT, HoldMode.AUTO.next())
        assertEquals(HoldMode.LATCH, HoldMode.MOMENT.next())
        assertEquals(HoldMode.AUTO, HoldMode.LATCH.next())
        assertEquals(HoldMode.LATCH, HoldMode.of("latch"))
        assertEquals(null, HoldMode.of("x"))
    }

    @Test fun parametriInAttesaDelRilascio() {
        val d = DelayParamDeferral(setOf(10, 11, 12))
        assertTrue(d.covers(11)); assertFalse(d.covers(13))
        d.hold(10, 0.5f); d.hold(11, 1f); d.hold(10, 0.7f) // l'ultimo valore vince, l'ordine resta quello d'arrivo
        d.forget(11)                                         // toccato a mano: vale subito
        assertFalse(d.isEmpty)
        assertEquals(listOf(10 to 0.7f), d.drain())
        assertTrue(d.isEmpty)
        assertEquals(emptyList<Pair<Int, Float>>(), d.drain())
    }
}
