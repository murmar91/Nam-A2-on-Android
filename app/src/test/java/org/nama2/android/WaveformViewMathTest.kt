package org.nama2.android

import org.nama2.android.ui.rulerStep
import org.nama2.android.ui.window
import org.nama2.android.ui.zoomAround
import org.nama2.android.ui.zoomedSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformViewMathTest {
    @Test fun followWindowIsCenteredOnThePlayhead() {
        val (a, b) = window(200.0, 100.0, 30.0)
        assertEquals(85.0, a, 1e-9); assertEquals(115.0, b, 1e-9)
    }

    @Test fun freeWindowStaysWhereItIsAndIsClamped() {
        assertEquals(40.0 to 70.0, window(200.0, 100.0, 30.0, free = 40.0))
        assertEquals(170.0 to 200.0, window(200.0, 100.0, 30.0, free = 500.0))
        assertEquals(0.0 to 30.0, window(200.0, 100.0, 30.0, free = -5.0))
    }

    @Test fun wholeTrackWhenNotZoomed() {
        assertEquals(0.0 to 200.0, window(200.0, 100.0, 0.0, free = 40.0))
        assertEquals(0.0 to 20.0, window(20.0, 5.0, 30.0))
    }

    @Test fun zoomKeepsTheInstantUnderTheFingers() {
        // finestra 100–160 s, dita al 25 %: sotto di loro 115 s; dopo lo zoom ×2 (30 s) devono restare a 115 s
        val (ns, start) = zoomAround(300.0, 100.0, 160.0, 2f, 0.25f)
        assertEquals(30.0, ns, 1e-9)
        assertEquals(115.0, start + ns * 0.25, 1e-9)
    }

    @Test fun zoomOutToTheWholeTrackAndMinimumOneSecond() {
        assertEquals(0.0, zoomAround(100.0, 10.0, 60.0, 0.5f, 0.5f).first, 1e-9)
        assertEquals(1.0, zoomedSpan(100.0, 2.0, 10f), 1e-9)
        assertEquals(0.0, zoomedSpan(3.0, 3.0, 2f), 1e-9)
    }

    @Test fun zoomedWindowStaysInsideTheTrack() {
        val (ns, start) = zoomAround(100.0, 80.0, 100.0, 2f, 1f)
        assertTrue(start >= 0.0 && start + ns <= 100.0 + 1e-9)
    }

    @Test fun rulerTicksAreRoundAndFarEnough() {
        // 60 s su 1000 px, almeno 100 px fra i segni: 10 s (166 px) è il primo abbastanza largo
        assertEquals(10.0, rulerStep(60.0, 1000f, 100f), 1e-9)
        assertEquals(1.0, rulerStep(10.0, 1000f, 100f), 1e-9)
        assertEquals(1200.0, rulerStep(100000.0, 300f, 100f), 1e-9)
    }
}
