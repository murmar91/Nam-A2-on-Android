package org.nama2.android.midi

import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.rig.HoldMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vista Performance (2/12): configurazione della pedaliera, assegnazioni per tasto, modalità col tasto tenuto 3 s. */
class PerformanceTest {
    private fun cc(n: Int, v: Int) = MidiEvent.Control(0, n, v)
    private fun t(n: Int) = MidiTrigger(TriggerKind.CC, n, 0)

    /** Come MainActivity: il cambio di modalità rifà le assegnazioni del mapper della Performance. */
    private class Target(val setup: PerformanceSetup) : MidiTarget {
        val log = ArrayList<String>()
        lateinit var mapper: MidiMapper
        override fun toggleBlock(block: Int) { log += "toggle $block" }
        override fun setBlockOn(block: Int, on: Boolean) { log += "set $block $on" }
        override fun tapTempo() { log += "tap" }
        override fun setParamFraction(param: Int, fraction: Float) { log += "frac $param" }
        override fun stepPreset(delta: Int) { log += "preset $delta" }
        override fun selectGlobalPreset(index: Int) { log += "global $index" }
        override fun selectMappedSlot(index: Int) { log += "scene $index" }
        override fun toggleTuner() { log += "tuner" }
        override fun stepScene(delta: Int) { log += "scene step $delta" }
        override fun nextPerformanceMode() {
            setup.nextMode()
            mapper.releaseMomentary(0)
            mapper.mappings.clear(); mapper.mappings.addAll(setup.mappings())
            log += "mode ${setup.current}"
        }
    }

    /** Chocolate nel modo a CC: A–D = CC 20–23, momentanei. */
    private fun chocolate(): PerformanceSetup {
        val s = PedalScan()
        var now = 0L
        for (n in 20..23) { s.feed(cc(n, 127), now); s.feed(cc(n, 0), now + 120); now += 1000 }
        return PerformanceSetup().apply { setProfile(s.result(), s.expression) }
    }

    private fun perf(setup: PerformanceSetup): Pair<Target, MidiMapper> {
        val tg = Target(setup)
        val m = MidiMapper(tg).apply { programChangeEnabled = false; mappings.addAll(setup.mappings()) }
        tg.mapper = m
        return tg to m
    }

    @Test fun laConfigurazioneRiconosceITasti() {
        val s = PedalScan()
        assertTrue(s.feed(cc(20, 127), 0)); s.feed(cc(20, 0), 150)          // A: momentaneo
        s.feed(cc(21, 127), 1000)                                            // B: a levetta, niente rilascio
        s.feed(cc(21, 0), 4000)                                              //    seconda pressione, molto dopo: resta a levetta
        s.feed(MidiEvent.Program(0, 2), 5000)                                // C: Program Change
        s.feed(MidiEvent.Note(0, 60, 100), 6000); s.feed(MidiEvent.Note(0, 60, 0), 6100) // D: nota momentanea
        // il pedale d'espressione: il primo valore sembra un tasto, poi tanti valori diversi
        for ((i, v) in listOf(90, 70, 50, 30, 10).withIndex()) s.feed(cc(11, v), 7000L + i * 20)
        val keys = s.result()
        assertEquals(listOf(t(20), t(21), MidiTrigger(TriggerKind.PROGRAM, 2, 0), MidiTrigger(TriggerKind.NOTE, 60, 0)), keys.map { it.trigger })
        assertEquals(listOf(true, false, false, true), keys.map { it.release })
        assertEquals(t(11), s.expression)
        assertEquals(-1, s.last)
        // un tasto già trovato si illumina, non si aggiunge
        s.feed(cc(21, 127), 9000)
        assertEquals(1, s.last); assertEquals(4, s.keys.size)
        assertEquals("C", PedalKey.letter(2))
    }

