package org.nama2.android.audio

import org.nama2.android.Stat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regole del driver USB dell'app: quando usarlo, frequenza, coda degli URB, dati dal motore. */
class UsbDriverTest {
    @Test
    fun quandoUsarlo() {
        // scheda che Android non registra (Tascam US-20x20): dopo 4 s dal collegamento
        assertFalse(UsbDriver.shouldUse(always = false, androidSeesUsb = false, connectedMs = 1_000))
        assertTrue(UsbDriver.shouldUse(always = false, androidSeesUsb = false, connectedMs = 4_000))
        // scheda che Android vede (Zoom H4n): solo se l'utente l'ha scelto, e allora subito
        assertFalse(UsbDriver.shouldUse(always = false, androidSeesUsb = true, connectedMs = 60_000))
        assertTrue(UsbDriver.shouldUse(always = true, androidSeesUsb = true, connectedMs = 0))
        // «per tutte le schede» vale per quelle con ingressi e uscite: un microfono USB o un DAC restano ad Android...
        assertFalse(UsbDriver.shouldUse(always = true, androidSeesUsb = true, connectedMs = 60_000, duplex = false))
        assertFalse(UsbDriver.shouldUse(always = true, androidSeesUsb = false, connectedMs = 1_000, duplex = false))
        // ...a meno che Android non li registri: allora il driver dell'app è l'unico modo di usarli
        assertTrue(UsbDriver.shouldUse(always = true, androidSeesUsb = false, connectedMs = 4_000, duplex = false))
        assertTrue(UsbDriver.shouldUse(always = false, androidSeesUsb = false, connectedMs = 4_000, duplex = false))
    }

    @Test
    fun ripiegoDopoEnospc() {
        // non per mancanza di spazio: il ripiego resta com'era, nessuna attesa
        assertEquals(true, UsbDriver.fallbackInputVerdict(noRoom = false, waitedMs = 0, flowPercent = 0f, signal = false))
        // Galaxy Tab A8 + Tascam: gli stream di Android si aprono ma l'ingresso non manda niente
        assertNull(UsbDriver.fallbackInputVerdict(noRoom = true, waitedMs = 1_000, flowPercent = 0f, signal = false))
        assertEquals(false, UsbDriver.fallbackInputVerdict(noRoom = true, waitedMs = UsbDriver.FALLBACK_INPUT_WAIT_MS, flowPercent = 0f, signal = false))
        // l'ingresso arriva (anche solo un campione o metà del flusso): si resta col driver di Android
        assertEquals(true, UsbDriver.fallbackInputVerdict(noRoom = true, waitedMs = 500, flowPercent = 98f, signal = false))
        assertEquals(true, UsbDriver.fallbackInputVerdict(noRoom = true, waitedMs = 7_000, flowPercent = 10f, signal = true))
        assertEquals(28, UsbDriver.ENOSPC)
    }

    @Test
    fun frequenza() {
        val tascam = listOf(44100, 48000, 88200, 96000, 176400, 192000)
        assertEquals(48000, UsbDriver.pickRate(tascam, 0))
        assertEquals(44100, UsbDriver.pickRate(tascam, 44100))
        assertEquals(48000, UsbDriver.pickRate(listOf(44100, 48000), 96000)) // scelta che la scheda non ha
        assertEquals(44100, UsbDriver.pickRate(listOf(44100, 88200), 0))     // senza 48 kHz: la più vicina
        assertEquals(96000, UsbDriver.pickRate(listOf(96000, 192000), 0))
        assertEquals(48000, UsbDriver.pickRate(emptyList(), 0))
    }

    @Test
    fun codaDegliUrb() {
        // S24 + Tascam (7/11): 4 ms di coda bastano, 3 no. Più buffer = coda più lunga, URB da 1 ms.
        assertEquals(1000 to 4, UsbDriver.queueFor(bufferAuto = true, bursts = 2, minLatency = false))
        assertEquals(1000 to 4, UsbDriver.queueFor(bufferAuto = false, bursts = 1, minLatency = false))
        assertEquals(1000 to 8, UsbDriver.queueFor(bufferAuto = false, bursts = 3, minLatency = false))
        assertEquals(1000 to 12, UsbDriver.queueFor(bufferAuto = false, bursts = 4, minLatency = false))
        // «Latenza minima»: stessa coda di 4 ms con URB da 0,5 ms
        val (us, n) = UsbDriver.queueFor(bufferAuto = true, bursts = 2, minLatency = true)
        assertEquals(4000, us * n)
        assertEquals(500, us)
    }

