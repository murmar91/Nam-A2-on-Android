package org.nama2.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** Elenco dei dispositivi audio: nomi distinti (la scelta si salva per nome). */
class AudioDevicesTest {
    private fun dev(id: Int, name: String) = AudioDev(id, name, false, emptyList(), emptyList())

    @Test
    fun nomiUgualiDiventanoDistinti() {
        val out = AudioDevices.uniqueNames(
            listOf(dev(7, "SM-X205 · Microfono interno"), dev(9, "SM-X205 · Microfono interno"), dev(29, "H4 · USB headset"), dev(11, "SM-X205 · Microfono interno")),
        )
        assertEquals(listOf("SM-X205 · Microfono interno", "SM-X205 · Microfono interno 2", "H4 · USB headset", "SM-X205 · Microfono interno 3"), out.map { it.name })
        assertEquals(listOf(7, 9, 29, 11), out.map { it.id }) // stessi dispositivi, stesso ordine
    }

    @Test
    fun nomiGiaDistintiRestanoUguali() {
        val list = listOf(dev(1, "A"), dev(2, "B"))
        assertEquals(list, AudioDevices.uniqueNames(list))
    }

    private fun usb(vararg r: Int) = AudioDev(1, "H4 · USB", true, r.toList(), emptyList())

    @Test
    fun frequenzaAutomaticaPreferisce48() {
        assertEquals(48000, AudioDevices.pickRate(48000, usb(48000, 44100), usb(48000, 44100)))
    }

    @Test
    fun sceltaUtente441VieneRispettata() {
        assertEquals(44100, AudioDevices.pickRate(48000, usb(48000, 44100), usb(48000, 44100), 44100))
    }

    @Test
    fun sceltaNonSupportataTornaAutomatico() {
        assertEquals(44100, AudioDevices.pickRate(48000, usb(44100), usb(44100), 48000))
        assertEquals(48000, AudioDevices.pickRate(48000, usb(48000), usb(48000), 44100))
    }
}

/** Tipi di dispositivo (dock, sconosciuti, alta latenza) e canali da aprire per IN3/IN4. */
class AudioDeviceTypesTest {
    @Test
    fun dockUsbEsconoCome_schedaUsb() {
        org.junit.Assert.assertTrue(DeviceTypes.DOCK in DeviceTypes.USB)
        org.junit.Assert.assertTrue(DeviceTypes.usable(DeviceTypes.DOCK, input = false))
        org.junit.Assert.assertEquals(0, DeviceTypes.rank(DeviceTypes.DOCK))
    }

    @Test
    fun tipiNuoviOSconosciutiCompaiono() {
        org.junit.Assert.assertTrue(DeviceTypes.usable(99, input = true))
        org.junit.Assert.assertTrue(DeviceTypes.usable(99, input = false))
        org.junit.Assert.assertTrue(DeviceTypes.usable(DeviceTypes.DOCK_ANALOG, input = true))
    }

    @Test
    fun tipiCheNonServonoMai() {
        for (t in listOf(DeviceTypes.BUILTIN_EARPIECE, DeviceTypes.TELEPHONY, DeviceTypes.REMOTE_SUBMIX, DeviceTypes.BLUETOOTH_SCO, DeviceTypes.ECHO_REFERENCE))
            org.junit.Assert.assertFalse("tipo $t", DeviceTypes.usable(t, input = false) || DeviceTypes.usable(t, input = true))
        // Bluetooth: come uscita sì (in fondo, con l'avviso), come ingresso no
        org.junit.Assert.assertTrue(DeviceTypes.usable(DeviceTypes.BLUETOOTH_A2DP, input = false))
        org.junit.Assert.assertFalse(DeviceTypes.usable(DeviceTypes.BLE_HEADSET, input = true))
        org.junit.Assert.assertTrue(DeviceTypes.rank(DeviceTypes.BLE_HEADSET) > DeviceTypes.rank(DeviceTypes.BUILTIN_SPEAKER))
    }

    private fun card(vararg ch: Int) = AudioDev(5, "EVO8 · USB", true, emptyList(), ch.toList(), DeviceTypes.USB_DEVICE)

    @Test
    fun canaliDaAprire() {
        assertEquals(2, AudioDevices.channelsToOpen(card(1, 2, 4), 0))
        assertEquals(2, AudioDevices.channelsToOpen(card(1, 2, 4), 1))
        assertEquals(1, AudioDevices.channelsToOpen(card(1), 0))          // scheda mono (Cube Baby)
        assertEquals(4, AudioDevices.channelsToOpen(card(1, 2, 4), 2))    // IN3: il più piccolo elencato che lo comprende
        assertEquals(4, AudioDevices.channelsToOpen(card(2, 4, 6), 3))
        assertEquals(3, AudioDevices.channelsToOpen(card(), 2))           // nessun elenco: quanto basta
        assertEquals(8, AudioDevices.channelsToOpen(card(2, 18), 7))      // mai oltre 8
        assertEquals(6, AudioDevices.selectableChannels(card(1, 2, 6)))
        assertEquals(8, AudioDevices.selectableChannels(card(18)))
        assertEquals(2, AudioDevices.selectableChannels(card()))
    }

    private fun only(vararg r: Int) = AudioDev(1, "X · USB", true, r.toList(), emptyList())

    @Test
    fun frequenzaPiuVicinaA48() {
        assertEquals(44100, AudioDevices.pickRate(48000, only(44100, 96000), only(44100, 96000)))
        assertEquals(96000, AudioDevices.pickRate(48000, only(96000, 192000), only(96000, 192000)))
        assertEquals(88200, AudioDevices.pickRate(48000, only(88200, 176400), only(88200, 176400)))
    }
}
