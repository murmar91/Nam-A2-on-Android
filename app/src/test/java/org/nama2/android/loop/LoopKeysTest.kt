package org.nama2.android.loop

import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiEvent
import org.nama2.android.midi.MidiMapper
import org.nama2.android.midi.MidiTarget
import org.nama2.android.midi.MidiTrigger
import org.nama2.android.midi.PedalKey
import org.nama2.android.midi.SwitchMode
import org.nama2.android.midi.TriggerKind
import org.nama2.android.rec.Sessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tasti della loop station (DECISIONI §7z43): LOOP (apre, stop, cancella, esci) e REC/PLAY (subito alla pressione, tenuto =
 * annulla), con i tasti momentanei e con quelli senza rilascio; il loro passaggio dal MIDI; il loop salvato come sessione.
 */
class LoopKeysTest {
    private val A = LoopAct.OPEN
    private fun keys() = LoopKeys().apply { holdMs = 500L }

    @Test fun aPaginaChiusaLoopApreESoloQuello() {
        val k = keys()
        assertEquals(listOf(A), k.loopPress(1000, hasRelease = true, open = false, keepPlaying = false, idle = true))
        assertNull(k.nextTickAt()) // la tenuta della pressione che apre non fa uscire
        assertEquals(emptyList<LoopAct>(), k.tick(3000))
        assertEquals(emptyList<LoopAct>(), k.loopRelease(3000))
    }

    @Test fun uscitaCheFermaStopAllaPressioneTenutoEsce() {
        val k = keys()
        assertEquals(listOf(LoopAct.STOP), k.loopPress(1000, true, open = true, keepPlaying = false, idle = false))
        assertEquals(1500L, k.nextTickAt())
        assertEquals(emptyList<LoopAct>(), k.tick(1400))
        assertEquals(listOf(LoopAct.EXIT), k.tick(1500))
        assertEquals(emptyList<LoopAct>(), k.loopRelease(1900))
        // la tenuta non è il primo tocco di un doppio
        assertEquals(listOf(LoopAct.STOP), k.loopPress(2000, true, open = true, keepPlaying = false, idle = true))
    }

    @Test fun uscitaCheLasciaSuonareStopAlRilascioTenutoEsceSenzaFermare() {
        val k = keys()
        assertEquals(emptyList<LoopAct>(), k.loopPress(1000, true, open = true, keepPlaying = true, idle = false))
        assertEquals(listOf(LoopAct.STOP), k.loopRelease(1120))
        val k2 = keys()
        assertEquals(emptyList<LoopAct>(), k2.loopPress(1000, true, open = true, keepPlaying = true, idle = false))
        assertEquals(listOf(LoopAct.EXIT), k2.tick(1510))
        assertEquals(emptyList<LoopAct>(), k2.loopRelease(1700)) // niente stop: il loop continua
    }

    @Test fun doppioToccoCancella() {
        val k = keys()
        assertEquals(listOf(LoopAct.STOP), k.loopPress(1000, true, open = true, keepPlaying = false, idle = false))
        k.loopRelease(1080)
        assertEquals(listOf(LoopAct.CLEAR), k.loopPress(1300, true, open = true, keepPlaying = false, idle = true))
        assertNull(k.nextTickAt()) // il secondo tocco tenuto non esce
        assertEquals(emptyList<LoopAct>(), k.loopRelease(2500))
        // un terzo tocco veloce riparte da capo
        assertEquals(listOf(LoopAct.STOP), k.loopPress(2600, true, open = true, keepPlaying = false, idle = true))
        // con «lascia suonare»: il primo ferma al rilascio, il secondo cancella alla pressione
        val q = keys()
        q.loopPress(1000, true, open = true, keepPlaying = true, idle = false)
        assertEquals(listOf(LoopAct.STOP), q.loopRelease(1090))
        assertEquals(listOf(LoopAct.CLEAR), q.loopPress(1350, true, open = true, keepPlaying = true, idle = true))
        // troppo tardi per il doppio
        val r = keys()
        r.loopPress(1000, true, open = true, keepPlaying = false, idle = false); r.loopRelease(1080)
        assertEquals(listOf(LoopAct.STOP), r.loopPress(1000 + LoopKeys.DOUBLE_TAP_MS + 1, true, open = true, keepPlaying = false, idle = true))
    }

