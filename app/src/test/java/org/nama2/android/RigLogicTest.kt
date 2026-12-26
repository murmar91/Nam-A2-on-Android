package org.nama2.android

import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiEvent
import org.nama2.android.midi.MidiMapper
import org.nama2.android.midi.MidiParser
import org.nama2.android.midi.MidiTarget
import org.nama2.android.midi.SwitchMode
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.EasyMacros
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.PresetStore
import org.nama2.android.rig.Rig
import org.nama2.android.rig.RigHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Test della logica pura (nessuna API Android): pedalboard, memoria per tipo, preset, MIDI. */
class RigLogicTest {

    /** L'ordine predefinito fino all'1/12 (17 blocchi, prima del Pad). */
    private val classic17 = listOf(
        Block.GATE, Block.COMP, Block.WAH, Block.PITCH, Block.BOOST, Block.DRIVE, Block.NAM1, Block.NAM2, Block.EQ,
        Block.CHORUS, Block.PHASER, Block.DELAY, Block.REVERB, Block.IR, Block.PNAM, Block.TREMOLO, Block.ROTARY,
    )

    /** La catena di prova dei test di spostamenti e schede: l'ordine dell'1/12 con il Pad in coda (così gli indici restano quelli). */
    private val classic = classic17 + Block.PAD

    /** [classic17] aggiornato: il Pad subito dopo l'ultimo ampli. */
    private val classicUpgraded = classic17.take(8) + Block.PAD + classic17.drop(8)

    private class FakeHost : RigHost {
        val p = Param.DEFAULTS.copyOf()
        var order: List<Int> = Block.DEFAULT_ORDER
        var models: List<Map<String, Any?>> = listOf(mapOf("slot" to 0, "uri" to "content://a", "name" to "Ampli.nam", "full" to false))
        var appliedModels: List<Map<String, Any?>>? = null
        override fun param(id: Int) = p[id]
        override fun setParamRaw(id: Int, value: Float) { p[id] = value }
        override fun currentOrder() = order
        override fun applyOrder(order: List<Int>) { this.order = order }
        override fun modelsSnapshot() = models
        override fun applyModels(models: List<Map<String, Any?>>) { appliedModels = models }
    }

    @Test fun blocchiCopronoTuttiIParametri() {
        val all = Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY
        assertEquals("ogni parametro in un solo gruppo", all.size, all.toSet().size)
        // il blend in serie dei NAM non è più regolabile (valore fisso 1): è l'unico parametro fuori dai gruppi
        assertEquals((0 until Param.COUNT).toSet() - Param.AMP_SERIAL_BLEND, all.toSet())
        for (b in Blocks.all) assertTrue("${b.name}: interruttore fra i parametri", b.onParam in b.params)
    }

    @Test fun ordineSpostamentiEAdiacenza() {
        val d = classic
        assertTrue(Blocks.namAdjacent(d))
        val m = Blocks.move(d, Block.EQ, -2) // EQ fra Drive e NAM1
        assertEquals(listOf(Block.GATE, Block.COMP, Block.WAH, Block.PITCH, Block.BOOST, Block.DRIVE, Block.EQ, Block.NAM1, Block.NAM2, Block.CHORUS, Block.PHASER, Block.DELAY, Block.REVERB, Block.IR, Block.PNAM, Block.TREMOLO, Block.ROTARY, Block.PAD), m)
        val sep = Blocks.moveTo(d, Block.NAM2, 9) // NAM2 dopo il chorus
        assertFalse(Blocks.namAdjacent(sep))
        assertEquals(Block.NAM1, Blocks.firstNam(sep))
        assertEquals(Block.NAM2, Blocks.firstNam(Blocks.move(d, Block.NAM2, -1)))
        assertEquals(d, Blocks.parseOrder(Blocks.formatOrder(d)))
        assertEquals(null, Blocks.parseOrder("0,0,1"))
        assertEquals(d, Blocks.move(d, Block.GATE, -5)) // già in testa
    }

