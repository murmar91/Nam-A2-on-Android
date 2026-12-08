package org.nama2.android.midi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Program Change come tasti (pedaliere che mandano solo PC, come la M-Vave Chocolate nel modo di fabbrica), esito dei
 * messaggi e pressione lunga (tasti momentanei a CC, come la Chocolate nel modo a CC: A–D = CC 20–23, 127/0).
 * Apprendimento e azioni di CC e note sono anche in RigLogicTest.
 */
class MidiMapperTest {
    private class Target(var scene: Boolean = false) : MidiTarget {
        val log = ArrayList<String>()
        override fun toggleBlock(block: Int) { log += "toggle $block" }
        override fun setBlockOn(block: Int, on: Boolean) { log += "set $block $on" }
        override fun tapTempo() { log += "tap" }
        override fun setParamFraction(param: Int, fraction: Float) { log += "frac $param" }
        override fun stepPreset(delta: Int) { log += "step $delta" }
        override fun selectGlobalPreset(index: Int) { log += "preset $index" }
        override fun selectSlot(index: Int) { log += if (scene) "scene $index" else "preset $index" }
        override fun slotIsScene() = scene
        override fun selectMappedSlot(index: Int) { log += "mapped $index" }
        override fun toggleTuner() { log += "tuner" }
        override fun padPress(nowMs: Long, hasRelease: Boolean) { log += "pad press $hasRelease" }
        override fun padRelease(nowMs: Long) { log += "pad release" }
        override fun padClear() { log += "pad clear" }
        override fun padUndo() { log += "pad undo" }
        override fun setRotaryFast(fast: Boolean) { log += "fast $fast" }
        override fun stepScene(delta: Int) { log += "scene step $delta" }
    }

    private fun cc(n: Int, v: Int) = MidiEvent.Control(0, n, v)

    /** Tasto momentaneo: pressione a [at], rilascio dopo [ms]. */
    private fun MidiMapper.tap(n: Int, at: Long, ms: Long = 100) {
        handle(cc(n, 127), at); handle(cc(n, 0), at + ms)
    }

    /** Assegnazione appresa con un tocco del tasto (breve o lunga). */
    private fun MidiMapper.learn(action: MidiActionKind, target: Int, n: Int, at: Long, hold: Boolean = false) {
        startLearn(action, target, hold); tap(n, at)
    }

    private val drive = 3

