package org.nama2.android

import org.nama2.android.rig.Blocks
import org.nama2.android.rig.FactoryEffects
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Preset di effetto di serie: id e nomi unici, parametri del blocco giusto, tempi del delay coerenti, copertura delle modalità. */
class FactoryEffectsTest {
    private val list = FactoryEffects.presets()

    @Suppress("UNCHECKED_CAST")
    private fun params(p: Preset) = p.data["params"] as Map<String, Double>
    private fun v(p: Preset, id: Int) = params(p)[id.toString()]!!

    @Test fun idENomiUnici() {
        assertEquals(list.size, list.map { it.id }.toSet().size)
        for (b in list.map { it.block }.toSet()) {
            val names = list.filter { it.block == b }.map { it.name }
            assertEquals("nomi doppi nel blocco $b", names.size, names.toSet().size)
        }
    }

    @Test fun parametriEsattamenteQuelliDelBlocco() {
        for (p in list) {
            assertEquals(PresetKind.EFFECT, p.kind)
            assertTrue(p.block in Block.DEFAULT_ORDER)
            val d = Blocks.def(p.block)
            assertEquals(p.name, (d.params - d.onParam).map { it.toString() }.toSet(), params(p).keys)
            assertFalse("${p.name}: l'interruttore non va salvato", params(p).containsKey(d.onParam.toString()))
            assertTrue(params(p).values.all { it.isFinite() })
        }
    }

    @Test fun tempiDelayCoerentiConBpmESuddivisione() {
        for (p in list.filter { it.block == Block.DELAY }) {
            val bpm = v(p, Param.DELAY_BPM)
            if (bpm <= 0.0) continue
            val f = Choices.delaySubdivFactor[v(p, Param.DELAY_SUBDIV).toInt()]
            assertEquals(p.name, 60000.0 / bpm * f, v(p, Param.DELAY_TIME_MS), 1.5)
        }
    }

    @Test fun copertureRichieste() {
        val delays = list.filter { it.block == Block.DELAY }
        assertTrue(delays.any { it.id.contains("edge") })
        assertTrue(delays.any { it.id.contains("gilmour") })
        assertTrue(delays.any { v(it, Param.DELAY_DUCK) >= 0.5 })
        val cho = list.filter { it.block == Block.CHORUS }.map { v(it, Param.CHORUS_MODE).toInt() }.toSet()
        assertEquals(setOf(0, 1, 2), cho)
        assertEquals(setOf(0, 1, 2, 3), list.filter { it.block == Block.PHASER }.map { v(it, Param.PHASER_STAGES).toInt() }.toSet())
        assertEquals(setOf(0, 1, 2), list.filter { it.block == Block.COMP }.map { v(it, Param.COMP_MODE).toInt() }.toSet())
        val trem = list.filter { it.block == Block.TREMOLO }
        assertEquals(setOf(0, 1, 2), trem.map { v(it, Param.TREMOLO_MODE).toInt() }.toSet())
        assertEquals((0..6).toSet(), trem.map { v(it, Param.TREMOLO_WAVE).toInt() }.toSet())
        assertTrue(trem.all { v(it, Param.TREMOLO_RATE_HZ) in 0.1..20.0 && v(it, Param.TREMOLO_DEPTH) in 0.0..1.0 })
        val eqp = list.filter { it.block == Block.EQ && v(it, Param.EQ_MODE) == 1.0 }
        assertTrue(eqp.size >= 8)
        assertTrue(eqp.all { v(it, Param.EQ_P1_Q) in 0.2..12.0 && v(it, Param.EQ_P2_Q) in 0.2..12.0 && v(it, Param.EQ_LEVEL_DB) in -12.0..12.0 })
        assertTrue(list.filter { it.block == Block.EQ }.any { v(it, Param.EQ_MODE) == 0.0 })
        val pit = list.filter { it.block == Block.PITCH }
        assertEquals((0..4).toSet(), pit.map { v(it, Param.PITCH_MODE).toInt() }.toSet())
        assertTrue(pit.all { v(it, Param.PITCH_SHIFT) in -24.0..24.0 && v(it, Param.PITCH_DETUNE) in -50.0..50.0 })
        // Poly: Q 0…1, i quattro percorsi del pulito, nessun nome di prodotto nei titoli
        val poly = pit.filter { v(it, Param.PITCH_MODE) == 0.0 }
        assertTrue(poly.size >= 8)
        assertTrue(poly.all { v(it, Param.PITCH_Q) in 0.0..1.0 && v(it, Param.PITCH_DRY_FX) in 0.0..3.0 })
        assertTrue(poly.any { v(it, Param.PITCH_Q) > 0.5 } && poly.any { v(it, Param.PITCH_DRY_FX) > 0.0 })
        assertTrue(list.none { it.name.contains("POG", ignoreCase = true) })
        val wah = list.filter { it.block == Block.WAH }
        assertEquals(setOf(0, 1, 2), wah.map { v(it, Param.WAH_MODE).toInt() }.toSet())
        assertEquals(setOf(0, 1, 2), wah.map { v(it, Param.WAH_TYPE).toInt() }.toSet())
        assertEquals(setOf(0, 1), wah.map { v(it, Param.WAH_DIRECTION).toInt() }.toSet())
        assertEquals(setOf(0, 1), wah.map { v(it, Param.WAH_VOICE).toInt() }.toSet()) // chitarra e basso
        // giù: la partenza dev'essere in alto, altrimenti il filtro sbatte sul fondo
        assertTrue(wah.filter { v(it, Param.WAH_DIRECTION) == 1.0 }.all { v(it, Param.WAH_FREQ) >= 0.6 })
        // rotary: le tre velocità, i due rotori da soli, valori nei limiti delle manopole
        val rot = list.filter { it.block == Block.ROTARY }
        assertEquals(setOf(0, 1, 2), rot.map { v(it, Param.ROTARY_SPEED).toInt() }.toSet())
        assertTrue(rot.any { v(it, Param.ROTARY_BALANCE) == 0.0 } && rot.any { v(it, Param.ROTARY_BALANCE) == 1.0 })
        assertTrue(rot.all { v(it, Param.ROTARY_DRIVE) in 0.0..1.0 && v(it, Param.ROTARY_VOLUME_DB) in -24.0..12.0 })
        // pad: i tre modi, un Latch che sostituisce e uno a strati, uno senza pulito, Gliss, Memoria; valori nei limiti
        val pad = list.filter { it.block == Block.PAD }
        assertEquals(setOf(0, 1, 2), pad.map { v(it, Param.PAD_MODE).toInt() }.toSet())
        assertTrue(pad.any { v(it, Param.PAD_MODE) == 0.0 && v(it, Param.PAD_SPEED) == 0.0 })
        assertTrue(pad.any { v(it, Param.PAD_MODE) == 0.0 && v(it, Param.PAD_SPEED) >= 0.5 })
        assertTrue(pad.any { v(it, Param.PAD_DRY_DB) <= -60.0 })
        assertTrue(pad.any { v(it, Param.PAD_GLISS) > 0.0 } && pad.any { v(it, Param.PAD_MEMORY) > 0.0 })
        assertTrue(pad.all { v(it, Param.PAD_DRY_DB) in -60.0..0.0 && v(it, Param.PAD_EFFECT_DB) in -60.0..6.0 })
        // Effetto (7z21): il Latch che sostituisce eredita il predefinito (−9 dB, picco alla pressione entro +3 dB); in Auto il
        // congelato è la voce principale e resta a 0 dB
        val effDefault = Param.DEFAULTS[Param.PAD_EFFECT_DB].toDouble()
        assertTrue(pad.filter { v(it, Param.PAD_MODE) == 0.0 && v(it, Param.PAD_SPEED) == 0.0 && v(it, Param.PAD_MEMORY) == 0.0 }
            .all { v(it, Param.PAD_EFFECT_DB) == effDefault })
        assertTrue(pad.filter { v(it, Param.PAD_MODE) == 2.0 }.all { v(it, Param.PAD_EFFECT_DB) == 0.0 })
        // in Latch e Moment con il pulito pieno nessun preset sopra −6 dB: il picco alla pressione tornerebbe sopra +3 dB
        assertTrue(pad.filter { v(it, Param.PAD_MODE) != 2.0 && v(it, Param.PAD_DRY_DB) == 0.0 }.all { v(it, Param.PAD_EFFECT_DB) <= -6.0 })
        for (id in listOf(Param.PAD_SPEED, Param.PAD_GLISS, Param.PAD_SENS, Param.PAD_MEMORY, Param.PAD_CHARACTER, Param.PAD_TONE))
            assertTrue(pad.all { v(it, id) in 0.0..1.0 })
    }