    @Test fun tastoSenzaRilascioStopEAFermoEsceSeNonArrivaIlSecondo() {
        val k = keys()
        assertEquals(listOf(LoopAct.STOP), k.loopPress(1000, hasRelease = false, open = true, keepPlaying = false, idle = false))
        assertNull(k.nextTickAt())
        // a loop fermo: si aspetta il doppio tocco, poi esce
        assertEquals(emptyList<LoopAct>(), k.loopPress(3000, false, open = true, keepPlaying = false, idle = true))
        assertEquals(3000L + LoopKeys.DOUBLE_TAP_MS, k.nextTickAt())
        assertEquals(listOf(LoopAct.EXIT), k.tick(3000 + LoopKeys.DOUBLE_TAP_MS))
        // a loop fermo, doppio tocco: cancella e non esce
        val q = keys()
        q.loopPress(1000, false, open = true, keepPlaying = false, idle = true)
        assertEquals(listOf(LoopAct.CLEAR), q.loopPress(1200, false, open = true, keepPlaying = false, idle = true))
        assertEquals(emptyList<LoopAct>(), q.tick(5000))
    }

    @Test fun recPlaySubitoTenutoAnnulla() {
        val k = keys()
        assertEquals(listOf(LoopAct.REC_PLAY), k.recPress(1000, hasRelease = true, undoHold = true))
        assertEquals(1000L + LoopKeys.UNDO_HOLD_MIN_MS, k.nextTickAt()) // almeno un secondo, anche con la lunga a 500 ms
        assertEquals(emptyList<LoopAct>(), k.tick(1600))
        assertEquals(listOf(LoopAct.UNDO_HOLD), k.tick(2000))
        assertEquals(emptyList<LoopAct>(), k.tick(4000))
        k.recRelease(4100)
        // rilasciato prima: niente
        assertEquals(listOf(LoopAct.REC_PLAY), k.recPress(5000, true, undoHold = true))
        k.recRelease(5200)
        assertEquals(emptyList<LoopAct>(), k.tick(7000))
        // tenuta spenta nelle impostazioni, o tasto senza rilascio: mai annulla
        assertEquals(listOf(LoopAct.REC_PLAY), k.recPress(8000, true, undoHold = false))
        assertNull(k.nextTickAt())
        assertEquals(listOf(LoopAct.REC_PLAY), k.recPress(9000, false, undoHold = true))
        assertNull(k.nextTickAt())
    }

    // ---------------------------------------------------------------- dal MIDI

    private class Target : MidiTarget {
        val log = ArrayList<String>()
        override fun toggleBlock(block: Int) {}
        override fun setBlockOn(block: Int, on: Boolean) {}
        override fun tapTempo() {}
        override fun setParamFraction(param: Int, fraction: Float) {}
        override fun stepPreset(delta: Int) { log += "preset $delta" }
        override fun selectGlobalPreset(index: Int) { log += "global $index" }
        override fun toggleTuner() {}
        override fun loopKeyPress(nowMs: Long, hasRelease: Boolean) { log += "loop down $hasRelease" }
        override fun loopKeyRelease(nowMs: Long) { log += "loop up" }
        override fun loopOnePress(nowMs: Long, hasRelease: Boolean) { log += "one down $hasRelease" }
        override fun loopOneRelease(nowMs: Long) { log += "one up" }
    }

