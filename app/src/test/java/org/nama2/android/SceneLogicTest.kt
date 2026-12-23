package org.nama2.android

import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.Rig
import org.nama2.android.rig.RigHost
import org.nama2.android.rig.SceneSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scene dentro il preset (2/12): logica pura, come la usa MainActivity. */
class SceneLogicTest {
    private val d = Param.DEFAULTS

    /** Come MainActivity: ogni valore scritto nel motore passa dalle scene ([SceneSet.note]). */
    private class Host : RigHost {
        val p = Param.DEFAULTS.copyOf()
        val scenes = SceneSet().also { s -> s.reset { Param.DEFAULTS[it] } }
        /** Modifica dell'utente in corso: con «tutte le scene» vale per tutte. */
        var editing = false
        var order: List<Int> = Block.DEFAULT_ORDER
        var models: List<Map<String, Any?>> = listOf(mapOf("slot" to 0, "uri" to "content://a", "name" to "Ampli.nam", "full" to false))
        var applied: List<Map<String, Any?>>? = null
        override fun param(id: Int) = p[id]
        override fun setParamRaw(id: Int, value: Float) { p[id] = value; scenes.note(id, value, editing && scenes.editAll) }
        override fun currentOrder() = order
        override fun applyOrder(order: List<Int>) { this.order = order }
        override fun modelsSnapshot() = models
        override fun applyModels(models: List<Map<String, Any?>>) { applied = models }

        /** Manopola o interruttore toccati dall'utente. */
        fun edit(id: Int, v: Float) { editing = true; setParamRaw(id, v); editing = false }
        fun select(i: Int, keep: Set<Int> = emptySet()): Int {
            val ch = scenes.select(i, { p[it] }, keep)!!
            ch.forEach { (id, v) -> setParamRaw(id, v) }
            return ch.size
        }
        fun add() = scenes.add { p[it] }
        fun remove(i: Int) = scenes.remove(i, { p[it] })?.onEach { (id, v) -> setParamRaw(id, v) }
    }

    private fun flip(id: Int) = if (Param.DEFAULTS[id] > 0.5f) 0f else 1f

    @Test fun ogniScenaRicordaQualsiasiParametro() {
        val h = Host()
        assertEquals(1, h.add())
        val pnam = Param.pnamControl(0, 2)
        h.edit(Param.DRIVE_ON, flip(Param.DRIVE_ON))
        h.edit(Param.MASTER_DB, 3f)
        h.edit(Param.DELAY_MIX, 0.6f)
        h.edit(pnam, 0.8f)
        h.edit(Param.AMP_ROUTING, flip(Param.AMP_ROUTING))
        // tornando alla prima: solo i 5 valori cambiati, ai valori della prima
        assertEquals(5, h.select(0))
        for (id in listOf(Param.DRIVE_ON, Param.MASTER_DB, Param.DELAY_MIX, pnam, Param.AMP_ROUTING)) assertEquals(d[id], h.p[id])
        // e la seconda si ritrova come la si era lasciata
        assertEquals(5, h.select(1))
        assertEquals(flip(Param.DRIVE_ON), h.p[Param.DRIVE_ON])
        assertEquals(3f, h.p[Param.MASTER_DB])
        assertEquals(0.8f, h.p[pnam])
        // la stessa scena di nuovo: niente da scrivere
        assertEquals(0, h.select(1))
        assertNull(h.scenes.select(5, { h.p[it] }))
        assertEquals(1, h.scenes.active)
    }

    @Test fun leModificheValgonoPerLaScenaOPerTutte() {
        val h = Host()
        h.add()
        h.edit(Param.REVERB_MIX, 0.5f)
        assertEquals(d[Param.REVERB_MIX], h.scenes.scenes[0].value(Param.REVERB_MIX))
        assertEquals(0.5f, h.scenes.scenes[1].value(Param.REVERB_MIX))
        // «tutte le scene»: anche la prima
        h.scenes.editAll = true
        h.edit(Param.EQ_BASS_DB, 4f)
        assertTrue(h.scenes.scenes.all { it.value(Param.EQ_BASS_DB) == 4f })
        // ma un valore scritto da una scena o da un preset (non dall'utente) resta nella scena attiva
        h.setParamRaw(Param.CHORUS_MIX, 0.3f)
        assertEquals(d[Param.CHORUS_MIX], h.scenes.scenes[0].value(Param.CHORUS_MIX))
        h.scenes.editAll = false
        // ingresso e normalizzazione sono la taratura dello strumento: uguali in tutte, sempre
        assertTrue(h.scenes.note(Param.INPUT_GAIN_DB, 6f))
        h.edit(Param.AMP_NORMALIZE, flip(Param.AMP_NORMALIZE))
        assertTrue(h.scenes.scenes.all { it.value(Param.INPUT_GAIN_DB) == 6f && it.value(Param.AMP_NORMALIZE) == flip(Param.AMP_NORMALIZE) })
        h.p[Param.INPUT_GAIN_DB] = 6f
        assertEquals(2, h.select(0)) // riverbero e chorus: l'ingresso non cambia con la scena
    }