    @Test fun laPrimaConfigurazioneMetteLeScene() {
        val p = chocolate()
        assertEquals(4, p.keys.size)
        assertTrue(p.keys.all { it.release })
        assertEquals(1, p.modes.size)
        assertEquals(listOf(0, 1, 2, 3), p.mappings().map { it.target })
        assertTrue(p.mappings().all { it.action == MidiActionKind.SELECT_SLOT && it.mode == SwitchMode.PRESS })
        // con un Program Change la scena agisce a ogni messaggio
        val q = PerformanceSetup()
        q.setProfile(listOf(PedalKey(MidiTrigger(TriggerKind.PROGRAM, 0, 0), false)), null)
        assertEquals(SwitchMode.EVERY, q.mappings().single().mode)
    }

    @Test fun regoleDelleAssegnazioni() {
        val p = PerformanceSetup()
        p.setProfile(listOf(PedalKey(t(20), true), PedalKey(t(21), false)), null)
        // senza rilascio: niente lunga né momentaneo; l'hold del delay sì (accende e spegne a ogni pressione)
        assertEquals(PerfResult.NEEDS_RELEASE, p.assign(0, 1, PerfGesture.LONG, MidiActionKind.TUNER))
        assertEquals(PerfResult.NEEDS_RELEASE, p.assign(0, 1, PerfGesture.OWN, MidiActionKind.BLOCK_HOLD, Block.DRIVE))
        assertEquals(PerfResult.OK, p.assign(0, 1, PerfGesture.SHORT, MidiActionKind.DELAY_HOLD, holdMode = HoldMode.MOMENT))
        assertEquals(SwitchMode.EVERY, p.functions(1).own!!.mode)
        assertNull(p.functions(1).short) // il DLY hold ha preso il posto della scena
        // breve e lunga sullo stesso tasto; un momentaneo le toglie, una breve toglie il momentaneo
        assertEquals(PerfResult.OK, p.assign(0, 0, PerfGesture.LONG, MidiActionKind.TUNER))
        assertNotNull(p.functions(0).short); assertNotNull(p.functions(0).long)
        assertEquals(PerfResult.OK, p.assign(0, 0, PerfGesture.OWN, MidiActionKind.BLOCK_HOLD, Block.DRIVE))
        assertNull(p.functions(0).short); assertNull(p.functions(0).long); assertNotNull(p.functions(0).own)
        // il tasto con un momentaneo non può cambiare modalità, e viceversa
        assertEquals(PerfResult.MODE_KEY, p.setModeKey(0))
        assertEquals(PerfResult.OK, p.assign(0, 0, PerfGesture.SHORT, MidiActionKind.TOGGLE_BLOCK, Block.DELAY))
        assertNull(p.functions(0).own)
        assertEquals(PerfResult.OK, p.setModeKey(0))
        assertEquals(PerfResult.MODE_KEY, p.assign(0, 0, PerfGesture.OWN, MidiActionKind.ROTARY_HOLD))
        assertEquals(PerfResult.NEEDS_RELEASE, p.setModeKey(1))
        // azioni che non sono per i tasti
        assertEquals(PerfResult.INVALID, p.assign(0, 0, PerfGesture.SHORT, MidiActionKind.EXPRESSION, Param.MASTER_DB))
        assertEquals(PerfResult.INVALID, p.assign(0, 0, PerfGesture.SHORT, MidiActionKind.MODE_NEXT))
        assertEquals(PerfResult.INVALID, p.assign(0, 0, PerfGesture.SHORT, MidiActionKind.SHIMMER_HOLD))
        p.clear(0, 0, PerfGesture.SHORT)
        assertTrue(p.functions(0).isEmpty)
    }