    @Test fun ordiniVecchiRicevonoIBlocchiNuovi() {
        // gli ordini salvati prima dell'IR libera hanno 11 blocchi: IR, tremolo e rotary vanno in coda, wah e pitch dopo il
        // compressore, il Pad dopo l'ultimo ampli (qui NAM 1, dopo NAM 2) (tutti spenti: il suono non cambia)
        val vecchio = listOf(0, 1, 2, 3, 5, 4, 6, 7, 8, 9, 10)
        val atteso = listOf(0, 1, Block.WAH, Block.PITCH, 2, 3, 5, 4, Block.PAD, 6, 7, 8, 9, 10, Block.IR, Block.PNAM, Block.TREMOLO, Block.ROTARY)
        assertEquals(atteso, Block.upgrade(vecchio))
        assertEquals(atteso, Blocks.parseOrder(Blocks.formatOrder(vecchio)))
        // 12 blocchi (IR libera già presente): pedale NAM e tremolo in coda, wah e pitch dopo il compressore
        val dodici = listOf(0, 1, 2, 3, 5, 4, 6, 7, 8, 9, 10, Block.IR)
        val atteso12 = listOf(0, 1, Block.WAH, Block.PITCH, 2, 3, 5, 4, Block.PAD, 6, 7, 8, 9, 10, Block.IR, Block.PNAM, Block.TREMOLO, Block.ROTARY)
        assertEquals(atteso12, Block.upgrade(dodici))
        assertEquals(atteso12, Blocks.parseOrder(Blocks.formatOrder(dodici)))
        // 13 blocchi (con il pedale NAM, prima di tremolo, wah e pitch)
        val tredici = listOf(0, 1, 2, 3, 4, Block.IR, 5, 6, 7, 8, 9, 10, Block.PNAM)
        val atteso13 = listOf(0, 1, Block.WAH, Block.PITCH, 2, 3, 4, Block.IR, 5, Block.PAD, 6, 7, 8, 9, 10, Block.PNAM, Block.TREMOLO, Block.ROTARY)
        assertEquals(atteso13, Block.upgrade(tredici))
        assertEquals(atteso13, Blocks.parseOrder(Blocks.formatOrder(tredici)))
        // 16 blocchi (prima del rotary), anche con il tremolo spostato davanti agli ampli: il rotary va comunque in fondo,
        // il Pad subito dopo NAM 2 (con l'IR libera fra i due ampli)
        val sedici = listOf(0, Block.TREMOLO, Block.WAH, 1, 2, 3, 4, Block.IR, 5, 6, 7, 8, 9, 10, Block.PNAM, Block.PITCH)
        val atteso16 = listOf(0, Block.TREMOLO, Block.WAH, 1, 2, 3, 4, Block.IR, 5, Block.PAD, 6, 7, 8, 9, 10, Block.PNAM, Block.PITCH, Block.ROTARY)
        assertEquals(atteso16, Block.upgrade(sedici))
        assertEquals(atteso16, Blocks.parseOrder(Blocks.formatOrder(sedici)))
        // 17 blocchi (prima del Pad): l'ordine predefinito del 2/12 senza il Pad diventa quello nuovo
        val diciassette = Block.DEFAULT_ORDER.filter { it != Block.PAD }
        assertEquals(Block.DEFAULT_ORDER, Block.upgrade(diciassette))
        assertEquals(Block.DEFAULT_ORDER, Blocks.parseOrder(Blocks.formatOrder(diciassette)))
        // ampli lontani e scambiati (NAM 2 davanti): il Pad va dopo quello più avanti, cioè NAM 1
        val scambiati = listOf(Block.GATE, Block.NAM2, Block.DRIVE, Block.NAM1, Block.EQ) + (classic17 - setOf(Block.GATE, Block.NAM2, Block.DRIVE, Block.NAM1, Block.EQ))
        val up = Block.upgrade(scambiati)!!
        assertEquals(up.indexOf(Block.NAM1) + 1, up.indexOf(Block.PAD))
        assertEquals(scambiati, up.filter { it != Block.PAD })
        // un ordine già completo resta com'è (anche con il rotary non in fondo e il Pad fuori posto)
        val nuovo = listOf(0, Block.WAH, 1, 2, 3, 4, Block.IR, 5, 6, Block.ROTARY, 7, 8, 9, 10, Block.PNAM, Block.TREMOLO, Block.PITCH, Block.PAD)
        assertEquals(nuovo, Block.upgrade(nuovo))
        assertEquals(nuovo, Blocks.parseOrder(Blocks.formatOrder(nuovo)))
        assertEquals(Block.COUNT, Block.DEFAULT_ORDER.size)
        // gli ordini vecchi si aggiornano come prima anche dopo il cambio dell'ordine predefinito (2/12), più il Pad
        assertEquals(classicUpgraded, Block.upgrade(classic17.filter { it < 11 }))
        assertEquals(classicUpgraded, Block.upgrade(classic17))
        // ordini non riconoscibili
        assertEquals(null, Block.upgrade(listOf(0, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9)))
        assertEquals(null, Block.upgrade(listOf(0, 1, 2)))
        assertEquals(null, Block.upgrade(emptyList()))
        assertEquals(null, Block.upgrade((0 until 15).toList() + 14))
        // l'IR si sposta come ogni altro pedale
        assertEquals(Block.IR, Blocks.move(Block.DEFAULT_ORDER, Block.IR, -3)[Block.DEFAULT_ORDER.indexOf(Block.IR) - 3])
        assertEquals(Block.PNAM, Blocks.move(Block.DEFAULT_ORDER, Block.PNAM, -3)[Block.DEFAULT_ORDER.indexOf(Block.PNAM) - 3])
    }

    @Test fun wahPitchEEqParametricoHannoBlocchiEParametriGiusti() {
        val w = Blocks.def(Block.WAH)
        assertEquals(Param.WAH_ON, w.onParam)
        assertEquals((Param.WAH_ON..Param.WAH_MIX).toList() + Param.WAH_VOICE, w.params)
        assertEquals(0f, Param.DEFAULTS[Param.WAH_VOICE]) // i preset salvati prima restano sulla chitarra
        assertEquals(0.5f, Param.DEFAULTS[Param.WAH_Q])
        val p = Blocks.def(Block.PITCH)
        assertEquals(Param.PITCH_ON, p.onParam)
        assertEquals((Param.PITCH_ON..Param.PITCH_SHIFT_MIX).toList() + Param.PITCH_Q + Param.PITCH_DRY_FX, p.params)
        assertEquals(1f, Param.DEFAULTS[Param.PITCH_DRY])
        // Q minimo e pulito diretto: i preset e i backup salvati prima suonano come allora
        assertEquals(0f, Param.DEFAULTS[Param.PITCH_Q])
        assertEquals(0f, Param.DEFAULTS[Param.PITCH_DRY_FX])
        assertEquals("Poly", Choices.pitchMode[0])
        assertEquals(4, Choices.pitchDryFx.size)
        val e = Blocks.def(Block.EQ)
        assertTrue(Param.EQ_MODE in e.params && Param.EQ_LEVEL_DB in e.params && Param.EQ_BASS_DB in e.params)
        assertEquals(0f, Param.DEFAULTS[Param.EQ_MODE])
        assertEquals(20000f, Param.DEFAULTS[Param.EQ_LPF_HZ])
        // wah e pitch sono prima dei NAM: finiscono nella scheda Pre
        val s = Blocks.sections(Block.DEFAULT_ORDER)
        assertTrue(Block.WAH in s.pre && Block.PITCH in s.pre)
    }

