package org.nama2.android

import org.nama2.android.rig.NamGear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamGearTest {
    private fun nam(meta: String) = """{"version":"0.7.0","metadata":{$meta},"architecture":"SlimmableContainer"}""".toByteArray()

    @Test fun cabInclusaSiLeggeDalFile() {
        assertEquals("amp_cab", NamGear.gearType(nam(""""gear_make":"Marshall","gear_type":"amp_cab","loudness":-13.5""")))
        assertTrue(NamGear.hasCab(nam(""""gear_type": "amp_cab"""")))
    }

    @Test fun soloTestataServeLaIr() {
        assertEquals("amp", NamGear.gearType(nam(""""gear_type":"amp"""")))
        assertFalse(NamGear.hasCab(nam(""""gear_type":"amp"""")))
    }

    @Test fun senzaCampoNonSiDecideNulla() {
        assertNull(NamGear.gearType(nam(""""name":"x"""")))
        assertFalse(NamGear.hasCab(nam(""""name":"x"""")))
        assertFalse(NamGear.hasCab(ByteArray(0)))
    }

    @Test fun ilNomeNonConta() {
        // «DI» nel nome ma cassa nei metadati: vale il file
        assertTrue(NamGear.hasCab(nam(""""name":"Fig RMonster MG DI","gear_type":"amp_cab"""")))
    }
}
