package org.nama2.android.pad

import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiEvent
import org.nama2.android.midi.MidiMapper
import org.nama2.android.midi.MidiTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

/**
 * Il footswitch FREEZE del Pad (DECISIONI 7z21): pressione, tenuta e doppio tocco seguono il modo del Pad, dal pulsante
 * sullo schermo e dal MIDI; le scale delle manopole sono quelle di dsp/Pad.h.
 */
class PadLogicTest {
    private class Fake(var mode: Int = PadMode.LATCH, var on: Boolean = false) : PadTarget {
        val log = ArrayList<String>()
        override fun padCommand(cmd: Int) { log += name(cmd) }
        override fun padIsOn() = on
        override fun setPadOn(on: Boolean) { this.on = on; log += if (on) "on" else "off" }
        override fun padMode() = mode
        private fun name(c: Int) = when (c) {
            PadCmd.LATCH -> "LATCH"; PadCmd.MOMENT -> "MOMENT"; PadCmd.RELEASE -> "RELEASE"; PadCmd.CLEAR -> "CLEAR"
            PadCmd.UNDO -> "UNDO"; PadCmd.HOLD_ON -> "HOLD_ON"; PadCmd.HOLD_OFF -> "HOLD_OFF"; else -> "?$c"
        }
    }

    @Test fun latchCongelaAOgniPressioneEIlDoppioToccoSvuotaESpegne() {
        val f = Fake(); val p = PadLogic(f)
        p.press(1000); p.release(1100)
        assertEquals(listOf("on", "LATCH"), f.log)
        p.press(3000); p.release(3080) // un altro strato
        assertEquals(listOf("on", "LATCH", "LATCH"), f.log)
        p.press(3300); p.release(3350) // secondo tocco entro 350 ms: svuota e spegne
        assertEquals(listOf("on", "LATCH", "LATCH", "CLEAR", "off"), f.log)
        assertFalse(f.on)
        p.press(3500) // un terzo tocco veloce riparte da capo
        assertEquals(listOf("on", "LATCH"), f.log.takeLast(2))
    }

    @Test fun latchIlPrimoDelDoppioToccoHaGiaCongelato() {
        val f = Fake(); val p = PadLogic(f)
        p.press(0); p.release(40); p.press(200); p.release(240)
        assertEquals(listOf("on", "LATCH", "CLEAR", "off"), f.log)
    }