    @Test fun irLiberaNonCambiaMonoStereo() {
        val on = { _: Int -> true }
        val order = listOf(Block.GATE, Block.IR, Block.REVERB, Block.IR, Block.EQ)
        // (l'ordine di prova non è una permutazione: stereoAfter guarda solo la sequenza)
        assertEquals(listOf(false, false, true, true, false), Blocks.stereoAfter(order, on))
    }

    @Test fun tremoloHaIlSuoBloccoEIParametriGiusti() {
        val d = Blocks.def(Block.TREMOLO)
        assertEquals(Param.TREMOLO_ON, d.onParam)
        assertEquals((Param.TREMOLO_ON..Param.TREMOLO_STEREO).toList(), d.params)
        assertEquals(0f, Param.DEFAULTS[Param.TREMOLO_ON])
        assertEquals(4.5f, Param.DEFAULTS[Param.TREMOLO_RATE_HZ])
        // come l'IR libera, non cambia mono/stereo da solo nella visualizzazione
        val on = { _: Int -> true }
        assertEquals(listOf(false, true, true), Blocks.stereoAfter(listOf(Block.GATE, Block.PHASER, Block.TREMOLO), on))
        assertEquals(listOf(false, false), Blocks.stereoAfter(listOf(Block.GATE, Block.TREMOLO), on))
    }

    @Test fun rotaryHaIlSuoBloccoEIParametriGiusti() {
        val d = Blocks.def(Block.ROTARY)
        assertEquals(Param.ROTARY_ON, d.onParam)
        assertEquals(listOf(Param.ROTARY_ON, Param.ROTARY_SPEED, Param.ROTARY_DRIVE, Param.ROTARY_VOLUME_DB, Param.ROTARY_BALANCE, Param.ROTARY_MIX), d.params)
        assertTrue(d.stereo)
        assertEquals(0f, Param.DEFAULTS[Param.ROTARY_ON])
        assertEquals(0f, Param.DEFAULTS[Param.ROTARY_SPEED]) // parte in Slow
        assertEquals(0.5f, Param.DEFAULTS[Param.ROTARY_BALANCE])
        assertEquals(0f, Param.DEFAULTS[Param.ROTARY_VOLUME_DB])
        assertEquals(1f, Param.DEFAULTS[Param.ROTARY_MIX]) // Mix 100 %: tutto Leslie, come prima che ci fosse
        // in fondo alla catena (nell'ordine predefinito dal 2/12 solo l'IR libera sta dopo), nella scheda Post; acceso rende
        // stereo anche dopo un blocco mono
        assertEquals(listOf(Block.ROTARY, Block.IR), Block.DEFAULT_ORDER.takeLast(2))
        assertEquals(Block.ROTARY, Blocks.sections(classicUpgraded).post.last())
        assertTrue(Block.ROTARY in Blocks.sections(Block.DEFAULT_ORDER).post)
        val on = { _: Int -> true }
        assertEquals(listOf(false, true), Blocks.stereoAfter(listOf(Block.GATE, Block.ROTARY), on))
        // pulsanti Fast · Brake · Slow, valori 2 · 1 · 0; il tasto MIDI alterna Fast e Slow, da Brake riparte Fast
        assertEquals(listOf("Fast", "Brake", "Slow"), Choices.rotarySpeedButtons.map { Choices.rotarySpeed[it] })
        assertEquals(listOf(2, 2, 0), (0..2).map { Choices.rotaryToggled(it) })
    }

    @Test fun padHaIlSuoBloccoEIParametriGiusti() {
        val d = Blocks.def(Block.PAD)
        assertEquals(Param.PAD_ON, d.onParam)
        // Solo pad (7z32) sta in coda ai parametri, ma è del Pad: preset, scene e «Copia su…» lo portano con sé
        assertEquals((Param.PAD_ON..Param.PAD_TONE).toList() + Param.PAD_SOLO + Param.PAD_MUTE, d.params)
        assertEquals(0f, Param.DEFAULTS[Param.PAD_SOLO])
        assertEquals(0f, Param.DEFAULTS[Param.PAD_MUTE]) // Mute on bypass (7z51): i preset di prima restano come sono
        assertEquals(Param.fx2(Param.PAD_MUTE), Blocks.def(Block.secondOf(Block.PAD)).params.last())
        assertTrue(d.keepsStereo)
        assertEquals(0f, Param.DEFAULTS[Param.PAD_ON])
        assertEquals(1f, Param.DEFAULTS[Param.PAD_MODE]) // Moment (2/12, su richiesta)
        assertEquals(0f, Param.DEFAULTS[Param.PAD_DRY_DB])
        assertEquals(-9f, Param.DEFAULTS[Param.PAD_EFFECT_DB]) // 7z21: con Dry 0 il picco alla pressione resta entro +3 dB
        assertEquals(0.5f, Param.DEFAULTS[Param.PAD_SENS])
        assertEquals(0f, Param.DEFAULTS[Param.PAD_MEMORY]) // l'ultimo istante, come il pedale
        assertEquals(0.5f, Param.DEFAULTS[Param.PAD_TONE]) // piatto
        // nell'ordine predefinito: subito dopo l'ultimo ampli, prima delle modulazioni, nella scheda Post
        val o = Block.DEFAULT_ORDER
        assertEquals(maxOf(o.indexOf(Block.NAM1), o.indexOf(Block.NAM2)) + 1, o.indexOf(Block.PAD))
        assertTrue(o.indexOf(Block.PAD) < o.indexOf(Block.PHASER) && o.indexOf(Block.PAD) < o.indexOf(Block.CHORUS))
        assertTrue(o.indexOf(Block.PAD) < o.indexOf(Block.DELAY) && o.indexOf(Block.PAD) < o.indexOf(Block.REVERB))
        assertEquals(Block.PAD, Blocks.sections(o).post.first())
        // non cambia mono/stereo: il congelato va su tutti e due i canali com'erano
        val on = { _: Int -> true }
        assertEquals(listOf(false, false), Blocks.stereoAfter(listOf(Block.GATE, Block.PAD), on))
        assertEquals(listOf(false, true, true), Blocks.stereoAfter(listOf(Block.GATE, Block.PHASER, Block.PAD), on))
        assertEquals(listOf("Latch", "Moment", "Auto"), Choices.padMode)
    }

