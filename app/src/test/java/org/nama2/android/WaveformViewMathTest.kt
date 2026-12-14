package org.nama2.android

import org.nama2.android.playalong.WaveLevels
import org.nama2.android.ui.barLineStep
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

    @Test fun loudMasterIsNotAFlatBlock() {
        // brano masterizzato forte: valore efficace sempre fra −14 e −8 dB (picchi a 0 dB). Prima: tutto a piena altezza.
        val n = 30000
        val rms = FloatArray(n) { i -> Math.pow(10.0, (-14.0 + 6.0 * ((i * 7919) % 1000) / 1000.0) / 20.0).toFloat() }
        val lv = WaveLevels.of(rms, n)
        val loud = lv.height(Math.pow(10.0, -8.5 / 20.0).toFloat())
        val soft = lv.height(Math.pow(10.0, -13.5 / 20.0).toFloat())
        assertTrue("parte forte al 75 % circa: $loud", loud in 0.65f..0.8f)
        assertTrue("differenza visibile fra −13,5 e −8,5 dB: $soft vs $loud", loud - soft > 0.1f)
        val top = lv.height(1f)
        assertTrue("un picco a 0 dB arriva vicino alla cima senza schiacciare il resto: $top", top > 0.9f)
        assertEquals(0f, lv.height(0f), 0f)
    }

    @Test fun quietRecordingStillVisible() {
        // registrazione piano (valore efficace −40 dB): la scala si adatta, le parti forti arrivano al 75 %
        val n = 20000
        val lv = WaveLevels.of(FloatArray(n) { 0.01f + (it % 10) * 0.0005f }, n)
        assertTrue(lv.height(0.0145f) > 0.6f)
        assertEquals(WaveLevels.DEFAULT.hiDb, WaveLevels.of(FloatArray(10), 10).hiDb, 0f) // troppo poco: scala fissa
    }

    @Test fun barLinesThinOutWhenZoomedOut() {
        // battuta di 2 s, 300 s visibili su 1000 px: una linea ogni 8 battute (16 s = 53 px) se servono 40 px
        assertEquals(8, barLineStep(2.0, 300.0, 1000f, 40f))
        assertEquals(1, barLineStep(2.0, 10.0, 1000f, 40f))
        assertEquals(Int.MAX_VALUE, barLineStep(0.0, 10.0, 1000f, 40f))
    }
}