    @Test
    fun datiDalMotore() {
        val i = UsbDriver.parseInfo("""{"open":true,"rates":[44100,48000,192000],"inChannels":20,"outChannels":20,"describe":"Scheda 0644:8053"}""")
        assertNotNull(i)
        assertEquals(listOf(44100, 48000, 192000), i!!.rates)
        assertEquals(20, i.inChannels)
        assertEquals("Scheda 0644:8053", i.describe)
        assertNull(UsbDriver.parseInfo("""{"open":false}"""))
        assertNull(UsbDriver.parseInfo("non json"))
        val dev = UsbDriver.virtualDev("US-20x20", i, input = true)
        assertEquals(UsbDriver.ID, dev.id)
        assertTrue(dev.isUsb)
        assertEquals(20, dev.maxChannels)
        assertTrue(dev.name.startsWith("US-20x20 · "))
    }

    @Test
    fun bufferCambiatoAMotoreAcceso() {
        val auto = UsbDriver.queueFor(bufferAuto = true, bursts = 2, minLatency = false)
        val four = UsbDriver.queueFor(bufferAuto = false, bursts = 4, minLatency = false)
        assertTrue(UsbDriver.queueNeedsRestart(four, auto, queueMs = 4f))
        assertTrue(UsbDriver.queueNeedsRestart(UsbDriver.queueFor(bufferAuto = true, bursts = 2, minLatency = true), auto, queueMs = 4f))
        // da Auto a 1 o 2: stessa coda, niente riavvio per niente...
        assertFalse(UsbDriver.queueNeedsRestart(UsbDriver.queueFor(bufferAuto = false, bursts = 1, minLatency = false), auto, queueMs = 4f))
        // ...a meno che il driver non l'avesse allungata dopo un'interruzione
        assertTrue(UsbDriver.queueNeedsRestart(UsbDriver.queueFor(bufferAuto = false, bursts = 1, minLatency = false), auto, queueMs = 10f))
        assertFalse(UsbDriver.queueNeedsRestart(four, four, queueMs = 12f))
    }

    @Test
    fun interruzioniNelRegistro() {
        val log = UsbFlowLog()
        fun stats(gaps: Int, realigns: Int) = FloatArray(Stat.COUNT).also {
            it[Stat.USB_INTERRUPTIONS] = gaps.toFloat()
            it[Stat.USB_LONGEST_GAP_MS] = 21.1f
            it[Stat.USB_REALIGNS] = realigns.toFloat()
            it[Stat.USB_REALIGN_MS] = 12.4f
            it[Stat.USB_QUEUE_START_MS] = 4f
            it[Stat.USB_QUEUE_MS] = if (realigns > 0) 6f else 4f
            it[Stat.LATENCY_MS] = 9.6f
        }
        assertNull(log.line(1_000, stats(0, 0))) // niente da dire
        val first = log.line(2_000, stats(1, 1))
        assertEquals("USB: flusso interrotto 1 volte dall'avvio (la più lunga 21.1 ms), scheda riallineata 1 volte (l'ultima in 12 ms), coda 4.0 -> 6.0 ms, latenza ~9.6 ms", first)
        assertNull(log.line(3_000, stats(1, 1)))
        // tante di fila: al più una riga ogni 5 secondi, con il conto aggiornato
        assertNull(log.line(4_000, stats(7, 1)))
        assertTrue(log.line(7_000, stats(9, 1))!!.contains("interrotto 9 volte"))
        // un telefono in difficoltà: dopo le prime righe, una al minuto
        var n = 2
        for (t in 13_000L..600_000L step 1_000L) if (log.line(t, stats((t / 100).toInt(), 1)) != null) n++
        assertEquals(6 + 9, n)
        // motore riavviato: si ricomincia
        log.reset()
        assertNull(log.line(8_000, stats(0, 0)))
        assertNotNull(log.line(8_100, stats(1, 0)))
    }

    @Test
    fun riavviiAutomatici() {
        val recent = ArrayList<Long>()
        assertTrue(UsbDriver.mayRestart(10_000, recent))
        recent += 10_000L
        assertTrue(UsbDriver.mayRestart(20_000, recent))
        recent += 20_000L
        assertFalse(UsbDriver.mayRestart(30_000, recent)) // due in un minuto bastano
        assertTrue(UsbDriver.mayRestart(70_001, recent))  // il primo è vecchio
        assertEquals(1, recent.size)
    }
}