    @Test fun irLiberaHaIlSuoBloccoEIParametriGiusti() {
        val d = Blocks.def(Block.IR)
        assertEquals(Param.IR_FX_ON, d.onParam)
        assertEquals(listOf(Param.IR_FX_ON, Param.IR_FX_MIX, Param.IR_FX_LEVEL_DB, Param.IR_FX_LEN), d.params)
        assertEquals(0f, Param.DEFAULTS[Param.IR_FX_LEN]) // lunghezza naturale
        assertEquals(1f, Param.DEFAULTS[Param.IR_FX_MIX])
        assertEquals(0f, Param.DEFAULTS[Param.IR_FX_ON])
    }

    @Test fun lunghezzaIrNeiBlocchiEPredefinitaNaturale() {
        assertTrue(Param.AMP1_IR_LEN in Blocks.def(Block.NAM1).params)
        assertTrue(Param.AMP2_IR_LEN in Blocks.def(Block.NAM2).params)
        for (id in Param.IR_LEN_IDS) assertEquals(0f, Param.DEFAULTS[id])
        assertEquals(listOf(Param.AMP1_IR_LEN, Param.AMP2_IR_LEN, Param.IR_FX_LEN), (0..2).map { Param.irLen(it) })
        assertEquals(listOf(8192, 4096, 2048, 1024), Param.IR_LEN_SAMPLES.toList())
    }

    @Test fun schedeBoardSeguonoIDueNam() {
        val d = classic
        val s = Blocks.sections(d)
        assertEquals(listOf(Block.GATE, Block.COMP, Block.WAH, Block.PITCH, Block.BOOST, Block.DRIVE), s.pre)
        assertEquals(listOf(Block.NAM1, Block.NAM2), s.amp)
        assertEquals(listOf(Block.EQ, Block.CHORUS, Block.PHASER, Block.DELAY, Block.REVERB, Block.IR, Block.PNAM, Block.TREMOLO, Block.ROTARY, Block.PAD), s.post)
        // l'EQ spostato prima dei NAM passa nella scheda Pre, in coda alla catena
        val m = Blocks.sections(Blocks.move(d, Block.EQ, -2))
        assertEquals(listOf(Block.GATE, Block.COMP, Block.WAH, Block.PITCH, Block.BOOST, Block.DRIVE, Block.EQ), m.pre)
        assertEquals(listOf(Block.CHORUS, Block.PHASER, Block.DELAY, Block.REVERB, Block.IR, Block.PNAM, Block.TREMOLO, Block.ROTARY, Block.PAD), m.post)
        // un pedale fra i due NAM resta nella scheda Amp, nel suo punto
        val mid = Blocks.moveTo(d, Block.NAM2, 8) // ... NAM1 EQ NAM2 ...
        val ms = Blocks.sections(mid)
        assertEquals(listOf(Block.NAM1, Block.EQ, Block.NAM2), ms.amp)
        // tutti i blocchi compaiono una sola volta, nell'ordine della catena
        for (o in listOf(d, mid, Blocks.move(d, Block.NAM1, 9), Blocks.move(d, Block.NAM2, -6))) {
            val x = Blocks.sections(o)
            assertEquals(o, x.pre + x.amp + x.post)
        }
    }