    @Test fun ilTastoLoopDalMidi() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.LOOP_STATION, -1)
        m.handle(MidiEvent.Control(0, 20, 127), 0); m.handle(MidiEvent.Control(0, 20, 0), 80)
        assertEquals(1, m.mappings.size)
        assertTrue(m.mappings.all { it.mode == SwitchMode.PRESS && !it.hold })
        assertTrue(t.log.isEmpty()) // durante l'apprendimento non agisce
        m.handle(MidiEvent.Control(0, 20, 127), 1000)
        m.handle(MidiEvent.Control(0, 20, 127), 1020) // doppione Bluetooth
        m.handle(MidiEvent.Control(0, 20, 0), 1100)
        assertEquals(listOf("loop down true", "loop up"), t.log)
        // controller scollegato con LOOP giù: vale come rilasciato
        m.handle(MidiEvent.Control(0, 20, 127), 3000)
        m.releaseAll(3100)
        assertEquals(listOf("loop down true", "loop up"), t.log.takeLast(2))
        // Program Change: ogni messaggio è una pressione senza rilascio (e non sceglie anche il preset)
        m.startLearn(MidiActionKind.LOOP_STATION, -1)
        m.handle(MidiEvent.Program(0, 5), 4000)
        m.tick(5000)
        m.handle(MidiEvent.Program(0, 5), 6000)
        assertEquals("loop down false", t.log.last())
        assertTrue(t.log.none { it.startsWith("global") })
    }

    @Test fun ilLooperA1SwitchDalMidi() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.LOOP_ONE, -1)
        m.handle(MidiEvent.Control(0, 23, 127), 0); m.handle(MidiEvent.Control(0, 23, 0), 80)
        assertEquals(1, m.mappings.size)
        assertTrue(m.mappings.all { it.mode == SwitchMode.PRESS && !it.hold })
        assertTrue(t.log.isEmpty())
        m.handle(MidiEvent.Control(0, 23, 127), 1000)
        m.handle(MidiEvent.Control(0, 23, 127), 1020) // doppione Bluetooth
        m.handle(MidiEvent.Control(0, 23, 0), 1100)
        assertEquals(listOf("one down true", "one up"), t.log)
        m.handle(MidiEvent.Control(0, 23, 127), 3000)
        m.releaseAll(3100) // controller scollegato col tasto giù
        assertEquals(listOf("one down true", "one up"), t.log.takeLast(2))
    }

    // ---------------------------------------------------------------- STOP e looper a 1 switch (§7z47)

    @Test fun stopFermaSubitoTenutoCancella() {
        val k = keys()
        assertEquals(listOf(LoopAct.STOP), k.stopPress(1000, hasRelease = true))
        assertEquals(2000L, k.nextTickAt()) // almeno un secondo
        assertEquals(emptyList<LoopAct>(), k.tick(1900))
        assertEquals(listOf(LoopAct.CLEAR), k.tick(2000))
        assertEquals(emptyList<LoopAct>(), k.tick(2500))
        assertEquals(emptyList<LoopAct>(), k.stopRelease(2600))
        // tocco breve: solo stop
        assertEquals(listOf(LoopAct.STOP), k.stopPress(3000, true))
        assertEquals(emptyList<LoopAct>(), k.stopRelease(3200))
        assertNull(k.nextTickAt())
        // senza rilascio: solo stop
        assertEquals(listOf(LoopAct.STOP), k.stopPress(4000, false))
        assertNull(k.nextTickAt())
    }

    private fun one() = OneSwitchKeys().apply { holdMs = 1000L }

    @Test fun unoSwitchToccoRecPlayOverdub() {
        val k = one()
        assertEquals(listOf(LoopAct.REC_PLAY), k.press(1000, true, LoopStation.EMPTY, undoHold = true))
        k.release(1100)
        assertEquals(listOf(LoopAct.REC_PLAY), k.press(5000, true, LoopStation.REC, true)) // chiude il giro
        k.release(5100)
        assertEquals(listOf(LoopAct.REC_PLAY), k.press(9000, true, LoopStation.PLAY, true)) // overdub
        k.release(9100)
        assertNull(k.nextTickAt())
        // oltre i 400 ms fra le pressioni sono due tocchi
        assertEquals(listOf(LoopAct.REC_PLAY), k.press(9500, true, LoopStation.PLAY, true))
    }

    @Test fun unoSwitchDoppioToccoStop() {
        // overdub aperto dal primo tocco: si scarta e si ferma
        val k = one()
        k.press(1000, true, LoopStation.PLAY, true); k.release(1080)
        assertEquals(listOf(LoopAct.STOP_DISCARD), k.press(1300, true, LoopStation.PLAY, true))
        k.release(1380)
        // il tocco dopo è di nuovo un primo tocco: dal fermo suona
        assertEquals(listOf(LoopAct.REC_PLAY), k.press(1600, true, LoopStation.STOPPED, true))
        // primo giro (o conteggio) appena partito e doppio tocco: si cancella, non resta niente
        val f = one()
        f.press(1000, true, LoopStation.EMPTY, true); f.release(1050)
        assertEquals(listOf(LoopAct.CLEAR), f.press(1250, true, LoopStation.REC, true))
        val c = one()
        c.press(1000, true, LoopStation.COUNT_IN, true); c.release(1050) // il tocco annulla il conteggio
        assertEquals(listOf(LoopAct.CLEAR), c.press(1200, true, LoopStation.EMPTY, true))
        // fine del primo giro e doppio tocco: il giro resta, fermo
        val e = one()
        e.press(1000, true, LoopStation.REC, true); e.release(1050)
        assertEquals(listOf(LoopAct.STOP_DISCARD), e.press(1300, true, LoopStation.PLAY, true))
        // senza rilascio (Program Change): tocco e doppio tocco, niente tenute
        val p = one()
        assertEquals(listOf(LoopAct.REC_PLAY), p.press(1000, false, LoopStation.STOPPED, true))
        assertNull(p.nextTickAt())
        assertEquals(listOf(LoopAct.STOP_DISCARD), p.press(1300, false, LoopStation.PLAY, true))
        assertNull(p.nextTickAt())
    }

    @Test fun unoSwitchTenute() {
        // dopo un tocco che apre un overdub: cancella l'ultimo overdub, una volta sola
        val k = one()
        k.press(1000, true, LoopStation.PLAY, undoHold = true)
        assertEquals(2000L, k.nextTickAt())
        assertEquals(emptyList<LoopAct>(), k.tick(1990))
        assertEquals(listOf(LoopAct.UNDO_HOLD), k.tick(2000))
        assertEquals(emptyList<LoopAct>(), k.tick(3000))
        k.release(3200)
        // senza la tenuta che annulla: niente
        val n = one()
        n.press(1000, true, LoopStation.PLAY, undoHold = false)
        assertNull(n.nextTickAt())
        // a loop fermo: il tocco lo fa ripartire, la tenuta lo cancella
        val s = one()
        assertEquals(listOf(LoopAct.REC_PLAY), s.press(1000, true, LoopStation.STOPPED, true))
        assertEquals(listOf(LoopAct.CLEAR), s.tick(2000))
        // durante il primo giro la tenuta non fa niente
        val r = one()
        r.press(1000, true, LoopStation.EMPTY, true)
        assertNull(r.nextTickAt())
        // doppio tocco e tenuto: ferma e cancella
        val d = one()
        d.press(1000, true, LoopStation.PLAY, true); d.release(1050)
        assertEquals(listOf(LoopAct.STOP_DISCARD), d.press(1200, true, LoopStation.PLAY, true))
        assertEquals(listOf(LoopAct.CLEAR), d.tick(2200))
        // rilasciato prima: niente
        val q = one()
        q.press(1000, true, LoopStation.STOPPED, true)
        q.release(1500)
        assertNull(q.nextTickAt())
        assertEquals(emptyList<LoopAct>(), q.tick(2500))
    }

    // ---------------------------------------------------------------- switch di REC/PLAY

    private fun cc(n: Int, ch: Int = 0) = MidiTrigger(TriggerKind.CC, n, ch)
    private val pedal = listOf(PedalKey(cc(20), true), PedalKey(cc(21), true), PedalKey(cc(22), true), PedalKey(MidiTrigger(TriggerKind.PROGRAM, 3, 0), false))

    @Test fun switchPredefinitoIlPrimoOIlSecondoSeIlPrimoELoop() {
        // nessun tasto LOOP sulla pedaliera: il primo
        assertEquals(pedal[0], LoopSwitches.recSwitch(null, pedal, emptyList()))
        // il primo è LOOP: il secondo (anche se LOOP è stato imparato su «tutti i canali»)
        assertEquals(pedal[1], LoopSwitches.recSwitch(null, pedal, listOf(cc(20, -1))))
        // LOOP su un altro tasto: resta il primo
        assertEquals(pedal[0], LoopSwitches.recSwitch(null, pedal, listOf(cc(22))))
        // scelto a mano: quello, ma mai il tasto LOOP
        assertEquals(pedal[2], LoopSwitches.recSwitch(PedalKey(cc(22), true), pedal, listOf(cc(20))))
        assertEquals(pedal[1], LoopSwitches.recSwitch(PedalKey(cc(20), true), pedal, listOf(cc(20))))
        // imparato fuori dalla pedaliera: vale lo stesso
        val learned = PedalKey(cc(64, 3), false)
        assertEquals(learned, LoopSwitches.recSwitch(learned, pedal, emptyList()))
        // scelto sulla pedaliera: il rilascio lo dice la pedaliera
        assertEquals(pedal[1], LoopSwitches.recSwitch(PedalKey(cc(21), false), pedal, emptyList()))
        // pedaliera non configurata e niente scelto: nessuno switch
        assertNull(LoopSwitches.recSwitch(null, emptyList(), listOf(cc(20))))
    }

    @Test fun switchDiStop() {
        val loop = listOf(cc(20))
        // predefinito: il primo tasto libero (né LOOP né REC/PLAY)
        val rec = LoopSwitches.recSwitch(null, pedal, loop)
        assertEquals(pedal[1], rec)
        assertEquals(pedal[2], LoopSwitches.stopSwitch(null, false, pedal, loop, rec))
        // nessuno
        assertNull(LoopSwitches.stopSwitch(null, true, pedal, loop, rec))
        // scelto a mano: quello, ma mai LOOP né REC/PLAY (torna il predefinito)
        assertEquals(pedal[3], LoopSwitches.stopSwitch(pedal[3], false, pedal, loop, rec))
        assertEquals(pedal[2], LoopSwitches.stopSwitch(pedal[1], false, pedal, loop, rec))
        assertEquals(pedal[2], LoopSwitches.stopSwitch(pedal[0], false, pedal, loop, rec))
        // due soli tasti, LOOP e REC/PLAY: nessuno
        val two = pedal.take(2)
        assertNull(LoopSwitches.stopSwitch(null, false, two, loop, LoopSwitches.recSwitch(null, two, loop)))
        // il REC/PLAY predefinito lascia stare lo STOP scelto
        assertEquals(pedal[1], LoopSwitches.recSwitch(null, pedal, emptyList(), stopChosen = pedal[0]))
        assertEquals(pedal[2], LoopSwitches.recSwitch(null, pedal, loop, stopChosen = pedal[1]))
        // il tasto del looper a 1 switch è riservato come LOOP
        assertEquals(pedal[3], LoopSwitches.stopSwitch(null, false, pedal, loop + cc(22), rec))
    }

    @Test fun messaggiDelloSwitch() {
        val r = LoopSwitchRouter()
        val k = pedal[1]
        assertNull(r.route(MidiEvent.Control(0, 20, 127), k, 0)) // un altro tasto: fa la sua funzione
        assertNull(r.route(MidiEvent.Control(1, 21, 127), k, 0)) // stesso numero, altro canale
        assertEquals(LoopSwitchRouter.Out.Ignored, r.route(MidiEvent.Control(0, 21, 0), k, 10)) // rilascio senza pressione
        assertEquals(LoopSwitchRouter.Out.Press(true), r.route(MidiEvent.Control(0, 21, 127), k, 100))
        assertEquals(LoopSwitchRouter.Out.Ignored, r.route(MidiEvent.Control(0, 21, 127), k, 120)) // doppione
        assertEquals(LoopSwitchRouter.Out.Release, r.route(MidiEvent.Control(0, 21, 0), k, 1300))
        assertEquals(LoopSwitchRouter.Out.Press(true), r.route(MidiEvent.Control(0, 21, 127), k, 1500))
        r.reset()
        assertEquals(LoopSwitchRouter.Out.Ignored, r.route(MidiEvent.Control(0, 21, 0), k, 1600)) // dopo la chiusura: niente rilascio in sospeso
        // levetta o Program Change: ogni messaggio è una pressione, senza tenuta
        val pc = pedal[3]
        assertEquals(LoopSwitchRouter.Out.Press(false), r.route(MidiEvent.Program(0, 3), pc, 2000))
        assertEquals(LoopSwitchRouter.Out.Ignored, r.route(MidiEvent.Program(0, 3), pc, 2030))
        assertEquals(LoopSwitchRouter.Out.Press(false), r.route(MidiEvent.Program(0, 3), pc, 2500))
        val toggle = PedalKey(cc(30), false)
        assertEquals(LoopSwitchRouter.Out.Press(false), r.route(MidiEvent.Control(0, 30, 127), toggle, 3000))
        assertEquals(LoopSwitchRouter.Out.Press(false), r.route(MidiEvent.Control(0, 30, 0), toggle, 4000))
    }

    // ---------------------------------------------------------------- salvato come sessione

    @Test fun loopComeSessione() {
        val s = Sessions.loopSession(1_700_000_000_000L, "Loop 15 dic", "Loop", 192_000L, 48_000, 120.0, 4)
        assertEquals("s1700000000000", s.id)
        assertEquals(listOf(Sessions.LOOP_FILE), s.takes.map { it.wet })
        assertNull(s.takes.single().di)
        assertEquals(0L, s.takes.single().latency)
        assertEquals(0L to 192_000L, s.loopA to s.loopB)
        assertTrue(s.loopOn)
        assertNotNull(s.grid)
        val g = s.grid!!
        assertTrue(g.metronome)
        assertEquals(4, g.meter)
        assertEquals(0, g.downbeat)
        assertEquals(0.0, g.beats.first(), 1e-9)
        assertEquals(0.5, g.beats[1], 1e-9)
        assertTrue(g.beats.size >= 8)
        // libero: niente battiti
        assertNull(Sessions.loopSession(1L, "x", "Loop", 50_000L, 48_000, 0.0, 4).grid)
        // si rilegge dal json come le altre sessioni
        val back = Sessions.fromJson(Sessions.toJson(s))
        assertEquals(s, back)
    }
}