    @Test fun ilTastoDellaModalitaTenutoTreSecondi() {
        val p = chocolate()
        // modalità 2 «Pedali»: A = Drive, D = tap; D cambia modalità e nella 1 ha anche la lunga (accordatore)
        assertEquals(1, p.addMode())
        p.renameMode(1, " Pedali ")
        p.assign(1, 0, PerfGesture.SHORT, MidiActionKind.TOGGLE_BLOCK, Block.DRIVE)
        p.assign(1, 3, PerfGesture.SHORT, MidiActionKind.TAP_TEMPO)
        p.selectMode(0)
        p.assign(0, 3, PerfGesture.LONG, MidiActionKind.TUNER)
        assertEquals(PerfResult.OK, p.setModeKey(3))
        val (tg, m) = perf(p)
        // tocco: la breve (scena 4) al rilascio
        m.handle(cc(23, 127), 0); m.handle(cc(23, 0), 200)
        assertEquals(listOf("scene 3"), tg.log)
        // tenuto 0,8 s: la lunga al rilascio (non alla soglia: potrebbe diventare il cambio di modalità)
        m.handle(cc(23, 127), 1000)
        assertNull(m.tick(1000 + m.holdMs + 10))
        assertEquals(1000L, m.modeKeyHeldSince())
        m.handle(cc(23, 0), 1800)
        assertEquals("tuner", tg.log.last())
        // tenuto 3 s: modalità 2 senza aspettare il rilascio; il rilascio poi non fa niente
        m.handle(cc(23, 127), 3000)
        assertNull(m.tick(5000))
        val o = m.tick(3000 + m.modeHoldMs)
        assertEquals(MidiActionKind.MODE_NEXT, (o as MidiOutcome.Assigned).mapping.action)
        assertEquals("mode 1", tg.log.last())
        assertNull(m.modeKeyHeldSince())
        val n = tg.log.size
        m.handle(cc(23, 0), 6500)
        assertEquals(n, tg.log.size)
        assertEquals("Pedali", p.modeName(1))
        // nella modalità 2: A = Drive, D = tap (e D cambia ancora modalità)
        m.handle(cc(20, 127), 7000); m.handle(cc(20, 0), 7100)
        m.handle(cc(23, 127), 8000); m.handle(cc(23, 0), 8100)
        assertEquals(listOf("toggle ${Block.DRIVE}", "tap"), tg.log.takeLast(2))
        // senza lunga, tenuto 1,5 s: né tap né modalità
        val k = tg.log.size
        m.handle(cc(23, 127), 10_000)
        assertTrue(m.handle(cc(23, 0), 11_500) is MidiOutcome.ModeAborted)
        assertEquals(k, tg.log.size)
        // un altro tasto mentre si tiene D annulla il cambio
        m.handle(cc(23, 127), 20_000)
        m.handle(cc(20, 127), 20_500); m.handle(cc(20, 0), 20_600)
        assertNull(m.tick(23_100))
        assertEquals(1, p.current)
        // la modalità successiva dopo l'ultima è la prima
        m.handle(cc(23, 0), 23_200)
        m.handle(cc(23, 127), 30_000); m.tick(33_100)
        assertEquals(0, p.current)
    }

    @Test fun conUnaModalitaSolaIlTastoResta() {
        val p = chocolate()
        p.assign(0, 3, PerfGesture.LONG, MidiActionKind.TUNER)
        p.setModeKey(3)
        assertTrue(p.mappings().none { it.action == MidiActionKind.MODE_NEXT })
        val (tg, m) = perf(p)
        m.handle(cc(23, 127), 0)
        m.tick(0 + m.holdMs + 10) // la lunga alla soglia, come sempre
        assertEquals(listOf("tuner"), tg.log)
    }

    @Test fun pedaleDEspressioneUgualeInTutteLeModalita() {
        val s = PedalScan()
        s.feed(cc(20, 127), 0); s.feed(cc(20, 0), 100)
        for ((i, v) in listOf(10, 40, 80, 120).withIndex()) s.feed(cc(11, v), 1000L + i)
        val p = PerformanceSetup().apply { setProfile(s.result(), s.expression) }
        p.setExpressionTarget(Param.MASTER_DB)
        p.addMode()
        assertTrue(p.mappings().any { it.action == MidiActionKind.EXPRESSION && it.target == Param.MASTER_DB })
        p.selectMode(0)
        assertTrue(p.mappings().any { it.action == MidiActionKind.EXPRESSION })
    }