    @Test fun manopoleEasyLeggonoEScrivonoIParametriVeri() {
        val h = FakeHost()
        val read: (Int) -> Float = { h.p[it] }
        fun apply(m: Int, f: Float) = EasyMacros.changes(m, f).forEach { (id, v) -> h.p[id] = v }
        h.p[Param.AMP1_ON] = 1f
        // posizione centrale con i valori di fabbrica per Grinta e Tono
        assertEquals(0.5f, EasyMacros.fraction(EasyMacros.GRINTA, read), 1e-4f)
        assertEquals(0.5f, EasyMacros.fraction(EasyMacros.TONO, read), 1e-4f)
        // Grinta: entrambi i NAM, da -20 a +20 dB
        apply(EasyMacros.GRINTA, 1f)
        assertEquals(20f, h.p[Param.AMP1_IN_DB], 1e-4f); assertEquals(20f, h.p[Param.AMP2_IN_DB], 1e-4f)
        assertEquals(1f, EasyMacros.fraction(EasyMacros.GRINTA, read), 1e-4f)
        apply(EasyMacros.GRINTA, 0f)
        assertEquals(-20f, h.p[Param.AMP1_IN_DB], 1e-4f)
        // Tono: acuti su, bassi giù di metà, EQ acceso
        h.p[Param.EQ_ON] = 0f
        apply(EasyMacros.TONO, 1f)
        assertEquals(1f, h.p[Param.EQ_ON], 0f)
        assertEquals(12f, h.p[Param.EQ_TREBLE_DB], 1e-4f); assertEquals(-6f, h.p[Param.EQ_BASS_DB], 1e-4f)
        apply(EasyMacros.TONO, 0f)
        assertEquals(-12f, h.p[Param.EQ_TREBLE_DB], 1e-4f); assertEquals(6f, h.p[Param.EQ_BASS_DB], 1e-4f)
        // Volume: master da -40 a +12 dB
        apply(EasyMacros.VOLUME, 0f)
        assertEquals(-40f, h.p[Param.MASTER_DB], 1e-4f)
        apply(EasyMacros.VOLUME, 1f)
        assertEquals(12f, h.p[Param.MASTER_DB], 1e-4f)
        assertEquals(1f, EasyMacros.fraction(EasyMacros.VOLUME, read), 1e-4f)
        // con il primo NAM spento e il secondo acceso, Grinta segue il secondo
        h.p[Param.AMP1_ON] = 0f; h.p[Param.AMP2_ON] = 1f; h.p[Param.AMP2_IN_DB] = 10f
        assertEquals(0.75f, EasyMacros.fraction(EasyMacros.GRINTA, read), 1e-4f)
        // fuori scala si ferma agli estremi; il testo è sulla scala 0-10 con la virgola
        h.p[Param.MASTER_DB] = 99f
        assertEquals(1f, EasyMacros.fraction(EasyMacros.VOLUME, read), 0f)
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.ITALY)
            assertEquals("5,0", EasyMacros.scaleText(0.5f)); assertEquals("10,0", EasyMacros.scaleText(1f)); assertEquals("0,0", EasyMacros.scaleText(-1f))
            java.util.Locale.setDefault(java.util.Locale.US)
            assertEquals("5.0", EasyMacros.scaleText(0.5f))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun saturazioniRicordanoIValoriPerTipo() {
        val h = FakeHost(); val rig = Rig(h)
        rig.setParam(Param.DRIVE_TYPE, 0f) // Overdrive
        rig.setParam(Param.DRIVE_GAIN, 0.9f); rig.setParam(Param.DRIVE_LEVEL_DB, -3f)
        rig.setParam(Param.DRIVE_TYPE, 2f) // Fuzz: mai usato -> predefiniti
        assertEquals(Param.DEFAULTS[Param.DRIVE_GAIN], h.p[Param.DRIVE_GAIN], 0f)
        rig.setParam(Param.DRIVE_GAIN, 0.2f)
        rig.setParam(Param.DRIVE_TYPE, 0f) // torna l'Overdrive com'era
        assertEquals(0.9f, h.p[Param.DRIVE_GAIN], 0f)
        assertEquals(-3f, h.p[Param.DRIVE_LEVEL_DB], 0f)
        rig.setParam(Param.DRIVE_TYPE, 2f)
        assertEquals(0.2f, h.p[Param.DRIVE_GAIN], 0f)
        // il boost ha la sua memoria
        rig.setParam(Param.BOOST_GAIN_DB, 15f); rig.setParam(Param.BOOST_TYPE, 1f)
        assertEquals(Param.DEFAULTS[Param.BOOST_GAIN_DB], h.p[Param.BOOST_GAIN_DB], 0f)
        rig.setParam(Param.BOOST_TYPE, 0f)
        assertEquals(15f, h.p[Param.BOOST_GAIN_DB], 0f)
        // la memoria sopravvive al salvataggio (JSON) e al ripristino
        @Suppress("UNCHECKED_CAST")
        val saved = MiniJson.parse(MiniJson.write(rig.memoriesJson())) as Map<String, Any?>
        val h2 = FakeHost(); h2.p[Param.DRIVE_TYPE] = 2f; h2.p[Param.DRIVE_GAIN] = 0.2f
        val rig2 = Rig(h2); rig2.restoreMemories(saved)
        rig2.setParam(Param.DRIVE_TYPE, 0f)
        assertEquals(0.9f, h2.p[Param.DRIVE_GAIN], 1e-6f)
    }

    // Preset pedalboard eliminati (21/11): restano il preset d'effetto e il globale
    @Test fun presetEffettoGlobale() {
        val h = FakeHost(); val rig = Rig(h)
        h.p[Param.DELAY_ON] = 1f; h.p[Param.DELAY_TIME_MS] = 450f; h.p[Param.MASTER_DB] = -2f
        h.order = Blocks.move(Block.DEFAULT_ORDER, Block.DELAY, -6)
        val fx = rig.capture(PresetKind.EFFECT, "Eco lungo", Block.DELAY)
        val global = rig.capture(PresetKind.GLOBAL, "Lead")

        h.p[Param.DELAY_TIME_MS] = 100f; h.p[Param.DELAY_ON] = 0f; h.p[Param.MASTER_DB] = -10f
        h.order = Block.DEFAULT_ORDER
        rig.apply(fx)
        assertEquals(450f, h.p[Param.DELAY_TIME_MS], 0f)
        assertEquals("il preset d'effetto non accende né spegne", 0f, h.p[Param.DELAY_ON], 0f)
        assertEquals(Block.DEFAULT_ORDER, h.order)
        assertEquals("il preset d'effetto non tocca il master", -10f, h.p[Param.MASTER_DB], 0f)
        assertEquals("il preset d'effetto non carica modelli", null, h.appliedModels)

        rig.apply(global)
        assertEquals(1f, h.p[Param.DELAY_ON], 0f)
        assertEquals(450f, h.p[Param.DELAY_TIME_MS], 0f)
        assertEquals(Blocks.move(Block.DEFAULT_ORDER, Block.DELAY, -6), h.order)
        assertEquals(-2f, h.p[Param.MASTER_DB], 0f)
        assertEquals("content://a", h.appliedModels!![0]["uri"])
    }

