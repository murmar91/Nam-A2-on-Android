package org.nama2.android.audio

import org.nama2.android.midi.MidiEvent
import org.nama2.android.midi.MidiParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pacchetti USB-MIDI della presa di una scheda letta dal driver dell'app (§7z50). */
class UsbMidiTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun convert(vararg v: Int): ByteArray {
        val p = bytes(*v)
        val out = ByteArray(p.size)
        return out.copyOf(UsbMidi.toBytes(p, p.size, out))
    }

    @Test
    fun messaggiDiCanale() {
        // CC 70 = 127 sul canale 1, Program Change 5 sul canale 2, nota 60 sul canale 10 (presa 0)
        assertArrayEquals(
            bytes(0xB0, 70, 127, 0xC1, 5, 0x99, 60, 100),
            convert(0x0B, 0xB0, 70, 127, 0x0C, 0xC1, 5, 0, 0x09, 0x99, 60, 100),
        )
    }

    @Test
    fun presaDiversaStessiMessaggi() {
        // il cavo (nibble alto) non conta: la presa 1 dà gli stessi byte della presa 0
        assertArrayEquals(bytes(0xB0, 1, 2), convert(0x1B, 0xB0, 1, 2))
    }

    @Test
    fun riempimentoERiservatiScartati() {
        // pacchetti a zero (CIN 0) e CIN 1 riservati: niente; il messaggio dopo arriva
        assertArrayEquals(bytes(0xC0, 3), convert(0, 0, 0, 0, 0x01, 0x12, 0x34, 0x56, 0x0C, 0xC0, 3, 0))
    }

    @Test
    fun avanzoNonInteroScartato() {
        assertArrayEquals(bytes(0xB0, 7, 9), convert(0x0B, 0xB0, 7, 9, 0x0B, 0xB0))
        assertEquals(0, UsbMidi.toBytes(bytes(0x0B, 0xB0, 7), 3, ByteArray(8)))
    }

    @Test
    fun sysexEdUnByte() {
        // SysEx in tre pacchetti (inizio, continua, fine con 1 byte) e un clock (singolo byte, CIN F)
        assertArrayEquals(
            bytes(0xF0, 0x43, 0x10, 0x4C, 0x00, 0x00, 0xF7, 0xF8),
            convert(0x04, 0xF0, 0x43, 0x10, 0x04, 0x4C, 0x00, 0x00, 0x05, 0xF7, 0, 0, 0x0F, 0xF8, 0, 0),
        )
    }

    @Test
    fun lunghezzaPiuCortaDelBuffer() {
        // conta solo [length]: il resto del buffer è di una lettura precedente
        val p = bytes(0x0B, 0xB0, 70, 0, 0x0B, 0xB0, 71, 0)
        val out = ByteArray(8)
        assertEquals(3, UsbMidi.toBytes(p, 4, out))
        assertArrayEquals(bytes(0xB0, 70, 0), out.copyOf(3))
    }

    @Test
    fun uscitaPiena() {
        val p = bytes(0x0B, 0xB0, 1, 2, 0x0B, 0xB0, 3, 4)
        val out = ByteArray(4)
        assertEquals(4, UsbMidi.toBytes(p, p.size, out))
        assertArrayEquals(bytes(0xB0, 1, 2, 0xB0), out)
    }

    @Test
    fun arrivanoAlDecodificatore() {
        // come in MidiController: i byte vanno a MidiParser (sysex e clock ignorati)
        val events = ArrayList<MidiEvent>()
        val b = convert(0x04, 0xF0, 0x7E, 0x00, 0x07, 0x06, 0x01, 0xF7, 0x0F, 0xF8, 0, 0, 0x0B, 0xB0, 72, 127, 0x0C, 0xC0, 9, 0)
        MidiParser().feed(b, 0, b.size) { events.add(it) }
        assertEquals(listOf(MidiEvent.Control(0, 72, 127), MidiEvent.Program(0, 9)), events)
    }
}