    @Test fun salvataggioERiconfigurazione() {
        val p = chocolate()
        p.addMode(); p.renameMode(1, "Pedali")
        p.assign(1, 1, PerfGesture.OWN, MidiActionKind.DELAY_HOLD, holdMode = HoldMode.LATCH)
        p.assign(0, 3, PerfGesture.LONG, MidiActionKind.PRESET_NEXT)
        p.setModeKey(3); p.modeHoldMs = 2000
        val q = PerformanceSetup().apply { load(p.toJson()) }
        assertEquals(p.toJson(), q.toJson())
        assertEquals(3, q.modeKey); assertEquals(2000L, q.modeHoldMs); assertEquals(1, q.current)
        assertEquals(HoldMode.LATCH, q.functions(1, 1).own!!.holdMode)
        // stessa pedaliera, rifatta con un tasto in meno e D diventato a levetta: restano le assegnazioni dei tasti uguali
        q.setProfile(listOf(PedalKey(t(20), true), PedalKey(t(21), true), PedalKey(t(23), false)), null)
        assertEquals(-1, q.modeKey) // D non manda più il rilascio
        assertNull(q.functions(2, 0).long) // la lunga di D non c'è più, la breve (scena 4) sì
        assertEquals(3, q.functions(2, 0).short!!.target)
        assertEquals(SwitchMode.EVERY, q.functions(2, 0).short!!.mode)
        assertNotNull(q.functions(1, 1).own)
        // file rovinato: nessuna pedaliera
        val r = PerformanceSetup().apply { load("{") }
        assertFalse(r.configured)
    }

    // ---- 7z27: pressione molto lunga, tap tempo a tasto ----

    @Test fun breveLungaEMoltoLungaSulloStessoTasto() {
        val p = chocolate()
        // B: breve preset +, lunga preset −, molto lunga accordatore
        assertEquals(PerfResult.OK, p.assign(0, 1, PerfGesture.SHORT, MidiActionKind.PRESET_NEXT))
        assertEquals(PerfResult.OK, p.assign(0, 1, PerfGesture.LONG, MidiActionKind.PRESET_PREV))
        assertEquals(PerfResult.OK, p.assign(0, 1, PerfGesture.VERY_LONG, MidiActionKind.TUNER))
        val f = p.functions(1)
        assertEquals(MidiActionKind.PRESET_NEXT, f.short!!.action)
        assertEquals(MidiActionKind.PRESET_PREV, f.long!!.action)
        assertEquals(MidiActionKind.TUNER, f.veryLong!!.action)
        assertTrue(f.veryLong!!.hold); assertEquals(SwitchMode.PRESS, f.veryLong!!.mode)
        val (tg, m) = perf(p)
        m.veryLongMs = p.veryLongMs
        assertEquals(1000L, m.veryLongAt)
        // tocco: la breve al rilascio
        assertTrue(m.handle(cc(21, 127), 0) is MidiOutcome.Held)
        m.handle(cc(21, 0), 200)
        assertEquals(listOf("preset 1"), tg.log)
        // tenuto 0,7 s: la lunga al rilascio, non alla soglia (potrebbe diventare la molto lunga)
        m.handle(cc(21, 127), 1000)
        assertNull(m.tick(1000 + m.holdMs + 10))
        assertEquals(t(21) to 1000L, m.veryLongHeld())
        m.handle(cc(21, 0), 1700)
        assertEquals("preset -1", tg.log.last())
        assertNull(m.veryLongHeld())
        // tenuto oltre 1 s: la molto lunga alla soglia, senza aspettare il rilascio; il rilascio poi non fa niente
        m.handle(cc(21, 127), 3000)
        val o = m.tick(3000 + 1000 + 10)
        assertEquals(MidiActionKind.TUNER, (o as MidiOutcome.Assigned).mapping.action)
        assertNull(m.veryLongHeld())
        val n = tg.log.size
        m.handle(cc(21, 0), 5000)
        assertEquals(n, tg.log.size)
        // timer in ritardo: il rilascio dopo la soglia vale come molto lunga
        m.handle(cc(21, 127), 8000)
        m.handle(cc(21, 0), 9200)
        assertEquals(listOf("tuner", "tuner"), tg.log.takeLast(2))
        // un altro tasto mentre si tiene B annulla tutto
        m.handle(cc(21, 127), 12_000)
        m.handle(cc(20, 127), 12_300); m.handle(cc(20, 0), 12_400)
        assertNull(m.tick(13_100))
        assertTrue(m.handle(cc(21, 0), 13_500) is MidiOutcome.Cancelled)
        assertEquals("scene 0", tg.log.last())
    }