    @Test fun archivioPreset() {
        val dir: File = Files.createTempDirectory("presets").toFile()
        val h = FakeHost(); val rig = Rig(h)
        val s = PresetStore(dir)
        val a = rig.capture(PresetKind.GLOBAL, "Clean")
        val b = rig.capture(PresetKind.GLOBAL, "Crunch")
        s.save(a); s.save(b)
        s.save(rig.capture(PresetKind.EFFECT, "Fuzz grasso", Block.DRIVE))
        s.save(rig.capture(PresetKind.EFFECT, "Hall", Block.REVERB))
        s.move(PresetKind.GLOBAL, b.id, -1)
        s.rename(PresetKind.GLOBAL, a.id, "Pulito")
        val s2 = PresetStore(dir) // riletto dal disco
        assertEquals(listOf("Crunch", "Pulito"), s2.list(PresetKind.GLOBAL).map { it.name })
        assertEquals(listOf("Fuzz grasso"), s2.list(PresetKind.EFFECT, Block.DRIVE).map { it.name })
        assertEquals(1, s2.list(PresetKind.EFFECT, Block.REVERB).size)
        s2.delete(PresetKind.GLOBAL, b.id)
        assertEquals(1, PresetStore(dir).list(PresetKind.GLOBAL).size)
        assertNotNull(PresetStore(dir).get(PresetKind.GLOBAL, a.id))
        dir.deleteRecursively()
    }

    /** Riga trascinata nella pagina dei preset (7z52): si sposta di più posti in un colpo solo, quelli in mezzo scorrono di uno. */
    @Test fun presetSpostatoDiPiuPosti() {
        val dir: File = Files.createTempDirectory("presets").toFile()
        val rig = Rig(FakeHost())
        val s = PresetStore(dir)
        val ids = listOf("A", "B", "C", "D", "E").map { n -> rig.capture(PresetKind.GLOBAL, n).also { s.save(it) }.id }
        fun order() = PresetStore(dir).list(PresetKind.GLOBAL).joinToString("") { it.name } // riletto dal disco
        s.move(PresetKind.GLOBAL, ids[0], 3); assertEquals("BCDAE", order())
        s.move(PresetKind.GLOBAL, ids[4], -4); assertEquals("EBCDA", order())
        s.move(PresetKind.GLOBAL, ids[2], 1); assertEquals("EBDCA", order())
        s.move(PresetKind.GLOBAL, ids[1], 99); assertEquals("oltre la fine resta l'ultimo", "EDCAB", order())
        s.move(PresetKind.GLOBAL, ids[4], -1); assertEquals("il primo non sale più", "EDCAB", order())
        s.move(PresetKind.GLOBAL, "non c'è", 1); assertEquals("EDCAB", order())

        // i preset dei singoli effetti stanno nello stesso elenco: spostarne uno non tocca l'ordine degli altri effetti
        val fx = listOf("d1" to Block.DELAY, "r1" to Block.REVERB, "d2" to Block.DELAY, "r2" to Block.REVERB, "d3" to Block.DELAY)
            .map { (n, b) -> rig.capture(PresetKind.EFFECT, n, b).also { s.save(it) } }
        s.move(PresetKind.EFFECT, fx[0].id, 2)
        fun names(b: Int) = PresetStore(dir).list(PresetKind.EFFECT, b).map { it.name }
        assertEquals(listOf("d2", "d3", "d1"), names(Block.DELAY)); assertEquals(listOf("r1", "r2"), names(Block.REVERB))
        dir.deleteRecursively()
    }

    @Test fun jsonAndataERitorno() {
        val v = mapOf("a" to 1.5, "b" to listOf(1, 2, "tre"), "c" to mapOf("x" to true, "y" to null), "s" to "virgolette \" e \\ e à")
        assertEquals(v.toString(), MiniJson.parse(MiniJson.write(v)).toString().replace("1.0", "1").replace("2.0", "2"))
        assertEquals(null, MiniJson.parse("{\"a\":"))
        assertEquals(null, MiniJson.parse("[1,2] x"))
    }

    @Test fun parserMidi() {
        val out = ArrayList<MidiEvent>()
        val p = MidiParser()
        // CC 20=127 con running status (CC 21=0), un clock in mezzo, program change, nota
        val bytes = byteArrayOf(0xB0.toByte(), 20, 127, 0xF8.toByte(), 21, 0, 0xC2.toByte(), 5, 0x91.toByte(), 60, 100, 0x81.toByte(), 60, 0)
        p.feed(bytes, 0, bytes.size) { out.add(it) }
        assertEquals(
            listOf(MidiEvent.Control(0, 20, 127), MidiEvent.Control(0, 21, 0), MidiEvent.Program(2, 5), MidiEvent.Note(1, 60, 100), MidiEvent.Note(1, 60, 0)),
            out,
        )
        // SysEx ignorato, messaggio diviso fra due pacchetti
        out.clear()
        p.feed(byteArrayOf(0xF0.toByte(), 1, 2, 3, 0xF7.toByte(), 0xB3.toByte(), 7), 0, 7) { out.add(it) }
        p.feed(byteArrayOf(64), 0, 1) { out.add(it) }
        assertEquals(listOf(MidiEvent.Control(3, 7, 64)), out)
    }

