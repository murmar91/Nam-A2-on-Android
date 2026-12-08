package org.nama2.android

import org.nama2.android.rig.PnamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PnamInfoTest {
    private val king = """{"parametric":true,"name":"Analogman King Of Tone","gearType":"pedal","hasLite":true,"lite":true,
        "sampleRate":48000,"hasLoudness":true,"loudnessDb":-20.5,
        "controls":[{"name":"Drive","min":0,"max":10,"default":5,"positions":[]},
                    {"name":"Tone","min":0,"max":10,"default":5,"positions":[]},
                    {"name":"Volume","min":0,"max":10,"default":5,"positions":[]}]}"""

    @Test fun riconosceDaSoloITreControlli() {
        val i = PnamInfo.parse(king)!!
        assertEquals(3, i.controls.size)
        assertTrue(i.multi)
        assertEquals(listOf("Drive", "Tone", "Volume"), i.controls.map { it.name })
        assertTrue(i.hasLite && i.lite)
        assertFalse(i.controls[0].isSwitch)
    }

    @Test fun interruttoreConPosizioni() {
        val i = PnamInfo.parse("""{"parametric":true,"name":"x","controls":[
            {"name":"Voice","min":0,"max":2,"default":1,"positions":["Normal","Bright","Dark"]}]}""")!!
        assertEquals(1, i.controls.size)
        assertFalse(i.multi)
        assertTrue(i.controls[0].isSwitch)
        assertEquals(3, i.controls[0].positions.size)
    }

    @Test fun nonParametricoENonValido() {
        assertNull(PnamInfo.parse("{}"))
        assertNull(PnamInfo.parse("""{"architecture":"WaveNet","slimmable":true}"""))
        assertNull(PnamInfo.parse("non json"))
        assertNull(PnamInfo.parse(""))
    }

    @Test fun controlliOltreIlMassimoEIntervalliNonValidiScartati() {
        val many = (0 until 15).joinToString(",") { """{"name":"K$it","min":0,"max":10,"default":5}""" }
        assertEquals(Param.PNAM_MAX_CONTROLS, PnamInfo.parse("""{"parametric":true,"controls":[$many]}""")!!.controls.size)
        val bad = PnamInfo.parse("""{"parametric":true,"controls":[{"name":"A","min":5,"max":5,"default":5},{"name":"B","min":0,"max":1,"default":9}]}""")!!
        assertEquals(1, bad.controls.size)
        assertEquals(1f, bad.controls[0].default) // predefinito fuori limiti → portato dentro
    }

    @Test fun valoriInizialiTengonoIVecchiSoloSeValidi() {
        val cs = PnamInfo.parse(king)!!.controls
        assertEquals(listOf(5f, 5f, 5f), PnamInfo.initialValues(cs, null))
        assertEquals(listOf(7f, 5f, 2f), PnamInfo.initialValues(cs, listOf(7f, 99f, 2f)))
        val sw = PnamInfo.parse("""{"parametric":true,"controls":[{"name":"V","min":0,"max":2,"default":1,"positions":["a","b","c"]}]}""")!!.controls
        assertEquals(listOf(2f), PnamInfo.initialValues(sw, listOf(1.6f)))
    }

    @Test fun indiciDeiControlliSonoContigui() {
        assertEquals(Param.PNAM_AMP1_C0, Param.pnamControl(0, 0))
        assertEquals(Param.PNAM_AMP2_C0, Param.pnamControl(1, 0))
        assertEquals(Param.PNAM_FX_C0, Param.pnamControl(2, 0))
        assertEquals(Param.PNAM_FX_C11, Param.pnamControl(2, 11))
    }
}
