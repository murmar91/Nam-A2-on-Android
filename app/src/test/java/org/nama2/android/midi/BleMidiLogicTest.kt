package org.nama2.android.midi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Elenco dei dispositivi Bluetooth LE della pagina MIDI, testi del registro, limite delle ricerche (logica pura). */
class BleMidiLogicTest {
    private val a1 = "AA:BB:CC:DD:EE:01"
    private val a2 = "AA:BB:CC:DD:EE:02"
    private val a3 = "AA:BB:CC:DD:EE:03"
    private val a4 = "AA:BB:CC:DD:EE:04"

    @Test
    fun nomiDaPedaliera() {
        assertTrue(BleMidiLogic.looksLikeController("FootCtrl"))
        assertTrue(BleMidiLogic.looksLikeController("M-VAVE Chocolate"))
        assertTrue(BleMidiLogic.looksLikeController("BLE MIDI 3F"))
        assertTrue(BleMidiLogic.looksLikeController("AIRSTEP"))
        assertFalse(BleMidiLogic.looksLikeController("Galaxy Buds2"))
        assertFalse(BleMidiLogic.looksLikeController("[TV] Samsung"))
    }

    @Test
    fun nomeVeroVinceSuIndirizzo() {
        assertEquals("FootCtrl", BleMidiLogic.betterName(a1, "FootCtrl", a1))
        assertEquals("FootCtrl", BleMidiLogic.betterName("", " FootCtrl ", a1))
        // fra due nomi veri resta il primo: la riga non cambia nome mentre la si guarda
        assertEquals("FootCtrl", BleMidiLogic.betterName("FootCtrl", "Altro", a1))
        assertEquals("FootCtrl", BleMidiLogic.betterName("FootCtrl", null, a1))
        assertEquals(a1, BleMidiLogic.betterName(a1, a1.lowercase(), a1))
        assertEquals(a1, BleMidiLogic.betterName(a1, "  ", a1))
    }

    @Test
    fun avvistamentiUniti() {
        val bonded = BleMidiDevice("FootCtrl", a1, bonded = true, order = 3)
        val scan = BleMidiDevice(a1, a1, midi = true, rssi = -60)
        val m = BleMidiLogic.merge(bonded, scan)
        assertEquals("FootCtrl", m.name)
        assertTrue(m.midi && m.bonded && !m.linked)
        assertEquals(-60, m.rssi)
        assertEquals(3, m.order) // l'ordine resta quello del primo avvistamento
        assertEquals(-60, BleMidiLogic.merge(m, BleMidiDevice(a1, a1)).rssi) // un avvistamento senza segnale non lo cancella
        assertEquals(scan, BleMidiLogic.merge(null, scan))
    }

    @Test
    fun elencoMidiPoiAssociatiPoiAltri() {
        val list = listOf(
            BleMidiDevice("Cuffie", a1, order = 0),
            BleMidiDevice("Orologio", a2, bonded = true, order = 1),
            BleMidiDevice("FootCtrl", a3, midi = true, order = 2),
            BleMidiDevice("Pedal X", a4, order = 3),
        )
        val s = BleMidiLogic.sorted(list)
        assertEquals(listOf(a3, a2, a4, a1), s.map { it.address })
        assertEquals(listOf(true, true, false, false), s.map { it.primary })
    }

    @Test
    fun altriLimitatiMaiPrimari() {
        val others = (0 until 20).map { BleMidiDevice("Disp $it", "AA:BB:CC:DD:EE:%02X".format(it + 16), order = it) }
        val bonded = (0 until 10).map { BleMidiDevice("Assoc $it", "AA:BB:CC:DD:FF:%02X".format(it + 16), bonded = true, order = 100 + it) }
        val s = BleMidiLogic.sorted(others + bonded, maxOthers = 8)
        assertEquals(10 + 8, s.size)
        assertEquals(10, s.count { it.primary }) // associati e MIDI non si tagliano mai
        assertEquals((0 until 8).map { "Disp $it" }, s.filter { !it.primary }.map { it.name }) // ordine di arrivo
    }

    @Test
    fun indirizzoAccorciato() {
        assertEquals("…:EE:01", BleMidiLogic.mask(a1))
        assertEquals("strano", BleMidiLogic.mask("strano"))
    }

    @Test
    fun registroSenzaNomiDegliAltri() {
        val other = BleMidiLogic.describeForLog(BleMidiDevice("Cuffie di Mario", a1, rssi = -70))
        assertFalse(other.contains("Mario"))
        assertTrue(other.contains("…:EE:01") && other.contains("-70 dBm"))
        val pedal = BleMidiLogic.describeForLog(BleMidiDevice("FootCtrl", a2, midi = true, bonded = true))
        assertTrue(pedal.contains("«FootCtrl»") && pedal.contains("MIDI+associato") && pedal.contains("non visto"))
        val sum = BleMidiLogic.scanSummary(
            listOf(BleMidiDevice("FootCtrl", a2, midi = true, rssi = -55), BleMidiDevice("Cuffie di Mario", a1, rssi = -70)),
            unnamed = 4, seconds = 12,
        )
        assertTrue(sum, sum.startsWith("ricerca finita in 12 s: MIDI 1"))
        assertTrue(sum, sum.contains("altri con nome 1") && sum.contains("senza nome 4"))
        assertFalse(sum, sum.contains("Mario"))
    }

    @Test
    fun serviziAbbreviati() {
        assertEquals("MIDI", BleMidiLogic.shortUuid(BleMidiLogic.MIDI_SERVICE))
        assertEquals("180A", BleMidiLogic.shortUuid(UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")))
        assertEquals("7772E5DB…", BleMidiLogic.shortUuid(BleMidiLogic.MIDI_IO))
    }

    @Test
    fun testiDegliEsiti() {
        assertTrue(BleMidiLogic.gattStatusText(133).contains("133"))
        assertTrue(BleMidiLogic.gattStatusText(BleMidiLogic.ERR_TIMEOUT).contains("15 s"))
        assertEquals("stato 999", BleMidiLogic.gattStatusText(999))
        assertTrue(BleMidiLogic.scanErrorText(6).contains("frequenti"))
    }

    @Test
    fun limiteDelleRicerche() {
        val t = BleMidiLogic.ScanThrottle(max = 5, windowMs = 30_000)
        for (i in 0 until 5) {
            assertEquals(0L, t.waitMs(i * 1000L))
            t.record(i * 1000L)
        }
        // la sesta entro 30 s dalla prima va rimandata fino a quando la prima esce dalla finestra
        assertEquals(25_000L, t.waitMs(5_000L))
        assertEquals(1L, t.waitMs(29_999L))
        assertEquals(0L, t.waitMs(30_000L))
        t.record(30_000L)
        assertEquals(1_000L, t.waitMs(30_000L)) // ora le ultime cinque partono da 1 s
    }
}
