package org.nama2.android

import org.nama2.android.rig.MattfigPack
import org.nama2.android.rig.NamGear
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.nama2.android.tone.LibCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MattfigPackTest {
    private val json = """{"version":1,
      "profiles":[{"path":"HW/HW C50 MG 412 - mattfig.nam","folder":"HW","name":"HW C50 MG 412 - mattfig.nam","categories":["guitar","mattfig"]},
                  {"path":"OR120/OR120 Bass LG 810 - mattfig.nam","folder":"OR120","name":"OR120 Bass LG 810 - mattfig.nam","categories":["bass","mattfig"]}],
      "presets":[{"id":"mattfig-01","name":"Pink Floyd","model":"HW/HW C50 MG 412 - mattfig.nam","order":[0,15,2],"params":{"4":1.0,"75":0.0}}]}"""

    @Test fun leggeProfiliETag() {
        val i = MattfigPack.parse(json)!!
        assertEquals(2, i.profiles.size)
        assertEquals(setOf(LibCategory.GUITAR, LibCategory.MATTFIG), i.profiles[0].categories)
        assertEquals(setOf(LibCategory.BASS, LibCategory.MATTFIG), i.profiles[1].categories)
        assertEquals("f:HW/HW C50 MG 412 - mattfig.nam", i.profiles[0].key)
    }

    @Test fun presetGlobaleConIlProfiloNelloSlot1() {
        val i = MattfigPack.parse(json)!!
        val p = MattfigPack.toPreset(i.presets[0], "file:///x.nam", "x.nam")
        assertEquals(PresetKind.GLOBAL, p.kind)
        assertEquals("mattfig-01", p.id)
        assertEquals("p:mattfig-01", i.presets[0].key)
        @Suppress("UNCHECKED_CAST")
        val m = (p.data["models"] as List<Map<String, Any?>>)[0]
        assertEquals(0, m["slot"])
        assertEquals("file:///x.nam", m["uri"])
        assertTrue(p.data.containsKey("params"))
    }

    @Test fun testoNonValidoNonInstallaNulla() {
        assertNull(MattfigPack.parse("non json"))
        assertNull(MattfigPack.parse("""{"presets":[]}"""))
    }

    // ---- il pacchetto vero (scripts/mattfig_pack.py) ----

    private val dir = listOf("src/main/assets", "app/src/main/assets").map { File(it, MattfigPack.ASSET_DIR) }.first { it.isDirectory }
    private val pack = MattfigPack.parse(File(dir, "index.json").readText())!!
    private fun MattfigPack.PackPreset.v(id: Int) = (params[id.toString()] as Number).toDouble()

    /** §7z53: il profilo suona com'è stato catturato; niente prima dell'ampli che ne cambi il livello d'ingresso. */
    @Test fun iPresetNonToccanoIlGainDelProfilo() {
        for (p in pack.presets) {
            for (id in listOf(Param.AMP1_IN_DB, Param.AMP1_OUT_DB, Param.BOOST_ON, Param.DRIVE_ON, Param.PNAM_FX_ON, Param.PITCH_ON, Param.WAH_ON))
                assertEquals("${p.name}: ${id}", 0.0, p.v(id), 0.0)
            val amp = p.order.indexOf(Block.NAM1)
            for (b in listOf(Block.COMP to Param.COMP_ON, Block.EQ to Param.EQ_ON, Block.CHORUS to Param.CHORUS_ON, Block.PHASER to Param.PHASER_ON,
                Block.TREMOLO to Param.TREMOLO_ON, Block.DELAY to Param.DELAY_ON, Block.REVERB to Param.REVERB_ON))
                assertTrue("${p.name}: effetto ${b.first} prima dell'ampli", p.v(b.second) == 0.0 || p.order.indexOf(b.first) > amp)
            assertFalse("${p.name}: l'ingresso è la taratura dell'utente", p.params.containsKey(Param.INPUT_GAIN_DB.toString()))
            assertTrue(p.name, Block.isValid(p.order))
        }
    }

    @Test fun ogniPresetHaUnProfiloConCassaESenzaIr() {
        assertEquals(pack.presets.size, pack.presets.map { it.id }.toSet().size)
        assertEquals(pack.presets.size, pack.presets.map { it.name }.toSet().size)
        for (p in pack.presets) {
            assertTrue(p.name, pack.profiles.any { it.path == p.modelPath })
            assertTrue("${p.name}: profilo senza cassa", NamGear.hasCab(File(dir, p.modelPath).readBytes()))
            assertEquals(p.name, 0.0, p.v(Param.AMP1_IR_ON), 0.0)
        }
    }

    @Test fun tempiDelDelayCoerentiConIlBpm() {
        for (p in pack.presets) {
            val bpm = p.v(Param.DELAY_BPM)
            if (bpm > 0) assertEquals(p.name, 60000.0 / bpm * Choices.delaySubdivFactor[p.v(Param.DELAY_SUBDIV).toInt()], p.v(Param.DELAY_TIME_MS), 1.5)
        }
    }

    /** Una copia installata dalla versione di prima e mai toccata si rinnova; una modificata, rinominata o risalvata no. */
    @Test fun soloLeCopieIntatteSiRinnovano() {
        fun old(p: MattfigPack.PackPreset, name: String = p.previous[0].name, change: Pair<Int, Double>? = null, extra: String? = null): Preset {
            val params = (0 until 185).associate { it.toString() to (p.previous[0].values[it] ?: Param.DEFAULTS[it].toDouble()) }.toMutableMap()
            change?.let { params[it.first.toString()] = it.second }
            val data = linkedMapOf<String, Any?>("params" to params, "order" to p.order, "models" to emptyList<Any>())
            extra?.let { data[it] = emptyMap<String, Any?>() }
            return Preset(p.id, PresetKind.GLOBAL, name, -1, data)
        }
        val changed = pack.presets.filter { it.previous.isNotEmpty() }
        assertEquals(27, changed.size)
        for (p in changed) assertTrue(p.name, p.renews(old(p)))
        val p = changed.first()
        assertFalse(p.renews(old(p, change = Param.DELAY_MIX to 0.9)))
        assertFalse(p.renews(old(p, name = "Il mio Floyd")))
        assertFalse(p.renews(old(p, extra = "typeMem")))
        assertFalse(changed[1].renews(old(p)))
        // la versione di adesso e un preset nuovo non hanno niente da rinnovare
        assertFalse(p.renews(MattfigPack.toPreset(p, "file:///x.nam", "x.nam")))
        val fresh = pack.presets.first { it.previous.isEmpty() }
        assertFalse(fresh.renews(MattfigPack.toPreset(fresh, "file:///x.nam", "x.nam")))
    }
}
