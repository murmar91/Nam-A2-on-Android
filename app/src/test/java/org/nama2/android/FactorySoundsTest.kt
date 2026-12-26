package org.nama2.android

import org.nama2.android.rig.Blocks
import org.nama2.android.rig.FactorySounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Il suono di partenza: completo, con il modello incluso nello slot 1. */
class FactorySoundsTest {
    private val uri = "file:///data/user/0/org.nama2.android/files/factory/Amp.nam"

    @Test fun haTuttiIParametriEAccendeIlPrimoAmp() {
        val params = FactorySounds.start(uri).data["params"] as Map<*, *>
        for (id in Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY) assertNotNull("manca $id", params[id.toString()])
        assertEquals(1.0, params[Param.AMP1_ON.toString()] as Double, 0.0)
    }

    @Test fun ilModelloEnelloSlot1() {
        val first = (FactorySounds.start(uri).data["models"] as List<*>)[0] as Map<*, *>
        assertEquals(0, first["slot"])
        assertEquals(uri, first["uri"])
    }
}