    @Test fun moltoLungaSenzaLunga() {
        val p = chocolate()
        p.assign(0, 2, PerfGesture.VERY_LONG, MidiActionKind.TUNER) // C: breve scena 3, molto lunga accordatore
        val (tg, m) = perf(p)
        // tocco: la breve, al rilascio
        assertTrue(m.handle(cc(22, 127), 0) is MidiOutcome.Held)
        m.handle(cc(22, 0), 150)
        assertEquals(listOf("scene 2"), tg.log)
        // tenuto 0,7 s: né breve né molto lunga
        m.handle(cc(22, 127), 1000)
        assertTrue(m.handle(cc(22, 0), 1700) is MidiOutcome.VeryLongAborted)
        assertEquals(1, tg.log.size)
        // con la lunga a 700 ms la molto lunga scatta a 1,2 s (la lunga ha sempre almeno mezzo secondo)
        m.holdMs = 700
        assertEquals(1200L, m.veryLongAt)
        assertEquals(1500L, MidiMapper.veryLongAt(700, 1500))
        m.handle(cc(22, 127), 3000)
        assertNull(m.tick(4100))
        assertNotNull(m.tick(4210))
        assertEquals("tuner", tg.log.last())
        m.handle(cc(22, 0), 4500)
        // solo la molto lunga: il tocco non fa niente
        p.clear(0, 2, PerfGesture.SHORT)
        m.mappings.clear(); m.mappings.addAll(p.mappings())
        m.handle(cc(22, 127), 8000)
        assertTrue(m.handle(cc(22, 0), 8100) is MidiOutcome.NoShort)
    }

    @Test fun regoleDellaMoltoLunga() {
        val p = chocolate()
        p.addMode(); p.selectMode(0)
        // il tasto della modalità non ha la molto lunga (la sua è il cambio), e un tasto con la molto lunga non lo diventa
        assertEquals(PerfResult.OK, p.setModeKey(3))
        assertEquals(PerfResult.MODE_KEY_VERY_LONG, p.assign(0, 3, PerfGesture.VERY_LONG, MidiActionKind.TUNER))
        assertEquals(PerfResult.OK, p.assign(0, 3, PerfGesture.LONG, MidiActionKind.TUNER))
        assertEquals(PerfResult.OK, p.assign(1, 2, PerfGesture.VERY_LONG, MidiActionKind.TUNER))
        assertEquals(PerfResult.MODE_KEY_VERY_LONG, p.setModeKey(2)) // C ha la molto lunga nella modalità 2
        // senza rilascio niente molto lunga
        val q = PerformanceSetup().apply { setProfile(listOf(PedalKey(t(20), true), PedalKey(t(21), false)), null) }
        assertEquals(PerfResult.NEEDS_RELEASE, q.assign(0, 1, PerfGesture.VERY_LONG, MidiActionKind.TUNER))
        // una molto lunga nuova sostituisce solo la molto lunga
        assertEquals(PerfResult.OK, q.assign(0, 0, PerfGesture.LONG, MidiActionKind.PRESET_PREV))
        assertEquals(PerfResult.OK, q.assign(0, 0, PerfGesture.VERY_LONG, MidiActionKind.TUNER))
        assertEquals(PerfResult.OK, q.assign(0, 0, PerfGesture.VERY_LONG, MidiActionKind.TAP_MODE))
        assertEquals(MidiActionKind.TAP_MODE, q.functions(0).veryLong!!.action)
        assertEquals(MidiActionKind.PRESET_PREV, q.functions(0).long!!.action)
        assertEquals(0, q.functions(0).short!!.target)
        assertEquals(1, q.modes[0].mappings.count { it.veryLong })
        // una lunga nuova non tocca la molto lunga
        q.assign(0, 0, PerfGesture.LONG, MidiActionKind.SCENE_PREV)
        assertNotNull(q.functions(0).veryLong)
        // il tasto dedicato le toglie tutte, la molto lunga toglie il tasto dedicato
        q.assign(0, 0, PerfGesture.OWN, MidiActionKind.BLOCK_HOLD, Block.DRIVE)
        assertNull(q.functions(0).veryLong); assertNull(q.functions(0).long); assertNull(q.functions(0).short)
        q.assign(0, 0, PerfGesture.VERY_LONG, MidiActionKind.TUNER)
        assertNull(q.functions(0).own); assertNotNull(q.functions(0).veryLong)
        q.clear(0, 0, PerfGesture.VERY_LONG)
        assertTrue(q.functions(0).isEmpty)
        // il tap tempo a tasto si sceglie per breve, lunga e molto lunga, non come tasto dedicato
        assertEquals(PerfResult.OK, q.assign(0, 1, PerfGesture.SHORT, MidiActionKind.TAP_MODE))
        assertEquals(PerfResult.INVALID, q.assign(0, 0, PerfGesture.OWN, MidiActionKind.TAP_MODE))
    }