    /** L'ingresso è la taratura dello strumento: un preset che non lo dice (mattfig pack, 7z53) lo lascia com'è, scene comprese. */
    @Test fun presetSenzaIngressoLasciaLaTaratura() {
        val h = Host()
        h.edit(Param.INPUT_GAIN_DB, 5f)
        fun preset(params: Map<String, Any?>) = Preset("x", PresetKind.GLOBAL, "x", -1, mapOf("params" to params, "order" to Block.DEFAULT_ORDER))
        Rig(h).apply(preset(mapOf(Param.MASTER_DB.toString() to -3.0)), h.scenes)
        assertEquals(5f, h.p[Param.INPUT_GAIN_DB])
        assertEquals(-3f, h.p[Param.MASTER_DB])
        assertTrue(h.scenes.scenes.all { it.value(Param.INPUT_GAIN_DB) == 5f })
        // uno salvato dall'utente ha il suo ingresso e lo porta con sé
        Rig(h).apply(preset(mapOf(Param.INPUT_GAIN_DB.toString() to 2.0)), h.scenes)
        assertEquals(2f, h.p[Param.INPUT_GAIN_DB])
        assertTrue(h.scenes.scenes.all { it.value(Param.INPUT_GAIN_DB) == 2f })
    }

    @Test fun ilTempoBattutoRestaCambiandoScena() {
        val h = Host()
        // scena 1: delay a tempo, 1/4 a 120
        h.edit(Param.DELAY_BPM, 120f); h.edit(Param.DELAY_SUBDIV, 0f); h.edit(Param.DELAY_TIME_MS, 500f)
        // scena 2: stesso tempo, 1/8 puntato
        h.add(); h.edit(Param.DELAY_SUBDIV, 1f); h.edit(Param.DELAY_TIME_MS, Choices.delayTimeMs(120f, 1))
        // scena 3: tempo libero
        h.add(); h.edit(Param.DELAY_BPM, 0f); h.edit(Param.DELAY_TIME_MS, 333f)
        h.select(0)
        // tap tempo nella scena 1: 90 BPM
        h.edit(Param.DELAY_BPM, 90f); h.edit(Param.DELAY_TIME_MS, Choices.delayTimeMs(90f, 0))
        h.select(1)
        assertEquals(90f, h.p[Param.DELAY_BPM])
        assertEquals(500f, h.p[Param.DELAY_TIME_MS], 0.01f) // 60000 / 90 × 0,75
        // la scena a tempo libero tiene il suo
        h.select(2)
        assertEquals(0f, h.p[Param.DELAY_BPM]); assertEquals(333f, h.p[Param.DELAY_TIME_MS])
        // da tempo libero si torna al tempo che la scena 2 ricorda (battuto prima)
        h.select(1)
        assertEquals(90f, h.p[Param.DELAY_BPM]); assertEquals(500f, h.p[Param.DELAY_TIME_MS], 0.01f)
    }

    @Test fun ilPedaleDEspressioneComandaLui() {
        val h = Host()
        h.edit(Param.DELAY_MIX, 0.2f)
        h.add(); h.edit(Param.DELAY_MIX, 0.6f)
        h.select(0)
        h.setParamRaw(Param.DELAY_MIX, 0.9f) // il piede
        val ch = h.scenes.select(1, { h.p[it] }, keep = setOf(Param.DELAY_MIX))!!
        assertTrue(ch.none { it.first == Param.DELAY_MIX })
        assertEquals(0.9f, h.scenes.scenes[1].value(Param.DELAY_MIX)) // la scena attiva resta uguale a ciò che si sente
    }

