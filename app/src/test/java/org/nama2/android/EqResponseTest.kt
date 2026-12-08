package org.nama2.android

import org.nama2.android.rig.EqResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqResponseTest {
    private val flat = EqResponse.Settings()

    @Test fun piattoDaZeroDb() {
        for (hz in listOf(20f, 100f, 1000f, 8000f, 20000f)) assertEquals(0f, EqResponse.gainDb(flat, hz), 1e-4f)
        assertTrue(EqResponse.curve(flat).all { it == 0f })
    }

    @Test fun campanaDaIlGuadagnoAlCentro() {
        val s = EqResponse.Settings(p1Hz = 800f, p1Db = 9f, p1Q = 2f)
        assertEquals(9f, EqResponse.gainDb(s, 800f), 0.1f)
        assertTrue(EqResponse.gainDb(s, 80f) < 0.5f)
        assertTrue(EqResponse.gainDb(s, 8000f) < 0.5f)
        // più stretta con Q alto
        val stretta = EqResponse.Settings(p1Hz = 800f, p1Db = 9f, p1Q = 8f)
        assertTrue(EqResponse.gainDb(stretta, 1200f) < EqResponse.gainDb(s, 1200f))
    }

    @Test fun shelfFiltriELivello() {
        val s = EqResponse.Settings(lsHz = 150f, lsDb = 6f, hsHz = 4000f, hsDb = -6f, hpfHz = 100f, lpfHz = 8000f)
        assertEquals(-6f, EqResponse.gainDb(EqResponse.Settings(hsHz = 4000f, hsDb = -6f), 18000f), 0.5f)
        assertEquals(6f, EqResponse.gainDb(EqResponse.Settings(lsHz = 150f, lsDb = 6f), 30f), 0.5f)
        assertEquals(-3f, EqResponse.gainDb(EqResponse.Settings(hpfHz = 100f), 100f), 0.2f)   // Butterworth: −3 dB al taglio
        assertEquals(-3f, EqResponse.gainDb(EqResponse.Settings(lpfHz = 8000f), 8000f), 0.2f)
        assertTrue(EqResponse.gainDb(s, 40f) < EqResponse.gainDb(s, 300f))
        assertEquals(4f, EqResponse.gainDb(EqResponse.Settings(levelDb = 4f), 1000f), 1e-4f)
        // sotto le soglie i filtri sono esclusi, come nel motore
        assertEquals(0f, EqResponse.gainDb(EqResponse.Settings(hpfHz = 20f, lpfHz = 20000f), 20f), 1e-4f)
    }
}