    @Test fun momentTenutoCongelaIlRilascioSfumaESpegne() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        p.press(0)
        assertTrue(p.isPressed)
        assertEquals(listOf("on", "MOMENT"), f.log)
        p.release(2000)
        assertEquals(listOf("on", "MOMENT", "RELEASE", "off"), f.log)
        assertFalse(f.on); assertFalse(p.isPressed)
        p.release(2100) // rilascio doppio: niente
        assertEquals(4, f.log.size)
    }

    @Test fun momentSenzaRilascioFaComeIlLatch() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        p.press(0, hasRelease = false)
        assertFalse(p.isPressed)
        p.press(1000, hasRelease = false)
        p.press(1200, hasRelease = false) // doppio: svuota e spegne
        assertEquals(listOf("on", "LATCH", "LATCH", "CLEAR", "off"), f.log)
    }

    @Test fun autoAccendeTieneERiprende() {
        val f = Fake(PadMode.AUTO); val p = PadLogic(f)
        p.press(0); p.release(100) // a Pad spento accende: le note le riconosce da sé
        assertEquals(listOf("on"), f.log)
        p.press(2000); p.release(5000) // tenuto: niente note nuove, il congelato resta
        assertEquals(listOf("on", "HOLD_ON", "HOLD_OFF"), f.log)
        p.press(6000); p.release(6050); p.press(6200) // doppio tocco: svuota e spegne
        assertEquals(listOf("on", "HOLD_ON", "HOLD_OFF", "HOLD_ON", "HOLD_OFF", "CLEAR", "off"), f.log)
        assertFalse(f.on)
        p.release(6300) // il rilascio del secondo tocco non riaccende la tenuta
        assertEquals(7, f.log.size)
    }

    @Test fun autoSenzaRilascioNonPuoTenere() {
        val f = Fake(PadMode.AUTO, on = true); val p = PadLogic(f)
        p.press(0, hasRelease = false)
        assertEquals(emptyList<String>(), f.log)
        p.press(200, hasRelease = false)
        assertEquals(listOf("CLEAR", "off"), f.log)
    }

    @Test fun unaPressioneSenzaIlRilascioDiPrimaLoChiude() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        p.press(0)
        p.press(1000)
        assertEquals(listOf("on", "MOMENT", "RELEASE", "off", "on", "MOMENT"), f.log)
    }

    @Test fun ilModoCambiatoATastoGiuNonConfondeIlRilascio() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        p.press(0)
        f.mode = PadMode.LATCH // un preset caricato col tasto giù
        p.release(500)
        assertEquals(listOf("on", "MOMENT", "RELEASE", "off"), f.log)
    }

    @Test fun releaseAllSvuotaETogliUltimo() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        p.press(0); p.releaseAll(100); p.releaseAll(200)
        assertEquals(listOf("on", "MOMENT", "RELEASE", "off"), f.log)
        f.log.clear()
        p.undo(); p.clear()
        assertEquals(listOf("UNDO", "CLEAR"), f.log)
    }

    @Test fun svuotaDuranteLaTenutaNonLasciaUnHoldOffDopo() {
        val f = Fake(PadMode.AUTO, on = true); val p = PadLogic(f)
        p.press(0); p.clear(); p.release(1000)
        assertEquals(listOf("HOLD_ON", "CLEAR"), f.log) // nel motore CLEAR toglie anche la tenuta
    }

    @Test fun spentoAManoSvuotaEDimenticaIlTasto() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        p.press(0)
        f.on = false; p.onManualSwitch(false) // interruttore della pagina o riquadro della Board
        p.release(500)
        p.onManualSwitch(true) // acceso a mano: nessun comando
        assertEquals(listOf("on", "MOMENT", "CLEAR"), f.log)
    }

    @Test fun scaleDelleManopoleComeNelMotore() {
        assertEquals(0f, PadMath.latchLayerGain(0f), 0f) // Strati al minimo: sostituisce
        assertEquals(-6.02f, 20f * log10(PadMath.latchLayerGain(0.5f)), 0.01f)
        assertEquals(1f, PadMath.latchLayerGain(1f), 0f)
        assertEquals(0.005f, PadMath.momentAttackSec(0f), 1e-6f)
        assertEquals(2f, PadMath.momentAttackSec(1f), 1e-4f)
        assertEquals(0.05f, PadMath.momentReleaseSec(0f), 1e-6f)
        assertEquals(8f, PadMath.momentReleaseSec(1f), 1e-4f)
        assertEquals(0.15f, PadMath.autoT60Sec(0f), 1e-6f)
        assertEquals(-1f, PadMath.autoT60Sec(1f), 0f) // infinito
        assertTrue(PadMath.autoT60Sec(0.99f) > 15f)
        assertEquals(0.005f, PadMath.autoAttackSec(0f), 1e-6f)
        assertEquals(3f, PadMath.autoAttackSec(1f), 1e-4f)
        assertEquals(0f, PadMath.glissSec(0f), 0f)
        assertEquals(0.03f, PadMath.glissSec(0.05f), 1e-6f)
        assertEquals(4f, PadMath.glissSec(1f), 1e-6f)
        assertEquals(-12f, PadMath.sensThresholdDb(0f), 1e-4f)
        assertEquals(-30f, PadMath.sensThresholdDb(0.5f), 1e-4f)
        assertEquals(-48f, PadMath.sensThresholdDb(1f), 1e-4f)
        assertEquals(0f, PadMath.memorySec(0f), 0f)
        assertEquals(2f, PadMath.memorySec(1f), 1e-6f)
        assertEquals(0f, PadMath.toneSlopeDbOct(0.5f), 0f)
        assertEquals(-6f, PadMath.toneSlopeDbOct(0f), 1e-6f)
        assertEquals(2f, PadMath.toneSlopeDbOct(1f), 1e-6f)
    }

    /** Il MIDI passa per la stessa logica: un Program Change in Moment fa come il Latch, il PC doppio svuota e spegne. */
    @Test fun dalMidiComeDalPulsante() {
        val f = Fake(PadMode.MOMENT); val p = PadLogic(f)
        val m = MidiMapper(object : MidiTarget {
            override fun toggleBlock(block: Int) {}
            override fun setBlockOn(block: Int, on: Boolean) {}
            override fun tapTempo() {}
            override fun setParamFraction(param: Int, fraction: Float) {}
            override fun stepPreset(delta: Int) {}
            override fun selectGlobalPreset(index: Int) {}
            override fun toggleTuner() {}
            override fun padPress(nowMs: Long, hasRelease: Boolean) = p.press(nowMs, hasRelease)
            override fun padRelease(nowMs: Long) = p.release(nowMs)
        })
        m.startLearn(MidiActionKind.PAD_FREEZE, -1); m.handle(MidiEvent.Program(0, 3), 0)
        m.startLearn(MidiActionKind.PAD_FREEZE, -1); m.handle(MidiEvent.Note(0, 60, 100), 10); m.handle(MidiEvent.Note(0, 60, 0), 60)
        assertEquals(2, m.mappings.size)
        m.handle(MidiEvent.Program(0, 3), 1000)
        assertEquals(listOf("on", "LATCH"), f.log)
        m.handle(MidiEvent.Program(0, 3), 1200)
        assertEquals(listOf("on", "LATCH", "CLEAR", "off"), f.log)
        // la nota ha il rilascio: Moment vero
        f.log.clear()
        m.handle(MidiEvent.Note(0, 60, 100), 3000); m.handle(MidiEvent.Note(0, 60, 0), 4000)
        assertEquals(listOf("on", "MOMENT", "RELEASE", "off"), f.log)
        // controller scollegato col tasto giù: il Moment non resta congelato
        f.log.clear()
        m.handle(MidiEvent.Note(0, 60, 100), 5000); m.releaseAll(5500)
        assertEquals(listOf("on", "MOMENT", "RELEASE", "off"), f.log)
    }
}