    @Test fun presetConLeScene() {
        val h = Host()
        val r = Rig(h)
        h.add()
        h.edit(Param.DRIVE_ON, flip(Param.DRIVE_ON)); h.edit(Param.MASTER_DB, 4f)
        h.scenes.edit(1, "  Assolo  ", 9)
        val p = r.capture(PresetKind.GLOBAL, "Brano", scenes = h.scenes) // adesso si sente la scena 2
        // «params» = la prima scena, quella di partenza
        val params = p.data["params"] as Map<*, *>
        assertEquals(d[Param.DRIVE_ON].toDouble(), params[Param.DRIVE_ON.toString()])
        assertEquals(d[Param.MASTER_DB].toDouble(), params[Param.MASTER_DB.toString()])
        val sc = p.data["scenes"] as List<*>
        assertEquals(2, sc.size)
        // la seconda porta solo ciò che cambia
        assertEquals(setOf(Param.DRIVE_ON.toString(), Param.MASTER_DB.toString()), ((sc[1] as Map<*, *>)["p"] as Map<*, *>).keys)
        // andata e ritorno in JSON, poi in un'altra app
        @Suppress("UNCHECKED_CAST")
        val back = Preset.fromJson(MiniJson.parse(MiniJson.write(p.toJson())) as Map<String, Any?>)!!
        val h2 = Host()
        val r2 = Rig(h2)
        h2.add(); h2.add(); h2.edit(Param.REVERB_MIX, 0.9f)
        r2.apply(back, h2.scenes)
        assertEquals(2, h2.scenes.size)
        assertEquals(0, h2.scenes.active) // si parte dalla prima
        assertEquals(d[Param.DRIVE_ON], h2.p[Param.DRIVE_ON])
        assertEquals(d[Param.REVERB_MIX], h2.p[Param.REVERB_MIX])
        assertEquals("Assolo", h2.scenes.scenes[1].name)
        assertEquals(1, h2.scenes.scenes[1].color)
        assertNull(h2.scenes.scenes[0].name)
        h2.select(1)
        assertEquals(flip(Param.DRIVE_ON), h2.p[Param.DRIVE_ON])
        assertEquals(4f, h2.p[Param.MASTER_DB])
        assertEquals("content://a", h2.applied!!.single()["uri"]) // i modelli restano del preset
        // un preset senza scene (di serie, o di prima) ne ha una
        r2.apply(Preset("x", PresetKind.GLOBAL, "Vecchio", -1, mapOf("params" to mapOf(Param.MASTER_DB.toString() to 2.0))), h2.scenes)
        assertEquals(1, h2.scenes.size)
        assertEquals(2f, h2.p[Param.MASTER_DB])
        assertEquals(2f, h2.scenes.scenes[0].value(Param.MASTER_DB))
        // senza scene (preset di effetto, chiamate di prima) tutto come prima
        val plain = r.capture(PresetKind.GLOBAL, "Senza")
        assertFalse(plain.data.containsKey("scenes"))
        assertEquals(4.0, (plain.data["params"] as Map<*, *>)[Param.MASTER_DB.toString()])
    }

    @Test fun aggiungereTogliereSpostare() {
        val h = Host()
        h.edit(Param.MASTER_DB, 0f)
        h.add(); h.edit(Param.MASTER_DB, 1f)
        h.add(); h.edit(Param.MASTER_DB, 2f)
        assertEquals(2, h.scenes.active)
        // una scena nuova è la copia di quella che si sente
        assertEquals(3, h.add())
        assertEquals(2f, h.scenes.scenes[3].value(Param.MASTER_DB))
        assertNotNullRemove(h, 3)
        assertEquals(2, h.scenes.active) // tolta quella attiva (l'ultima): si sente quella prima
        // spostata in testa resta la scena attiva
        h.scenes.move(2, 0)
        assertEquals(0, h.scenes.active)
        assertEquals(listOf(2f, 0f, 1f), h.scenes.scenes.map { it.value(Param.MASTER_DB) })
        // tolta la scena attiva: si sente quella che ne prende il posto
        h.remove(0)
        assertEquals(0, h.scenes.active)
        assertEquals(0f, h.p[Param.MASTER_DB])
        // tolta una scena prima di quella attiva: si sente la stessa
        h.select(1)
        assertEquals(emptyList<Pair<Int, Float>>(), h.remove(0))
        assertEquals(0, h.scenes.active)
        assertEquals(1f, h.p[Param.MASTER_DB])
        // l'ultima rimasta non si toglie
        assertNull(h.remove(0))
        // al massimo 8, colori tutti diversi
        repeat(7) { assertTrue(h.add() >= 0) }
        assertEquals(-1, h.add())
        assertEquals(SceneSet.MAX, h.scenes.size)
        assertEquals(SceneSet.MAX, h.scenes.scenes.map { it.color }.toSet().size)
        // nome pulito, vuoto = solo il numero
        h.scenes.edit(2, "  Ritornello con un nome davvero troppo lungo  ", 3)
        assertEquals(SceneSet.NAME_MAX, h.scenes.scenes[2].name!!.length)
        h.scenes.edit(2, "   ", 3)
        assertNull(h.scenes.scenes[2].name)
    }

    private fun assertNotNullRemove(h: Host, i: Int) { assertTrue(h.remove(i) != null) }

    @Test fun statoDiLavoroPerRiaprireLApp() {
        val h = Host()
        h.add(); h.edit(Param.DRIVE_GAIN, 0.7f)
        h.add(); h.edit(Param.DRIVE_GAIN, 0.9f)
        h.select(1)
        h.scenes.editAll = true
        val json = h.scenes.workJson()
        val s = SceneSet()
        assertTrue(s.loadWork(json))
        assertEquals(3, s.size)
        assertEquals(1, s.active)
        assertFalse(s.editAll) // «tutte le scene» non si ricorda: all'avvio si modifica la scena che si sente
        assertEquals(listOf(d[Param.DRIVE_GAIN], 0.7f, 0.9f), s.scenes.map { it.value(Param.DRIVE_GAIN) })
        assertFalse(s.loadWork("non è json"))
        assertFalse(s.loadWork(null))
        assertEquals(3, s.size)
        // stato salvato non allineato ai valori del motore: vince il motore
        s.syncActive { if (it == Param.DRIVE_GAIN) 0.1f else Param.DEFAULTS[it] }
        assertEquals(0.1f, s.scenes[1].value(Param.DRIVE_GAIN))
        assertEquals(0.9f, s.scenes[2].value(Param.DRIVE_GAIN))
    }
}