    private class FakeTarget : MidiTarget {
        val log = ArrayList<String>()
        override fun toggleBlock(block: Int) { log += "toggle $block" }
        override fun setBlockOn(block: Int, on: Boolean) { log += "set $block $on" }
        override fun tapTempo() { log += "tap" }
        override fun setParamFraction(param: Int, fraction: Float) { log += "frac $param %.2f".format(java.util.Locale.ROOT, fraction) }
        override fun stepPreset(delta: Int) { log += "step $delta" }
        override fun selectGlobalPreset(index: Int) { log += "pc $index" }
        override fun toggleTuner() { log += "tuner" }
        override fun toggleRotarySpeed() { log += "rotary" }
        override fun setRotaryFast(fast: Boolean) { log += "rotary fast $fast" }
    }

    @Test fun apprendimentoEAzioniMidi() {
        val t = FakeTarget(); val m = MidiMapper(t)
        // tasto momentaneo: 127 poi 0 entro 1,5 s -> "a ogni pressione"
        m.startLearn(MidiActionKind.TOGGLE_BLOCK, Block.DRIVE)
        m.handle(MidiEvent.Control(0, 80, 127), 0); m.handle(MidiEvent.Control(0, 80, 0), 200)
        assertEquals(SwitchMode.PRESS, m.mappings.single().mode)
        // tasto a levetta: solo 127, nessun rilascio -> "a ogni messaggio" allo scadere
        m.startLearn(MidiActionKind.TAP_TEMPO, -1)
        m.handle(MidiEvent.Control(0, 81, 127), 1000); m.tick(1500); assertNotNull(m.learning); m.tick(2600)
        assertEquals(SwitchMode.EVERY, m.mappings.first { it.action == MidiActionKind.TAP_TEMPO }.mode)
        // pedale d'espressione
        m.startLearn(MidiActionKind.EXPRESSION, Param.MASTER_DB)
        m.handle(MidiEvent.Control(0, 11, 40), 3000)
        assertEquals(3, m.mappings.size)

        t.log.clear()
        m.handle(MidiEvent.Control(0, 80, 127), 5000); m.handle(MidiEvent.Control(0, 80, 0), 5100) // 1 toggle
        m.handle(MidiEvent.Control(0, 81, 127), 6000); m.handle(MidiEvent.Control(0, 81, 0), 7000) // levetta: 2 tap
        m.handle(MidiEvent.Control(0, 11, 127), 8000)
        m.handle(MidiEvent.Program(0, 3), 9000)
        m.handle(MidiEvent.Control(5, 80, 127), 9500) // canale diverso: niente
        assertEquals(listOf("toggle ${Block.DRIVE}", "tap", "tap", "frac ${Param.MASTER_DB} 1.00", "pc 3"), t.log)

        // salvataggio e ripristino
        val m2 = MidiMapper(t); m2.loadJson(m.toJson())
        assertEquals(m.mappings, m2.mappings)
    }

    @Test fun tastoRotaryVeloceLento() {
        val t = FakeTarget(); val m = MidiMapper(t)
        m.startLearn(MidiActionKind.ROTARY_SPEED, -1)
        m.handle(MidiEvent.Control(0, 90, 127), 0); m.handle(MidiEvent.Control(0, 90, 0), 150) // momentaneo
        assertEquals(SwitchMode.PRESS, m.mappings.single().mode)
        t.log.clear()
        m.handle(MidiEvent.Control(0, 90, 127), 1000); m.handle(MidiEvent.Control(0, 90, 0), 1100)
        m.handle(MidiEvent.Control(0, 90, 127), 2000); m.handle(MidiEvent.Control(0, 90, 0), 2100)
        assertEquals(listOf("rotary", "rotary"), t.log) // una pressione = un cambio di velocità
        // tasto con LED che segue il valore: ≥ 64 Fast, < 64 Slow
        m.mappings[0] = m.mappings.single().copy(mode = SwitchMode.FOLLOW)
        t.log.clear()
        m.handle(MidiEvent.Control(0, 90, 127), 3000); m.handle(MidiEvent.Control(0, 90, 0), 4000)
        assertEquals(listOf("rotary fast true", "rotary fast false"), t.log)
        val m2 = MidiMapper(t); m2.loadJson(m.toJson())
        assertEquals(m.mappings, m2.mappings)
    }

    // ---- impostazione di partenza e spostamenti dentro la sezione (2/12) ----

    @Test fun ordinePredefinitoEBlocchiDellImpostazioneDiPartenza() {
        // la catena dello screenshot: Gate Pitch Boost Comp Wah Drive Pedale-NAM NAM1 EQ NAM2 Phaser Chorus Tremolo Delay
        // Riverbero Rotary IR, più il Pad (2/12) subito dopo NAM 2
        assertEquals(
            listOf(
                Block.GATE, Block.PITCH, Block.BOOST, Block.COMP, Block.WAH, Block.DRIVE, Block.PNAM, Block.NAM1, Block.EQ,
                Block.NAM2, Block.PAD, Block.PHASER, Block.CHORUS, Block.TREMOLO, Block.DELAY, Block.REVERB, Block.ROTARY, Block.IR,
            ),
            Block.DEFAULT_ORDER,
        )
        assertTrue(Block.isValid(Block.DEFAULT_ORDER))
        assertFalse("EQ fra i due NAM", Blocks.namAdjacent(Block.DEFAULT_ORDER))
        // nella catena: Gate, Boost, Comp, Drive, NAM 1, EQ, Chorus, Delay, Riverbero (gli altri tolti, NAM 2 compreso)
        val present = org.nama2.android.rig.LiveSetup.DEFAULT_PRESENT
        assertEquals(
            setOf(Block.GATE, Block.BOOST, Block.COMP, Block.DRIVE, Block.NAM1, Block.EQ, Block.CHORUS, Block.DELAY, Block.REVERB),
            present,
        )
        val s = Blocks.sections(Block.DEFAULT_ORDER.filter { it in present })
        assertEquals(listOf(Block.GATE, Block.BOOST, Block.COMP, Block.DRIVE), s.pre)
        assertEquals(listOf(Block.NAM1), s.amp)
        assertEquals(listOf(Block.EQ, Block.CHORUS, Block.DELAY, Block.REVERB), s.post)
    }

