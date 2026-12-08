package org.nama2.android

import org.nama2.android.rig.Blocks
import org.nama2.android.rig.FactorySounds
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** I suoni di serie: preset globali completi, con il modello incluso nello slot 1, che sopravvivono al salvataggio JSON. */
class FactorySoundsTest {
    private val uri = "file:///data/user/0/org.nama2.android/files/factory/Amp.nam"

    @Test fun treSuoniGlobaliConIdDiversi() {
        val l = FactorySounds.presets(uri)
        assertEquals(3, l.size)
        assertEquals(3, l.map { it.id }.toSet().size)
        assertTrue(l.all { it.kind == PresetKind.GLOBAL })
    }

    @Test fun ognunoHaTuttiIParametriEAccendeIlPrimoAmp() {
        for (p in FactorySounds.presets(uri)) {
            @Suppress("UNCHECKED_CAST") val params = p.data["params"] as Map<String, Any?>
            for (id in Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY) assertNotNull("${p.name} manca $id", params[id.toString()])
            assertEquals(1.0, params[Param.AMP1_ON.toString()] as Double, 0.0)
        }
    }

    @Test fun differenzeTraISuoni() {
        val l = FactorySounds.presets(uri)
        fun v(i: Int, id: Int) = ((l[i].data["params"] as Map<*, *>)[id.toString()] as Double)
        assertEquals(0.0, v(0, Param.AMP1_IN_DB), 0.0)
        assertTrue(v(1, Param.AMP1_IN_DB) > v(0, Param.AMP1_IN_DB))
        assertEquals(0.0, v(0, Param.REVERB_ON), 0.0)
        assertEquals(1.0, v(2, Param.REVERB_ON), 0.0)
        assertEquals(1.0, v(2, Param.DELAY_ON), 0.0)
    }

    @Test fun ilModelloEnelloSlot1() {
        val m = FactorySounds.presets(uri)[0].data["models"] as List<*>
        val first = m[0] as Map<*, *>
        assertEquals(0, first["slot"])
        assertEquals(uri, first["uri"])
    }

    @Test fun sopravvivonoAlJson() {
        for (p in FactorySounds.presets(uri)) {
            @Suppress("UNCHECKED_CAST")
            val back = Preset.fromJson(MiniJson.parse(MiniJson.write(p.toJson())) as Map<String, Any?>)
            assertNotNull(back)
            assertEquals(p.name, back!!.name)
            assertEquals(uri, ((back.data["models"] as List<*>)[0] as Map<*, *>)["uri"])
        }
    }
}
