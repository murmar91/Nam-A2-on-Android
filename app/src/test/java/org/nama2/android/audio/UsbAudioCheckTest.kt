package org.nama2.android.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Schede USB collegate ma non offerte da Android come scheda audio: riconoscimento dai descrittori. */
class UsbAudioCheckTest {
    // UAC2 con ingresso e uscita: controllo + streaming (alt 0 senza endpoint, alt 1 con endpoint)
    private val evo8 = UsbInfo("EVO8", 0x2708, 0x0006, listOf(
        UsbIface(1, 1, 0x20, 1, 0),
        UsbIface(1, 2, 0x20, 0, 0), UsbIface(1, 2, 0x20, 0, 1),
        UsbIface(1, 2, 0x20, 0, 0), UsbIface(1, 2, 0x20, 1, 0),
        UsbIface(3, 0, 0, 1, 0), // HID
    ))
    private val uac1 = UsbInfo("H4", 0x1686, 0x01e9, listOf(UsbIface(1, 1, 0, 0, 0), UsbIface(1, 2, 0, 1, 0), UsbIface(1, 2, 0, 0, 1)))
    private val midi = UsbInfo("Pedaliera", 0x1, 0x2, listOf(UsbIface(1, 1, 0, 0, 0), UsbIface(1, 3, 0, 1, 1)))
    private val vendor = UsbInfo("Scheda", 0x3, 0x4, listOf(UsbIface(0xFF, 0, 0, 2, 2)))
    private val hub = UsbInfo("Hub", 0x5, 0x6, listOf(UsbIface(9, 0, 0, 1, 0)))

    @Test
    fun riconoscimento() {
        assertTrue(UsbAudioCheck.isAudio(evo8))
        assertEquals(2, UsbAudioCheck.uacVersion(evo8))
        assertTrue(UsbAudioCheck.hasCapture(evo8) && UsbAudioCheck.hasPlayback(evo8))
        assertEquals(1, UsbAudioCheck.uacVersion(uac1))
        assertFalse(UsbAudioCheck.isAudio(midi))
        assertTrue(UsbAudioCheck.isMidiOnly(midi))
        assertTrue(UsbAudioCheck.vendorOnly(vendor))
        assertFalse(UsbAudioCheck.vendorOnly(hub))
    }

    @Test
    fun schedaRegistrataNessunProblema() {
        assertEquals(UsbProblem.NONE, UsbAudioCheck.check(listOf(evo8), true, false).first)
    }

    @Test
    fun schedaNonRegistrata() {
        val (p, d) = UsbAudioCheck.check(listOf(hub, evo8), false, false)
        assertEquals(UsbProblem.NOT_REGISTERED, p)
        assertEquals("EVO8", d?.name)
        assertEquals(UsbProblem.NOT_REGISTERED, UsbAudioCheck.check(listOf(evo8), false, null).first) // impostazione non leggibile
    }

    @Test
    fun routingUsbDisattivato() {
        assertEquals(UsbProblem.ROUTING_DISABLED, UsbAudioCheck.check(listOf(uac1), false, true).first)
    }

    @Test
    fun modalitaDelProduttoreOMidiOAltro() {
        assertEquals(UsbProblem.VENDOR_MODE, UsbAudioCheck.check(listOf(vendor), false, false).first)
        assertEquals(UsbProblem.NONE, UsbAudioCheck.check(listOf(midi, hub), false, false).first)
        assertEquals(UsbProblem.NONE, UsbAudioCheck.check(emptyList(), false, false).first)
    }

    @Test
    fun descrizionePerIlRapporto() {
        assertEquals("EVO8 [2708:0006] audio UAC2, ingresso, uscita", UsbAudioCheck.describe(evo8))
        assertEquals("Pedaliera [0001:0002] solo MIDI", UsbAudioCheck.describe(midi))
    }
}