    @Test fun sopravvivonoAlSalvataggioJson() {
        for (p in list) {
            @Suppress("UNCHECKED_CAST")
            val back = Preset.fromJson(MiniJson.parse(MiniJson.write(p.toJson())) as Map<String, Any?>)!!
            assertEquals(p.id, back.id)
            assertEquals(p.block, back.block)
            assertEquals(params(p).size, (back.data["params"] as Map<*, *>).size)
        }
    }

    /** Le copie installate e mai toccate dei vecchi «POG · …» diventano «Poly · …»; quelle modificate restano com'erano. */
    @Test
    fun vecchiPresetPogIntattiSiAggiornano() {
        val oldParams = (Param.PITCH_ON + 1..Param.PITCH_SHIFT_MIX)
        fun stored(name: String, values: Map<Int, Float>): Preset {
            val params = LinkedHashMap<String, Any?>()
            for (id in oldParams) params[id.toString()] = (values[id] ?: Param.DEFAULTS[id]).toDouble()
            return Preset("fx-pit-pog-12", PresetKind.EFFECT, name, Block.PITCH, linkedMapOf("params" to params))
        }
        val v12 = mapOf(Param.PITCH_MODE to 0f, Param.PITCH_DRY to 1f, Param.PITCH_P1 to 0.5f, Param.PITCH_DETUNE to 8f, Param.PITCH_FILTER to 0.8f)
        val up = FactoryEffects.upgraded(stored("POG · 12 corde (+1 ottava)", v12))
        assertNotNull(up)
        assertEquals("Poly · 12-string (+1 octave)", up!!.name)
        val p = up.data["params"] as Map<*, *>
        assertEquals(Blocks.def(Block.PITCH).params.size - 1, p.size)   // con Q e percorso del pulito
        assertEquals(7.0, (p[Param.PITCH_DETUNE.toString()] as Number).toDouble(), 1e-9)
        // modificata dall'utente (un valore o il nome): non si tocca
        assertNull(FactoryEffects.upgraded(stored("POG · 12 corde (+1 ottava)", v12 + (Param.PITCH_P1 to 0.7f))))
        assertNull(FactoryEffects.upgraded(stored("Il mio 12 corde", v12)))
        // un preset di serie che non è cambiato: niente da fare
        assertNull(FactoryEffects.upgraded(FactoryEffects.presets().first { it.id == "fx-dly-edge" }))
        assertTrue(FactoryEffects.upgradableIds.all { id -> FactoryEffects.ids.contains(id) })
    }
}
