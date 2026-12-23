package org.nama2.android.rig

import org.junit.Assert.assertEquals
import org.junit.Test

/** Elenco dei preset riordinato col dito (7z52): dove finisce la riga sollevata e come si fanno largo le altre. */
class DragSlotsTest {
    private val px = 170f
    private val py = 61f

    @Test fun unaColonnaIlPostoPiuVicino() {
        fun at(y: Float) = DragSlots.slotAt(0f, y, px, py, columns = 1, count = 7)
        assertEquals(0, at(0f))
        assertEquals(0, at(30f))      // meno di mezza riga: resta al suo posto
        assertEquals(1, at(31f))      // più di mezza riga: scambia
        assertEquals(5, at(5 * py + 12f))
        assertEquals("sopra il primo", 0, at(-400f))
        assertEquals("sotto l'ultimo", 6, at(5000f))
        // su una colonna sola conta solo l'altezza
        assertEquals(2, DragSlots.slotAt(900f, 2 * py, px, py, columns = 1, count = 7))
    }

    @Test fun dueColonneDaSinistraADestra() {
        fun at(x: Float, y: Float) = DragSlots.slotAt(x, y, px, py, columns = 2, count = 5)
        assertEquals(0, at(0f, 0f))
        assertEquals(1, at(px * 0.9f, 0f))
        assertEquals(2, at(px * 0.2f, py * 0.8f))
        assertEquals(3, at(px, py))
        assertEquals("nell'ultima riga c'è un posto solo", 4, at(px, 2 * py))
        assertEquals(4, at(-50f, 900f))
    }

    @Test fun leAltreRigheComeNellElencoSalvato() {
        val n = 6
        for (from in 0 until n) for (to in 0 until n) {
            val moved = (0 until n).toMutableList().apply { add(to, removeAt(from)) }
            assertEquals("da $from a $to", moved, (0 until n).sortedBy { DragSlots.shownAt(it, from, to) })
            assertEquals((0 until n).toList(), (0 until n).map { DragSlots.shownAt(it, from, to) }.sorted())
        }
    }

    @Test fun elencoVuotoONonAncoraMisurato() {
        assertEquals(0, DragSlots.slotAt(10f, 500f, px, py, columns = 1, count = 0))
        assertEquals(0, DragSlots.slotAt(10f, 500f, 0f, 0f, columns = 2, count = 5))
    }
}