    @Test fun programChangeSiImparaSubito() {
        val t = Target(); val m = MidiMapper(t)
        var learned: MidiMapping? = null
        m.onLearned = { learned = it }
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive)
        assertEquals(MidiOutcome.Learn, m.handle(MidiEvent.Program(0, 2), 0))
        assertNull(m.learning) // nessuna attesa del rilascio: il Program Change non ne ha
        val map = m.mappings.single()
        assertEquals(MidiTrigger(TriggerKind.PROGRAM, 2, 0), map.trigger)
        assertEquals(SwitchMode.EVERY, map.mode)
        assertEquals(map, learned)
        assertTrue(map.trigger.label().startsWith("PC 3")) // contati da 1, come «Program Change 3»
        assertTrue(t.log.isEmpty()) // durante l'apprendimento il PC non sceglie il preset
    }

    /** Pedaliera che a ogni pressione manda «CC n = 0» e nient'altro (Chocolate a CC del 3/12: A–D = CC 0–3, sempre 0). */
    @Test fun tastoCheMandaSempreZeroSiImpara() {
        val t = Target(); val m = MidiMapper(t)
        var learned: MidiMapping? = null
        m.onLearned = { learned = it }
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive)
        assertEquals(MidiOutcome.Learn, m.handle(cc(0, 0), 0))
        assertEquals(MidiTrigger(TriggerKind.CC, 0, 0), m.pendingTrigger)
        assertTrue(m.pendingLow) // niente da rilasciare: «un attimo…», non «rilascia il tasto»
        m.tick(MidiMapper.LEARN_RELEASE_MS - 1); assertNotNull(m.learning)
        m.tick(MidiMapper.LEARN_RELEASE_MS + 1)
        val map = m.mappings.single()
        assertEquals(MidiMapping(MidiTrigger(TriggerKind.CC, 0, 0), MidiActionKind.TOGGLE_BLOCK, drive, SwitchMode.EVERY), map)
        assertEquals(map, learned)
        assertFalse(m.pendingLow)
        // ogni messaggio è una pressione, come un Program Change
        m.handle(cc(0, 0), 5000); m.handle(cc(0, 0), 6000)
        assertEquals(listOf("toggle $drive", "toggle $drive"), t.log)
        // gli altri tasti della stessa pedaliera, uno dopo l'altro
        m.startLearn(MidiActionKind.TAP_TEMPO, -1); m.handle(cc(1, 0), 7000); m.tick(7000 + MidiMapper.LEARN_RELEASE_MS + 1)
        m.startLearn(MidiActionKind.PRESET_NEXT, -1); m.handle(cc(2, 0), 9000); m.tick(9000 + MidiMapper.LEARN_RELEASE_MS + 1)
        assertEquals(listOf(0, 1, 2), m.mappings.map { it.trigger.number })
        assertTrue(m.mappings.all { it.mode == SwitchMode.EVERY })
    }

    @Test fun primoValoreBassoPoiUnAltroTastoVinceLUltimo() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive)
        m.handle(cc(0, 0), 0)
        m.handle(cc(3, 0), 700) // ripensamento: un altro tasto «sempre 0»
        m.tick(MidiMapper.LEARN_RELEASE_MS + 1); assertNotNull(m.learning) // l'attesa riparte dall'ultimo
        m.tick(700 + MidiMapper.LEARN_RELEASE_MS + 1)
        assertEquals(3, m.mappings.single().trigger.number)
    }

    @Test fun tastoALevettaCheParteDaZero() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TAP_TEMPO, -1)
        m.handle(cc(5, 0), 0)     // prima pressione di un tasto a levetta spento: 0
        m.handle(cc(5, 127), 800) // seconda pressione: 127, non è un rilascio
        assertFalse(m.pendingLow)
        m.tick(MidiMapper.LEARN_RELEASE_MS + 1); assertNotNull(m.learning) // l'attesa riparte dalla pressione
        m.tick(800 + MidiMapper.LEARN_RELEASE_MS + 1)
        assertEquals(SwitchMode.EVERY, m.mappings.single().mode)
    }

    @Test fun tastoMomentaneoComePrimaEIlRilascioDiUnAltroNonConta() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive)
        m.handle(cc(20, 127), 0)
        m.handle(cc(21, 0), 50) // rilascio di un altro tasto tenuto prima: niente
        assertEquals(MidiTrigger(TriggerKind.CC, 20, 0), m.pendingTrigger)
        m.handle(cc(20, 0), 150)
        assertEquals(MidiMapping(MidiTrigger(TriggerKind.CC, 20, 0), MidiActionKind.TOGGLE_BLOCK, drive, SwitchMode.PRESS), m.mappings.single())
        // il rilascio prima della pressione (tasto tenuto quando parte l'ascolto), poi il tocco vero: tasto momentaneo
        m.startLearn(MidiActionKind.TAP_TEMPO, -1)
        m.handle(cc(22, 0), 1000); m.tap(22, 1300)
        assertEquals(SwitchMode.PRESS, m.mappings.first { it.action == MidiActionKind.TAP_TEMPO }.mode)
    }

    @Test fun tastoSempreZeroNonHaLaLungaNeIlFinchePremuto() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TUNER, 0, hold = true)
        m.handle(cc(1, 0), 0)
        m.tick(MidiMapper.LEARN_HOLD_RELEASE_MS + 1)
        assertEquals(MidiTrigger(TriggerKind.CC, 1, 0), m.learnNoRelease) // «questo tasto non manda il rilascio»
        assertNotNull(m.learning); assertTrue(m.mappings.isEmpty())
        m.startLearn(MidiActionKind.BLOCK_HOLD, drive)
        m.handle(cc(1, 0), 10_000)
        m.tick(10_000 + m.learnWaitMs + 1)
        assertNotNull(m.learnNoRelease); assertNotNull(m.learning); assertTrue(m.mappings.isEmpty())
    }

    @Test fun rilascioIsolatoDiUnTastoConLaLungaNonSiImpara() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TUNER, 0, 20, 0, hold = true)
        // il tasto ha la lunga, quindi è momentaneo: un rilascio da solo non diventa «a ogni messaggio»
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive)
        m.handle(cc(20, 0), 1000)
        m.tick(1000 + MidiMapper.LEARN_RELEASE_MS + 1)
        assertNotNull(m.learning)
        assertEquals(1, m.mappings.size)
        m.tap(20, 5000)
        assertEquals(SwitchMode.PRESS, m.mappings.single { !it.hold }.mode)
        // lo stesso per un tasto che ha solo una breve «a ogni pressione»
        m.startLearn(MidiActionKind.TAP_TEMPO, -1)
        m.handle(cc(20, 0), 8000)
        m.tick(8000 + MidiMapper.LEARN_RELEASE_MS + 1)
        assertNotNull(m.learning)
        assertEquals(2, m.mappings.size)
    }

    @Test fun programChangeAssegnatoFaSoloLaSuaAzione() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive); m.handle(MidiEvent.Program(0, 2), 0)
        m.startLearn(MidiActionKind.PRESET_NEXT, -1); m.handle(MidiEvent.Program(0, 3), 100)
        // ogni pressione manda lo stesso PC: ogni messaggio accende o spegne
        assertEquals(MidiOutcome.Assigned(m.mappings[0]), m.handle(MidiEvent.Program(0, 2), 1000))
        m.handle(MidiEvent.Program(0, 2), 2000)
        m.handle(MidiEvent.Program(0, 3), 3000)
        // non assegnato: preset globale come prima
        assertEquals(MidiOutcome.Slot(0, scene = false), m.handle(MidiEvent.Program(0, 0), 4000))
        // stesso numero su un altro canale: non è il tasto assegnato
        m.handle(MidiEvent.Program(1, 2), 5000)
        assertEquals(listOf("toggle $drive", "toggle $drive", "step 1", "preset 0", "preset 2"), t.log)
    }

    @Test fun programChangeRipetutoSubitoContaUnaVolta() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive); m.handle(MidiEvent.Program(0, 1), 0)
        m.handle(MidiEvent.Program(0, 1), 1000); m.handle(MidiEvent.Program(0, 1), 1020) // doppio dal Bluetooth
        assertEquals(listOf("toggle $drive"), t.log)
    }

    @Test fun modoDelTastoNonContaPerIProgramChange() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive); m.handle(MidiEvent.Program(0, 1), 0)
        m.mappings[0] = m.mappings[0].copy(mode = SwitchMode.FOLLOW)
        m.handle(MidiEvent.Program(0, 1), 1000); m.handle(MidiEvent.Program(0, 1), 2000)
        assertEquals(listOf("toggle $drive", "toggle $drive"), t.log)
    }

    @Test fun pedaleEspressioneNonPrendeIlProgramChange() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.EXPRESSION, 7)
        m.handle(MidiEvent.Program(0, 1), 0)
        assertNotNull(m.learning) // aspetta ancora un CC
        m.handle(MidiEvent.Control(0, 11, 64), 100)
        assertEquals(MidiTrigger(TriggerKind.CC, 11, 0), m.mappings.single().trigger)
    }

    @Test fun vinceIlPrimoMessaggioDelTasto() {
        // tasto che manda un CC e poi un PC: resta il CC, momentaneo
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TAP_TEMPO, -1)
        m.handle(MidiEvent.Control(0, 20, 127), 0)
        m.handle(MidiEvent.Program(0, 4), 5)
        m.handle(MidiEvent.Control(0, 20, 0), 150)
        assertEquals(
            MidiMapping(MidiTrigger(TriggerKind.CC, 20, 0), MidiActionKind.TAP_TEMPO, -1, SwitchMode.PRESS),
            m.mappings.single(),
        )
    }

    @Test fun esitoDeiMessaggi() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive)
        m.handle(MidiEvent.Control(0, 80, 127), 0); m.handle(MidiEvent.Control(0, 80, 0), 100)
        val cc = m.mappings.single()
        assertEquals(MidiOutcome.Assigned(cc), m.handle(MidiEvent.Control(0, 80, 127), 1000))
        assertEquals(MidiOutcome.Assigned(cc), m.handle(MidiEvent.Control(0, 80, 0), 1100)) // rilascio dello stesso tasto
        assertEquals(MidiOutcome.Unassigned, m.handle(MidiEvent.Control(0, 81, 127), 1200))
        assertEquals(MidiOutcome.Unassigned, m.handle(MidiEvent.Note(0, 60, 100), 1300))
        m.programChangeEnabled = false
        assertEquals(MidiOutcome.ProgramOff, m.handle(MidiEvent.Program(0, 5), 1400))
        m.programChangeEnabled = true
        t.scene = true
        assertEquals(MidiOutcome.Slot(5, scene = true), m.handle(MidiEvent.Program(0, 5), 1500))
        assertEquals(listOf("toggle $drive", "scene 5"), t.log)
    }

    @Test fun salvataggioConProgramChange() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive); m.handle(MidiEvent.Program(2, 9), 0)
        m.startLearn(MidiActionKind.TUNER, 0); m.handle(MidiEvent.Note(0, 60, 100), 100); m.handle(MidiEvent.Note(0, 60, 0), 200)
        val m2 = MidiMapper(t); m2.loadJson(m.toJson())
        assertEquals(m.mappings, m2.mappings)
        // salvato prima del 1/12, senza "pc" nelle assegnazioni: CC e note come allora
        m2.loadJson(
            """{"pc":true,"pcCh":-1,"maps":[{"note":false,"num":20,"ch":0,"action":"tap","target":-1,"mode":"press"},
                {"note":true,"num":60,"ch":0,"action":"tuner","target":0,"mode":"every"}]}""",
        )
        assertEquals(listOf(TriggerKind.CC, TriggerKind.NOTE), m2.mappings.map { it.trigger.kind })
        // un Program Change sul pedale d'espressione non ha senso: scartato
        m2.loadJson("""{"maps":[{"pc":true,"num":1,"ch":0,"action":"expr","target":7}]}""")
        assertTrue(m2.mappings.isEmpty())
    }

    // --- «PAD freeze»: il tasto fa da footswitch, pressione e rilascio vanno alla logica del Pad (PadLogic) ---

    @Test fun padFreezeNotaPassaPressioneERilascio() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.PAD_FREEZE, -1)
        m.handle(MidiEvent.Note(0, 60, 100), 0); m.handle(MidiEvent.Note(0, 60, 0), 80) // tasto momentaneo
        assertEquals(SwitchMode.PRESS, m.mappings.single().mode)
        m.handle(MidiEvent.Note(0, 60, 90), 1000)
        m.handle(MidiEvent.Note(0, 60, 90), 1010) // la stessa pressione ripetuta (Bluetooth): ignorata
        m.handle(MidiEvent.Note(0, 60, 0), 1500)
        m.handle(MidiEvent.Note(0, 60, 0), 1510) // rilascio doppio
        m.handle(MidiEvent.Note(0, 60, 0), 2000) // rilascio senza pressione
        m.handle(MidiEvent.Note(0, 60, 90), 2100) // pressione nuova
        assertEquals(listOf("pad press true", "pad release", "pad press true"), t.log)
    }

    @Test fun padFreezeCcCheSegueIlValore() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.PAD_FREEZE, -1)
        m.handle(MidiEvent.Control(0, 20, 127), 0); m.handle(MidiEvent.Control(0, 20, 0), 50)
        m.mappings[0] = m.mappings[0].copy(mode = SwitchMode.FOLLOW) // tasto a levetta con il LED
        m.handle(MidiEvent.Control(0, 20, 127), 1000)
        m.handle(MidiEvent.Control(0, 20, 0), 3000)
        assertEquals(listOf("pad press true", "pad release"), t.log)
    }

    @Test fun padFreezeProgramChangeSenzaRilascio() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.PAD_FREEZE, -1); m.handle(MidiEvent.Program(0, 4), 0)
        assertEquals(SwitchMode.EVERY, m.mappings.single().mode)
        m.handle(MidiEvent.Program(0, 4), 1000)
        m.handle(MidiEvent.Program(0, 4), 1020) // doppio dal Bluetooth: conta una volta
        m.handle(MidiEvent.Program(0, 4), 1300) // secondo tocco: il doppio tocco lo riconosce la logica del Pad
        m.releaseAll(2000) // niente da rilasciare
        assertEquals(listOf("pad press false", "pad press false"), t.log)
    }

    @Test fun padFreezeTastoAOgniMessaggioNonHaRilascio() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.PAD_FREEZE, -1)
        m.handle(MidiEvent.Control(0, 21, 127), 0); m.tick(10_000) // nessun rilascio durante l'apprendimento: levetta
        assertEquals(SwitchMode.EVERY, m.mappings.single().mode)
        m.handle(MidiEvent.Control(0, 21, 0), 15_000)
        m.handle(MidiEvent.Control(0, 21, 127), 16_000)
        assertEquals(listOf("pad press false", "pad press false"), t.log)
    }

    @Test fun padFreezeControllerScollegatoRilascia() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.PAD_FREEZE, -1)
        m.handle(MidiEvent.Note(0, 62, 100), 0); m.handle(MidiEvent.Note(0, 62, 0), 50)
        m.handle(MidiEvent.Note(0, 62, 100), 1000)
        m.releaseAll(1500)
        m.releaseAll(1600) // una volta sola
        m.handle(MidiEvent.Note(0, 62, 0), 1700) // il rilascio che arriva dopo non conta
        assertEquals(listOf("pad press true", "pad release"), t.log)
    }

    @Test fun padSvuotaETogliUltimo() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.PAD_CLEAR, -1); m.handle(MidiEvent.Note(0, 64, 100), 0); m.handle(MidiEvent.Note(0, 64, 0), 40)
        m.startLearn(MidiActionKind.PAD_UNDO, -1); m.handle(MidiEvent.Program(0, 9), 100)
        m.handle(MidiEvent.Note(0, 64, 100), 1000); m.handle(MidiEvent.Note(0, 64, 0), 1200) // agisce alla pressione
        m.handle(MidiEvent.Program(0, 9), 2000)
        assertEquals(listOf("pad clear", "pad undo"), t.log)
        assertEquals(MidiActionKind.PAD_FREEZE, MidiActionKind.of("padfreeze"))
        assertEquals(MidiActionKind.PAD_CLEAR, MidiActionKind.of("padclear"))
        assertEquals(MidiActionKind.PAD_UNDO, MidiActionKind.of("padundo"))
    }

    // ---------------------------------------------------------------- pressione lunga (2/12)

    @Test fun breveAlRilascioELungaAllaSoglia() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 20, 0)
        m.learn(MidiActionKind.TUNER, 0, 20, 1000, hold = true)
        assertEquals(listOf(false, true), m.mappings.map { it.hold }) // una breve e una lunga sullo stesso tasto
        // tocco breve: niente alla pressione, l'azione breve al rilascio
        assertEquals(MidiOutcome.Held(MidiTrigger(TriggerKind.CC, 20, 0)), m.handle(cc(20, 127), 10_000))
        assertTrue(t.log.isEmpty())
        assertNull(m.tick(10_300))
        assertEquals(MidiOutcome.Assigned(m.mappings[0]), m.handle(cc(20, 0), 10_350))
        assertEquals(listOf("toggle $drive"), t.log)
        // tenuto: la lunga scatta alla soglia, senza aspettare il rilascio; il rilascio poi non fa niente
        m.handle(cc(20, 127), 20_000)
        assertNull(m.tick(20_499))
        assertEquals(MidiOutcome.Assigned(m.mappings[1]), m.tick(20_500))
        assertNull(m.tick(20_600)) // una volta sola
        assertEquals(MidiOutcome.Assigned(m.mappings[1]), m.handle(cc(20, 0), 21_200))
        assertEquals(listOf("toggle $drive", "tuner"), t.log)
    }

    @Test fun tastoSenzaLungaAgisceAllaPressione() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 21, 0)
        m.learn(MidiActionKind.TUNER, 0, 22, 500, hold = true) // la lunga di un altro tasto non cambia niente
        assertEquals(MidiOutcome.Assigned(m.mappings[0]), m.handle(cc(21, 127), 1000))
        assertEquals(listOf("toggle $drive"), t.log) // subito, senza ritardo
    }

    @Test fun soloLungaIlToccoBreveNonFaNiente() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.PRESET_NEXT, -1, 23, 0, hold = true)
        m.handle(cc(23, 127), 1000)
        assertEquals(MidiOutcome.NoShort(MidiTrigger(TriggerKind.CC, 23, 0)), m.handle(cc(23, 0), 1200))
        m.handle(cc(23, 127), 2000); m.tick(2500); m.handle(cc(23, 0), 2900)
        assertEquals(listOf("step 1"), t.log)
    }

    @Test fun rilascioDopoLaSogliaSenzaTimerContaComeLunga() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 20, 0)
        m.learn(MidiActionKind.TUNER, 0, 20, 500, hold = true)
        m.handle(cc(20, 127), 1000)
        assertEquals(MidiOutcome.Assigned(m.mappings[1]), m.handle(cc(20, 0), 1600)) // il timer non è arrivato
        assertEquals(listOf("tuner"), t.log)
    }

    @Test fun unAltroTastoAnnullaQuelloTenuto() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 20, 0)
        m.learn(MidiActionKind.TUNER, 0, 20, 500, hold = true)
        m.startLearn(MidiActionKind.EXPRESSION, 7); m.handle(cc(11, 30), 900)
        // il pedale d'espressione mosso mentre si tiene il tasto non annulla
        m.handle(cc(20, 127), 1000); m.handle(cc(11, 90), 1100)
        m.tick(1500)
        assertEquals(listOf("frac 7", "tuner"), t.log)
        m.handle(cc(20, 0), 1700)
        // combinazione A+B della Chocolate nel modo a CC: A (CC 20), poi CC 24 = 0 e il rilascio di B (CC 21 = 0).
        // Il rilascio di A non arriva: senza l'annullo la lunga di A scatterebbe da sola.
        t.log.clear()
        m.handle(cc(20, 127), 3000)
        assertEquals(MidiOutcome.Unassigned, m.handle(cc(24, 0), 3040))
        m.handle(cc(21, 0), 3300)
        assertNull(m.tick(3600))
        assertTrue(t.log.isEmpty())
        // se poi arriva anche il rilascio di A, non fa niente
        assertEquals(MidiOutcome.Cancelled(MidiTrigger(TriggerKind.CC, 20, 0)), m.handle(cc(20, 0), 3700))
        // e la pressione successiva funziona come sempre
        m.tap(20, 5000)
        assertEquals(listOf("toggle $drive"), t.log)
        // la pressione di A ripetuta dal Bluetooth dopo l'annullo non lo toglie
        t.log.clear()
        m.handle(cc(20, 127), 7000); m.handle(cc(24, 0), 7020); m.handle(cc(20, 127), 7030)
        m.handle(cc(21, 0), 7300)
        assertNull(m.tick(7600))
        assertTrue(t.log.isEmpty())
    }

    @Test fun messaggiDoppiDalBluetooth() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 20, 0)
        m.learn(MidiActionKind.TUNER, 0, 20, 500, hold = true)
        m.handle(cc(20, 127), 1000); m.handle(cc(20, 127), 1015)
        m.handle(cc(20, 0), 1100); m.handle(cc(20, 0), 1112)
        assertNull(m.tick(1600))
        assertEquals(listOf("toggle $drive"), t.log)
    }

    @Test fun rilascioPersoEControllerScollegato() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 20, 0)
        m.learn(MidiActionKind.TUNER, 0, 20, 500, hold = true)
        // rilascio perso: la pressione dopo ricomincia da capo
        m.handle(cc(20, 127), 1000); m.tick(1500)
        m.tap(20, 4000)
        assertEquals(listOf("tuner", "toggle $drive"), t.log)
        // scollegato mentre il tasto è tenuto: la lunga non scatta più
        t.log.clear()
        m.handle(cc(20, 127), 6000); m.releaseAll(6100)
        assertNull(m.tick(6600))
        assertTrue(t.log.isEmpty())
    }

    @Test fun notaComeTasto() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.TUNER, 0, hold = true)
        m.handle(MidiEvent.Note(0, 60, 100), 0); m.handle(MidiEvent.Note(0, 60, 0), 900)
        assertTrue(m.mappings.single().hold)
        m.handle(MidiEvent.Note(0, 60, 30), 2000) // velocity bassa: è comunque una pressione
        m.tick(2500)
        assertEquals(listOf("tuner"), t.log)
    }

    @Test fun apprendimentoDellaPressioneLunga() {
        val t = Target(); val m = MidiMapper(t)
        // si tiene premuto anche più di 1,5 s: per la lunga si aspetta il rilascio fino a 5 s
        m.startLearn(MidiActionKind.TUNER, 0, hold = true)
        assertEquals(MidiMapper.LEARN_HOLD_RELEASE_MS, m.learnWaitMs)
        m.handle(cc(20, 127), 0)
        m.tick(1600); assertNotNull(m.learning)
        m.handle(cc(20, 0), 2500)
        val lunga = m.mappings.single()
        assertEquals(MidiMapping(MidiTrigger(TriggerKind.CC, 20, 0), MidiActionKind.TUNER, 0, SwitchMode.PRESS, hold = true), lunga)
        // un Program Change non ha il rilascio: la lunga non si impara, l'ascolto continua
        m.startLearn(MidiActionKind.PRESET_NEXT, -1, hold = true)
        assertEquals(MidiOutcome.Learn, m.handle(MidiEvent.Program(0, 3), 3000))
        assertNotNull(m.learning)
        // tasto a levetta (nessun rilascio): detto con learnNoRelease, l'ascolto continua
        m.handle(cc(30, 127), 4000)
        m.tick(9000)
        assertEquals(MidiTrigger(TriggerKind.CC, 30, 0), m.learnNoRelease)
        assertNotNull(m.learning)
        m.tap(21, 10_000)
        assertNull(m.learning)
        assertNull(m.learnNoRelease)
        assertEquals(2, m.mappings.size)
        // il pedale d'espressione non ha la pressione lunga
        m.startLearn(MidiActionKind.EXPRESSION, 7, hold = true)
        assertEquals(false, m.learning?.hold)
        assertTrue(t.log.isEmpty())
    }

    @Test fun breveELungaConvivonoSulloStessoTasto() {
        val t = Target(); val m = MidiMapper(t)
        // breve presa tenendo premuto più di 1,5 s: «a ogni messaggio», come un tasto a levetta
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, drive); m.handle(cc(20, 127), 0); m.tick(1600)
        assertEquals(SwitchMode.EVERY, m.mappings.single().mode)
        // la lunga mostra il rilascio: la breve diventa «a ogni pressione»
        m.learn(MidiActionKind.TUNER, 0, 20, 3000, hold = true)
        assertEquals(listOf(SwitchMode.PRESS, SwitchMode.PRESS), m.mappings.map { it.mode })
        // una nuova breve sostituisce solo la breve; tenuta a lungo resta «a ogni pressione» (il tasto è momentaneo)
        m.startLearn(MidiActionKind.TAP_TEMPO, -1); m.handle(cc(20, 127), 5000); m.tick(6600)
        assertEquals(listOf(MidiActionKind.TUNER to true, MidiActionKind.TAP_TEMPO to false), m.mappings.map { it.action to it.hold })
        assertEquals(SwitchMode.PRESS, m.mappings[1].mode)
        // una nuova lunga sostituisce solo la lunga
        m.learn(MidiActionKind.PRESET_PREV, -1, 20, 8000, hold = true)
        assertEquals(listOf(MidiActionKind.TAP_TEMPO to false, MidiActionKind.PRESET_PREV to true), m.mappings.map { it.action to it.hold })
        // una molto lunga (della Performance, 7z27) resta: una nuova lunga sostituisce solo la lunga
        val trig = MidiTrigger(TriggerKind.CC, 20, 0)
        m.mappings.add(MidiMapping(trig, MidiActionKind.TUNER, hold = true, veryLong = true))
        m.learn(MidiActionKind.SCENE_PREV, -1, 20, 12_000, hold = true)
        assertEquals(
            listOf(Triple(MidiActionKind.TAP_TEMPO, false, false), Triple(MidiActionKind.TUNER, true, true), Triple(MidiActionKind.SCENE_PREV, true, false)),
            m.mappings.map { Triple(it.action, it.hold, it.veryLong) },
        )
        assertTrue(t.log.isEmpty())
    }

    @Test fun salvataggioDellaPressioneLunga() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.TOGGLE_BLOCK, drive, 20, 0)
        m.learn(MidiActionKind.TUNER, 0, 20, 500, hold = true)
        m.holdMs = 700
        val m2 = MidiMapper(t); m2.loadJson(m.toJson())
        assertEquals(m.mappings, m2.mappings)
        assertEquals(700L, m2.holdMs)
        // salvato prima del 2/12: niente "hold" né "holdMs"
        m2.loadJson("""{"maps":[{"num":20,"ch":0,"action":"tap","target":-1,"mode":"every"}]}""")
        assertEquals(false, m2.mappings.single().hold)
        assertEquals(MidiMapper.HOLD_DEFAULT_MS, m2.holdMs)
        // lunga su un Program Change o sul pedale d'espressione: non ha senso, resta breve; soglia fuori dai limiti
        m2.loadJson(
            """{"holdMs":9000,"maps":[{"pc":true,"num":2,"ch":0,"action":"tuner","target":0,"hold":true},
                {"num":11,"ch":0,"action":"expr","target":7,"hold":true},
                {"num":21,"ch":0,"action":"tuner","target":0,"mode":"follow","hold":true}]}""",
        )
        assertEquals(listOf(false, false, true), m2.mappings.map { it.hold })
        assertEquals(SwitchMode.PRESS, m2.mappings[2].mode) // la lunga è sempre di un tasto momentaneo
        assertEquals(MidiMapper.HOLD_MAX_MS, m2.holdMs)
    }

    @Test fun tastoScenaSceglieSempreLaScena() {
        // dalla pagina Rig o con l'accordatore aperto: la scena, non il preset con lo stesso numero
        val t = Target(scene = false); val m = MidiMapper(t)
        m.learn(MidiActionKind.SELECT_SLOT, 1, 20, 0)
        m.tap(20, 1000)
        assertEquals(listOf("mapped 1"), t.log)
        // i Program Change non assegnati restano come prima
        m.handle(MidiEvent.Program(0, 4), 2000)
        assertEquals(listOf("mapped 1", "preset 4"), t.log)
    }

    @Test fun pedaleOnHoldAccesoSoloFinchePremuto() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.BLOCK_HOLD, drive, 20, 0)
        val map = m.mappings.single()
        assertFalse(map.hold)
        m.handle(cc(20, 127), 1000); m.handle(cc(20, 0), 1800)
        assertEquals(listOf("set $drive true", "set $drive false"), t.log)
        // salvato e riletto
        val m2 = MidiMapper(Target()); m2.loadJson(m.toJson())
        assertEquals(MidiActionKind.BLOCK_HOLD, m2.mappings.single().action)
    }

    @Test fun leslieHoldFastFinchePremuto() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.ROTARY_HOLD, -1, 21, 0)
        m.handle(cc(21, 127), 1000); m.handle(cc(21, 0), 1500)
        assertEquals(listOf("fast true", "fast false"), t.log)
    }

    @Test fun holdSullaNotaEControllerScollegato() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.BLOCK_HOLD, drive)
        m.handle(MidiEvent.Note(0, 60, 100), 0); m.handle(MidiEvent.Note(0, 60, 0), 100)
        m.handle(MidiEvent.Note(0, 60, 100), 1000)
        m.releaseAll(1100) // il controller sparisce a tasto premuto: niente effetto rimasto acceso
        assertEquals(listOf("set $drive true", "set $drive false"), t.log)
    }

    @Test fun holdNonSiImparaDaProgramChangeNeDaTastoSenzaRilascio() {
        val t = Target(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.BLOCK_HOLD, drive)
        m.handle(MidiEvent.Program(0, 2), 0)
        assertNotNull(m.learning)
        assertTrue(m.mappings.isEmpty())
        m.handle(cc(20, 127), 100)
        m.tick(100 + m.learnWaitMs + 1) // nessun rilascio: a levetta
        assertNotNull(m.learning)
        assertNotNull(m.learnNoRelease)
        assertTrue(m.mappings.isEmpty())
    }

    @Test fun shimmerHoldVisibileMaNonAttivo() {
        val t = Target(); val m = MidiMapper(t)
        // il DLY hold c'è dal 7z20; lo Shimmer è nel menu ma non si impara e dal file non si legge
        assertTrue(MidiActionKind.DELAY_HOLD.ready); assertFalse(MidiActionKind.SHIMMER_HOLD.ready)
        m.startLearn(MidiActionKind.SHIMMER_HOLD, -1)
        assertNull(m.learning)
        m.loadJson("{\"maps\":[{\"num\":20,\"ch\":-1,\"action\":\"shimmerhold\"}]}")
        assertTrue(m.mappings.isEmpty())
    }

    @Test fun holdEPressioneLungaSulloStessoTastoNonSiCombinano() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.BLOCK_HOLD, drive, 20, 0)
        // la lunga sullo stesso tasto è rifiutata, l'ascolto continua
        m.startLearn(MidiActionKind.TUNER, -1, hold = true); m.tap(20, 5000)
        assertNotNull(m.learning); assertNotNull(m.learnConflict)
        assertEquals(1, m.mappings.size)
        m.tap(21, 6000) // un altro tasto va bene
        assertNull(m.learning); assertEquals(2, m.mappings.size)
        // e al contrario: un hold su un tasto che ha la lunga
        m.startLearn(MidiActionKind.BLOCK_HOLD, drive); m.tap(21, 7000)
        assertNotNull(m.learning); assertNotNull(m.learnConflict)
        // un file con le due cose insieme perde la lunga
        val m2 = MidiMapper(Target()); m2.loadJson("{\"maps\":[{\"num\":20,\"ch\":-1,\"action\":\"blockhold\",\"target\":3},{\"num\":20,\"ch\":-1,\"action\":\"tuner\",\"hold\":true}]}")
        assertEquals(listOf(MidiActionKind.BLOCK_HOLD), m2.mappings.map { it.action })
    }

    @Test fun sceneSuccessivaEPrecedente() {
        val t = Target(); val m = MidiMapper(t)
        m.learn(MidiActionKind.SCENE_NEXT, -1, 22, 0)
        m.learn(MidiActionKind.SCENE_PREV, -1, 23, 2000)
        m.tap(22, 5000); m.tap(23, 6000)
        assertEquals(listOf("scene step 1", "scene step -1"), t.log)
        // anche da Program Change, che non ha il rilascio
        m.startLearn(MidiActionKind.SCENE_NEXT, -1)
        m.handle(MidiEvent.Program(0, 5), 7000)
        m.handle(MidiEvent.Program(0, 5), 8000)
        assertEquals("scene step 1", t.log.last())
        // un tasto scena sceglie la sua scena (non il preset)
        m.learn(MidiActionKind.SELECT_SLOT, 2, 24, 9000)
        m.tap(24, 12_000)
        assertEquals("mapped 2", t.log.last())
    }
}
