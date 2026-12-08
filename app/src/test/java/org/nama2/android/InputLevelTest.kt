package org.nama2.android

import org.nama2.android.InputLevel.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputLevelTest {
    private fun lin(db: Float) = Math.pow(10.0, db / 20.0).toFloat()

    @Test fun zones() {
        assertEquals(Zone.SILENT, InputLevel.zone(lin(-60f)))
        assertEquals(Zone.LOW, InputLevel.zone(lin(-30f)))
        assertEquals(Zone.GOOD, InputLevel.zone(lin(-12f)))
        assertEquals(Zone.HOT, InputLevel.zone(lin(-3f)))
        assertEquals(Zone.CLIP, InputLevel.zone(1.0f))
    }

    @Test fun suggestionIsRelativeAndClamped() {
        // picco a -24 dB con gain 0 → +12 dB per arrivare a -12
        assertEquals(12f, InputLevel.suggestedGainDb(lin(-24f), 0f)!!, 0.01f)
        // picco a 0 dB con gain +6 → -6 - ... = 6 + (-12 - 0) = -6
        assertEquals(-6f, InputLevel.suggestedGainDb(lin(-0.1f), 6f)!!, 0.2f)
        assertEquals(24f, InputLevel.suggestedGainDb(lin(-45f), 10f)!!, 0.01f)
        assertNull(InputLevel.suggestedGainDb(lin(-70f), 0f))
    }

    @Test fun listenerKeepsMaxAndFinishes() {
        val l = InputLevel.Listener()
        l.feed(0.1f, 100); l.feed(0.5f, 100); l.feed(0.2f, 100)
        assertEquals(0.5f, l.maxPeak, 0f)
        assertFalse(l.done)
        l.feed(0.9f, InputLevel.LISTEN_MS)
        assertTrue(l.done); assertEquals(1f, l.progress, 0f)
        l.feed(1f, 100)
        assertEquals(0.9f, l.maxPeak, 0f)
    }

    @Test fun holderKeepsClipAndPeak() {
        val h = InputLevel.Holder()
        h.update(1f, 1000)
        assertTrue(h.clipping(2500)); assertFalse(h.clipping(3100))
        h.update(0.2f, 1100); assertEquals(1f, h.peakHold, 0f)
        h.update(0.2f, 3000); assertEquals(0.2f, h.peakHold, 0f)
    }
}
