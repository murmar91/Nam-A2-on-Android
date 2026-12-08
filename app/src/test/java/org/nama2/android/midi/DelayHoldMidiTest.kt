package org.nama2.android.midi

import org.nama2.android.rig.HoldKey
import org.nama2.android.rig.HoldMode
import org.nama2.android.rig.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Azione MIDI «Delay hold» (7z20): tasti momentanei con Auto / Momentaneo / Fisso, Program Change, levette, segue il valore. */
class DelayHoldMidiTest {
    private class Target : MidiTarget {
        var hold = false
        val log = ArrayList<String>()
        override fun toggleBlock(block: Int) { log += "toggle $block" }
        override fun setBlockOn(block: Int, on: Boolean) { log += "set $block $on" }
        override fun tapTempo() { log += "tap" }
        override fun setParamFraction(param: Int, fraction: Float) { log += "frac $param" }
        override fun stepPreset(delta: Int) { log += "step $delta" }
        override fun selectGlobalPreset(index: Int) { log += "preset $index" }
        override fun selectSlot(index: Int) { log += "slot $index" }
        override fun slotIsScene() = false
        override fun toggleTuner() { log += "tuner" }
        override fun delayHoldOn() = hold
        override fun setDelayHold(on: Boolean) { hold = on; log += "hold $on" }
    }

    private val cc = 20

    /** Impara un tasto momentaneo (127 alla pressione, 0 al rilascio) con il comportamento scelto. */
    private fun learned(mode: HoldMode): Pair<Target, MidiMapper> {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.DELAY_HOLD, -1, holdMode = mode)
        m.handle(MidiEvent.Control(0, cc, 127), 0)
        m.handle(MidiEvent.Control(0, cc, 0), 80)
        val map = m.mappings.single()
        assertEquals(SwitchMode.PRESS, map.mode)
        assertEquals(mode, map.holdMode)
        assertTrue(t.log.isEmpty()) // durante l'apprendimento non agisce
        return t to m
    }

    private fun MidiMapper.down(at: Long) = handle(MidiEvent.Control(0, 20, 127), at)
    private fun MidiMapper.up(at: Long) = handle(MidiEvent.Control(0, 20, 0), at)

    @Test fun autoToccoResta() {
        val (t, m) = learned(HoldMode.AUTO)
        m.down(1000); assertTrue(t.hold)          // alla pressione, senza attesa
        m.up(1150); assertTrue(t.hold)
        m.down(3000); assertFalse(t.hold)         // pressione con l'hold acceso: si spegne
        m.up(3100); assertFalse(t.hold)
        assertEquals(listOf("hold true", "hold false"), t.log)
    }

    @Test fun autoTenutoSiSpegneAlRilascio() {
        val (t, m) = learned(HoldMode.AUTO)
        m.down(1000); m.up(1000 + HoldKey.AUTO_THRESHOLD_MS)
        assertFalse(t.hold)
        assertEquals(listOf("hold true", "hold false"), t.log)
    }

    @Test fun momentaneo() {
        val (t, m) = learned(HoldMode.MOMENT)
        m.down(1000); assertTrue(t.hold)
        m.up(1100); assertFalse(t.hold)
    }

    @Test fun fissoComeIlRepeatDelTimeFactor() {
        val (t, m) = learned(HoldMode.LATCH)
        m.down(1000); m.up(4000); assertTrue(t.hold)
        m.down(5000); m.up(5100); assertFalse(t.hold)
    }

    @Test fun pressioneDoppiaDalBluetoothContaUnaVolta() {
        val (t, m) = learned(HoldMode.AUTO)
        m.down(1000); m.down(1030); m.up(1100); m.up(1110)
        assertTrue(t.hold)
        assertEquals(listOf("hold true"), t.log)
    }

    @Test fun programChangeAccendeESpegne() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.DELAY_HOLD, -1, holdMode = HoldMode.AUTO)
        m.handle(MidiEvent.Program(0, 4), 0)
        assertNull(m.learning)
        m.handle(MidiEvent.Program(0, 4), 1000); assertTrue(t.hold)
        m.handle(MidiEvent.Program(0, 4), 1020)                     // doppio: ignorato
        m.handle(MidiEvent.Program(0, 4), 2000); assertFalse(t.hold)
    }

    @Test fun levettaOgniMessaggioAccendeOSpegne() {
        val t = Target(); val m = MidiMapper(t)
        m.mappings += MidiMapping(MidiTrigger(TriggerKind.CC, cc, 0), MidiActionKind.DELAY_HOLD, mode = SwitchMode.EVERY)
        m.down(1000); assertTrue(t.hold)   // prima pressione della levetta: 127
        m.up(3000); assertFalse(t.hold)    // seconda pressione: 0
    }

    @Test fun segueIlValore() {
        val t = Target(); val m = MidiMapper(t)
        m.mappings += MidiMapping(MidiTrigger(TriggerKind.CC, cc, 0), MidiActionKind.DELAY_HOLD, mode = SwitchMode.FOLLOW)
        m.down(1000); assertTrue(t.hold)
        m.down(2000); assertTrue(t.hold)
        m.up(3000); assertFalse(t.hold)
        assertEquals(listOf("hold true", "hold false"), t.log)
    }

    @Test fun controllerScollegatoATastoPremuto() {
        val (t, m) = learned(HoldMode.MOMENT)
        m.down(1000); assertTrue(t.hold)
        m.releaseHeld(1200); assertFalse(t.hold)          // nessuno lo tiene più
        val (t2, m2) = learned(HoldMode.AUTO)
        m2.down(1000); m2.up(1100); m2.releaseHeld(9000) // in Auto fisso: resta acceso
        assertTrue(t2.hold)
    }

    @Test fun holdFinitoDaFuori() {
        val (t, m) = learned(HoldMode.MOMENT)
        m.down(1000)
        t.hold = false; m.resetHoldKeys()                // delay spento a mano mentre il tasto è giù
        m.up(1100)
        assertFalse(t.hold)
        assertEquals(listOf("hold true"), t.log)
    }

    @Suppress("UNCHECKED_CAST")
    private fun roundTrip(json: Map<String, Any?>): MidiMapping? =
        MidiMapping.fromJson(MiniJson.parse(MiniJson.write(json)) as Map<String, Any?>)

    @Test fun comportamentoSalvatoSoloPerLHold() {
        val map = MidiMapping(MidiTrigger(TriggerKind.CC, cc, 0), MidiActionKind.DELAY_HOLD, holdMode = HoldMode.LATCH)
        assertEquals(map, roundTrip(map.toJson()))
        val other = MidiMapping(MidiTrigger(TriggerKind.CC, cc, 0), MidiActionKind.TAP_TEMPO)
        assertFalse(other.toJson().containsKey("holdMode"))
        // file di prima (senza «holdMode»): Auto
        assertEquals(HoldMode.AUTO, roundTrip(map.toJson() - "holdMode")?.holdMode)
    }
}