    @Test fun suonoBaseAccendeSoloNam1() {
        val base = org.nama2.android.rig.FactorySounds.start("file:///a.nam")
        val params = base.data["params"] as Map<*, *>
        val accesi = Blocks.all.filter { (params[it.onParam.toString()] as Double) > 0.5 }.map { it.id }
        assertEquals(listOf(Block.NAM1), accesi)
        assertEquals(Block.DEFAULT_ORDER, base.data["order"])
        assertEquals(0.0, params[Param.AMP2_ON.toString()] as Double, 0.0)
    }

    @Test fun spostamentoDentroLaSezione() {
        val order = Block.DEFAULT_ORDER
        val present = org.nama2.android.rig.LiveSetup.DEFAULT_PRESENT
        val visible = order.filter { it in present }
        val post = Blocks.sections(visible).post // EQ Chorus Delay Riverbero
        // il Riverbero davanti al Delay: nella catena va subito prima del Delay; i blocchi tolti restano dove sono
        val m = Blocks.moveWithinSection(order, present, post, Block.REVERB, 2)!!
        assertEquals(listOf(Block.EQ, Block.CHORUS, Block.REVERB, Block.DELAY), m.filter { it in post })
        assertEquals(m.indexOf(Block.DELAY) - 1, m.indexOf(Block.REVERB))
        assertEquals(order.filter { it !in post }, m.filter { it !in post })
        // in fondo alla sezione: subito dopo l'ultimo pedale mostrato (davanti a Rotary e IR, che sono tolti)
        val end = Blocks.moveWithinSection(order, present, post, Block.EQ, 3)!!
        assertEquals(listOf(Block.CHORUS, Block.DELAY, Block.REVERB, Block.EQ), end.filter { it in post })
        assertEquals(end.indexOf(Block.REVERB) + 1, end.indexOf(Block.EQ))
        // in testa: davanti al primo (dopo NAM 2, che è tolto: la scheda resta la stessa)
        val head = Blocks.moveWithinSection(order, present, post, Block.REVERB, 0)!!
        assertEquals(listOf(Block.REVERB, Block.EQ, Block.CHORUS, Block.DELAY), head.filter { it in post })
        assertEquals(Blocks.sections(head.filter { it in present }).post.toSet(), post.toSet())
        // stessa posizione o blocco non mostrato: niente da fare
        assertEquals(null, Blocks.moveWithinSection(order, present, post, Block.CHORUS, 1))
        assertEquals(null, Blocks.moveWithinSection(order, present, post, Block.DRIVE, 0))
        // tutti i risultati sono ordini validi
        for (o in listOf(m, end, head)) assertTrue(Block.isValid(o))
    }

    @Test fun nellaSchedaAmpIPedaliNonEsconoDaiDueNam() {
        // NAM1 EQ NAM2 nella scheda Amp: l'EQ non può andare davanti a NAM 1 né dopo NAM 2 (cambierebbe scheda)
        val order = Block.DEFAULT_ORDER
        val all = order.toSet()
        val amp = Blocks.sections(order).amp
        assertEquals(listOf(Block.NAM1, Block.EQ, Block.NAM2), amp)
        assertEquals(null, Blocks.moveWithinSection(order, all, amp, Block.EQ, 0))
        assertEquals(null, Blocks.moveWithinSection(order, all, amp, Block.EQ, 2))
        // NAM 1 portato in fondo alla scheda lascerebbe l'EQ davanti a tutti e due: rifiutato anche questo
        assertEquals(null, Blocks.moveWithinSection(order, all, amp, Block.NAM1, 2))
        // NAM affiancati: si scambiano liberamente
        val pair = classic
        val swapped = Blocks.moveWithinSection(pair, pair.toSet(), listOf(Block.NAM1, Block.NAM2), Block.NAM2, 0)!!
        assertEquals(Block.NAM2, Blocks.firstNam(swapped))
        // nella modalità Live (senza NAM mostrati) i pedali della scheda Pre restano davanti al primo NAM
        val pre = listOf(Block.GATE, Block.DRIVE)
        val live = Blocks.moveWithinSection(order, all, pre, Block.GATE, 1)!!
        assertTrue(live.indexOf(Block.GATE) < live.indexOf(Block.NAM1))
        assertEquals(live.indexOf(Block.DRIVE) + 1, live.indexOf(Block.GATE))
        assertEquals(0, Blocks.sectionIndex(order, Block.GATE))
        assertEquals(1, Blocks.sectionIndex(order, Block.EQ))
        assertEquals(2, Blocks.sectionIndex(order, Block.IR))
        assertEquals(-1, Blocks.sectionIndex(order.filter { it != Block.IR }, Block.IR))
    }
}