    @Test fun salvataggioDellaMoltoLunga() {
        val p = chocolate()
        p.assign(0, 0, PerfGesture.VERY_LONG, MidiActionKind.TAP_MODE)
        p.assign(0, 1, PerfGesture.LONG, MidiActionKind.TUNER)
        p.veryLongMs = 1500
        val q = PerformanceSetup().apply { load(p.toJson()) }
        assertEquals(p.toJson(), q.toJson())
        assertEquals(1500L, q.veryLongMs)
        assertEquals(MidiActionKind.TAP_MODE, q.functions(0).veryLong!!.action)
        assertNull(q.functions(0).long)
        assertEquals(MidiActionKind.TUNER, q.functions(1).long!!.action)
        assertNull(q.functions(1).veryLong)
        // file di prima, senza «veryLongMs»: 1 s
        val old = PerformanceSetup().apply { load(p.toJson().replace("\"veryLongMs\":1500,", "")) }
        assertEquals(1000L, old.veryLongMs)
        assertNotNull(old.functions(0).veryLong)
        // «veryLong» senza «hold» non vale
        assertFalse(MidiMapping.fromJson(mapOf("num" to 20, "action" to "tuner", "veryLong" to true))!!.veryLong)
        assertTrue(MidiMapping.fromJson(p.functions(0).veryLong!!.toJson())!!.veryLong)
        // un tasto che non manda più il rilascio perde la molto lunga
        q.setProfile(listOf(PedalKey(t(20), false), PedalKey(t(21), true)), null)
        assertNull(q.functions(0).veryLong)
        // file con la molto lunga sul tasto della modalità (scritto a mano): la molto lunga si perde
        val r = chocolate()
        r.assign(0, 3, PerfGesture.VERY_LONG, MidiActionKind.TUNER)
        val s = PerformanceSetup().apply { load(r.toJson().replace("\"modeKey\":-1", "\"modeKey\":3")) }
        assertEquals(3, s.modeKey)
        assertNull(s.functions(3).veryLong)
        // «Dimentica la pedaliera» torna a 1 s
        q.veryLongMs = 2000; q.reset()
        assertEquals(1000L, q.veryLongMs)
    }

    @Test fun tapTempoATasto() {
        val p = chocolate()
        // D: breve scena 4, molto lunga «Abilita tap tempo»; B: Drive acceso finché premuto
        p.assign(0, 3, PerfGesture.VERY_LONG, MidiActionKind.TAP_MODE)
        p.assign(0, 1, PerfGesture.OWN, MidiActionKind.BLOCK_HOLD, Block.DRIVE)
        val (tg, m) = perf(p)
        p.keys.forEach { m.pedalKeys[it.trigger] = it.release }
        // tenuto 1 s: il tap tempo si accende; il rilascio non batte
        m.handle(cc(23, 127), 0)
        assertEquals(MidiActionKind.TAP_MODE, (m.tick(1010) as MidiOutcome.Assigned).mapping.action)
        assertEquals(t(23), m.tapKey)
        m.handle(cc(23, 0), 1500)
        assertFalse(tg.log.contains("tap"))
        // ogni pressione di D batte il tempo, subito; i rilasci no; la breve di D (scena 4) non scatta
        for (i in 0 until 4) { m.handle(cc(23, 127), 2000L + i * 500); m.handle(cc(23, 0), 2100L + i * 500) }
        assertEquals(4, tg.log.count { it == "tap" })
        assertFalse(tg.log.contains("scene 3"))
        assertEquals(t(23), m.tapKey)
        // B lo chiude e basta: il Drive non si accende, e il rilascio di B non lo spegne
        val n = tg.log.size
        assertTrue(m.handle(cc(21, 127), 5000) is MidiOutcome.TapEnded)
        assertNull(m.tapKey)
        assertTrue(m.handle(cc(21, 0), 5200) is MidiOutcome.TapEnded)
        assertEquals(n, tg.log.size)
        // poi tutto come prima: D tocco = scena 4, B = Drive finché premuto
        m.handle(cc(23, 127), 6000); m.handle(cc(23, 0), 6100)
        m.handle(cc(21, 127), 7000); m.handle(cc(21, 0), 7300)
        assertEquals(listOf("scene 3", "set ${Block.DRIVE} true", "set ${Block.DRIVE} false"), tg.log.takeLast(3))
        // anche A (scena 1 alla pressione) chiude senza scegliere la scena
        m.handle(cc(23, 127), 8000); m.tick(9010)
        assertEquals(t(23), m.tapKey)
        m.handle(cc(23, 0), 9100)
        m.handle(cc(20, 127), 9500); m.handle(cc(20, 0), 9600)
        assertNull(m.tapKey)
        assertFalse(tg.log.contains("scene 0"))
    }

    @Test fun tapTempoATastoSenzaRilascioEDalloSchermo() {
        // pedaliera a Program Change (A = PC 1, B = PC 2) con il pedale d'espressione sul CC 11
        val a = MidiTrigger(TriggerKind.PROGRAM, 0, 0)
        val b = MidiTrigger(TriggerKind.PROGRAM, 1, 0)
        val p = PerformanceSetup().apply { setProfile(listOf(PedalKey(a, false), PedalKey(b, false)), t(11)) }
        p.setExpressionTarget(Param.MASTER_DB)
        assertEquals(PerfResult.OK, p.assign(0, 1, PerfGesture.SHORT, MidiActionKind.TAP_MODE))
        val (tg, m) = perf(p)
        p.keys.forEach { m.pedalKeys[it.trigger] = it.release }
        m.handle(MidiEvent.Program(0, 1), 0) // B: tap tempo acceso
        assertEquals(b, m.tapKey)
        m.handle(MidiEvent.Program(0, 1), 400); m.handle(MidiEvent.Program(0, 1), 800)
        assertEquals(2, tg.log.count { it == "tap" })
        // il pedale d'espressione e un messaggio che non viene dalla pedaliera non lo chiudono
        m.handle(cc(11, 90), 900)
        assertEquals("frac ${Param.MASTER_DB}", tg.log.last())
        m.handle(cc(64, 127), 950)
        assertEquals(b, m.tapKey)
        // A lo chiude senza scegliere la scena 1; senza rilascio non c'è niente da ignorare dopo
        assertTrue(m.handle(MidiEvent.Program(0, 0), 1000) is MidiOutcome.TapEnded)
        assertNull(m.tapKey)
        assertFalse(tg.log.contains("scene 0"))
        m.handle(MidiEvent.Program(0, 0), 2000)
        assertEquals("scene 0", tg.log.last())
        // dallo schermo: il riquadro del tasto batte il tempo, un altro lo chiude
        m.perform(p.functions(1).short!!, 3000)
        assertEquals(b, m.tapKey)
        m.touchTap(b, 3500)
        assertEquals("tap", tg.log.last())
        m.touchTap(a, 4000)
        assertNull(m.tapKey)
        // «Esci» e un controller scollegato lo chiudono
        m.perform(p.functions(1).short!!, 5000); m.endTapMode(); assertNull(m.tapKey)
        m.perform(p.functions(1).short!!, 6000); m.releaseAll(6100); assertNull(m.tapKey)
    }
}
