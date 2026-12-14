package org.nama2.android

import org.nama2.android.playalong.BeatGrid
import org.nama2.android.playalong.LoopMath
import org.nama2.android.playalong.MusicKeys
import org.nama2.android.playalong.SavedLoop
import org.nama2.android.playalong.SongPrefs
import org.nama2.android.playalong.SpeedTrainer
import org.nama2.android.playalong.TrackAnalysis
import org.nama2.android.playalong.barSeconds
import org.nama2.android.playalong.speedForBpm
import org.nama2.android.playalong.stepBpm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeTest {
    /** 120 BPM: battiti a 0,5 + 0,5·k s; primo battere al battito 1 (1,0 s). */
    private fun analysis(n: Int = 40, downbeat4: Int = 1) = TrackAnalysis(
        seconds = 25.0, bpm = 120.0, bpmConfidence = 0.7, beats = DoubleArray(n) { 0.5 + 0.5 * it },
        downbeat4 = downbeat4, downbeat3 = 2, keyTonic = 9, keyMinor = true, keyConfidence = 0.8,
        altTonic = 0, altMinor = false, tuningCents = 13.0, tuningConfidence = 0.9,
    )

    @Test fun parsesTheNativeArray() {
        val a = DoubleArray(AnalysisField.HEADER + 3)
        a[AnalysisField.OK] = 1.0; a[AnalysisField.BPM] = 131.0; a[AnalysisField.KEY_TONIC] = 9.0; a[AnalysisField.KEY_MINOR] = 1.0
        a[AnalysisField.TUNING_CENTS] = -12.5; a[AnalysisField.TUNING_CONFIDENCE] = 0.8; a[AnalysisField.BEAT_COUNT] = 3.0
        a[AnalysisField.HEADER] = 1.0; a[AnalysisField.HEADER + 1] = 1.5; a[AnalysisField.HEADER + 2] = 2.0
        val r = TrackAnalysis.parse(a)!!
        assertEquals(131.0, r.bpm, 0.0)
        assertEquals(3, r.beats.size)
        assertEquals(1.5, r.beats[1], 0.0)
        assertTrue(r.keyMinor)
        assertTrue(r.hasTuning)
        assertFalse(r.hasTempo) // troppo pochi battiti
        a[AnalysisField.OK] = 0.0
        assertNull(TrackAnalysis.parse(a))
        assertNull(TrackAnalysis.parse(null))
        assertNull(TrackAnalysis.parse(DoubleArray(3)))
    }

    @Test fun keySymbolsAndTransposition() {
        assertEquals("Am", MusicKeys.symbol(9, true))
        assertEquals("E♭", MusicKeys.symbol(3, false))
        assertEquals("F♯m", MusicKeys.symbol(6, true))
        assertEquals("G♯m", MusicKeys.symbol(8, true))
        assertEquals("A♭", MusicKeys.symbol(8, false))
        assertEquals("Gm", MusicKeys.symbol(MusicKeys.transposed(9, -2), true))
        assertEquals("Cm", MusicKeys.symbol(MusicKeys.transposed(9, 3), true))
        assertEquals(442.0, MusicKeys.referenceHz(7.85), 0.01)
    }

    @Test fun gridBeatsBarsAndSnap() {
        val g = BeatGrid.of(analysis(), 1.0, 4, null)!!
        assertEquals(0.5, g.period, 1e-9)
        assertEquals(120.0, g.bpm, 1e-9)
        assertTrue(g.isDownbeat(1)); assertTrue(g.isDownbeat(5)); assertFalse(g.isDownbeat(2))
        assertEquals(1, g.bar(1)); assertEquals(0, g.bar(0)); assertEquals(2, g.bar(5))
        assertEquals(0.0, g.time(-1), 1e-9)
        assertEquals(20.5, g.time(40), 1e-9)
        assertEquals(6, g.nearest(3.26))
        assertEquals(3.26, g.snap(3.26), 1e-9) // a metà strada: resta dov'è
        assertEquals(3.5, g.snap(3.4), 1e-9)
        assertEquals(-2, g.nearest(-0.6))
        assertEquals(5, g.barStart(3.3))   // battuta che inizia a 3,0 s
        assertEquals(5, g.barStart(2.9))   // un quarto di battito prima del battere: già la sua
        assertEquals(1, g.barStart(2.6))
        assertEquals(4.0, g.spanFrom(3.0, 8), 1e-9)
    }

    @Test fun gridCorrections() {
        val a = analysis()
        val dbl = BeatGrid.of(a, 2.0, 4, null)!!
        assertEquals(79, dbl.size)
        assertEquals(0.25, dbl.period, 1e-9)
        assertEquals(0.75, dbl.time(1), 1e-9)
        assertTrue(dbl.isDownbeat(2)) // il battere a 1,0 s resta un battere
        val half = BeatGrid.of(a, 0.5, 4, null)!!
        assertEquals(1.0, half.period, 1e-9)
        assertEquals(1.0, half.time(0), 1e-9) // parte dal battere
        // battere al battito 2 (1,5 s): a metà tempo si tengono i battiti pari e il battere resta a 1,5 s
        val half2 = BeatGrid.of(analysis(downbeat4 = 2), 0.5, 4, null)!!
        assertEquals(0.5, half2.time(0), 1e-9)
        assertTrue(half2.isDownbeat(1)); assertEquals(1.5, half2.time(1), 1e-9)
        val three = BeatGrid.of(a, 1.0, 3, null)!!
        assertTrue(three.isDownbeat(2))
        val moved = BeatGrid.of(a, 1.0, 4, downbeatAt = 2.0)!!
        assertTrue(moved.isDownbeat(3)); assertFalse(moved.isDownbeat(1))
        assertNull(BeatGrid.of(analysis(n = 3), 1.0, 4, null))
    }

    @Test fun loopsInBars() {
        val g = BeatGrid.of(analysis(), 1.0, 4, null)!!
        assertEquals(3.0 to 7.0, LoopMath.bars(g, 3.2, 2))
        assertEquals(7.0 to 11.0, LoopMath.shift(g, 3.0, 7.0, 1))
        assertEquals(1.0 to 3.0, LoopMath.shift(g, 3.0, 5.0, -1))
        assertEquals(3.0 to 11.0, LoopMath.scale(g, 3.0, 7.0, 2.0))
        assertEquals(3.0 to 5.0, LoopMath.scale(g, 3.0, 7.0, 0.5))
        // fuori dalla griglia: in secondi
        val (sa, sb) = LoopMath.shift(g, 1.4, 3.6, 1)
        assertEquals(3.6, sa, 1e-9); assertEquals(5.8, sb, 1e-9)
        val (ha, hb) = LoopMath.scale(null, 1.4, 3.6, 0.5)
        assertEquals(1.4, ha, 1e-9); assertEquals(2.5, hb, 1e-9)
        assertTrue(LoopMath.valid(0.0, 10.0, 10.0))
        assertFalse(LoopMath.valid(-1.0, 3.0, 10.0))
        assertFalse(LoopMath.valid(9.0, 11.0, 10.0))
        assertEquals(2.0, barSeconds(120.0, 4), 1e-9)
    }

    @Test fun trainerSpeedsUpEveryNLoops() {
        val t = SpeedTrainer(70, 100, 5, 2)
        assertEquals(70, t.speedPct)
        assertNull(t.onLoop())           // giro 1
        assertEquals(75, t.onLoop())     // giro 2
        assertNull(t.onLoop())
        assertEquals(80, t.onLoop())
        repeat(20) { t.onLoop() }
        assertEquals(100, t.speedPct)
        assertTrue(t.done)
        assertNull(t.onLoop())
        val odd = SpeedTrainer(80, 90, 3, 1)
        repeat(10) { odd.onLoop() }
        assertEquals(90, odd.speedPct) // mai oltre la meta
    }

    @Test fun songPrefsRoundTripAndKey() {
        val p = SongPrefs(semitones = -2, cents = -13, speed = 0.85f, bpmFactor = 2.0, meter = 3, downbeatAt = 12.5,
            loops = listOf(SavedLoop("Assolo \"lungo\"", 60.0, 75.5), SavedLoop("Strofa", 10.0, 20.0)))
        val q = SongPrefs.fromJson(p.toJson())
        assertEquals(-2, q.semitones); assertEquals(-13, q.cents); assertEquals(0.85f, q.speed, 1e-6f)
        assertEquals(2.0, q.bpmFactor, 0.0); assertEquals(3, q.meter); assertEquals(12.5, q.downbeatAt!!, 0.0)
        assertEquals(2, q.loops.size); assertEquals("Assolo \"lungo\"", q.loops[0].name); assertEquals(75.5, q.loops[0].b, 0.0)
        assertTrue(SongPrefs.fromJson(null).isDefault)
        assertTrue(SongPrefs.fromJson("{rotto").isDefault)
        assertEquals(SongPrefs.key("Brano.mp3", 200.2), SongPrefs.key(" brano.MP3", 199.9))
        assertNotEquals(SongPrefs.key("Brano.mp3", 200.0), SongPrefs.key("Brano.mp3", 230.0))
    }

    @Test fun tempoInBpm() {
        assertEquals(1.0076f, speedForBpm(132.0, 131.0), 1e-4f)
        assertEquals(1.5f, speedForBpm(300.0, 131.0), 0f)
        assertEquals(1f, speedForBpm(120.0, 0.0), 0f)
        assertEquals(132.0, stepBpm(131.0, 1), 0.0)
        assertEquals(132.0, stepBpm(131.4, 1), 0.0)
        assertEquals(131.0, stepBpm(131.4, -1), 0.0)
        assertEquals(131.0, stepBpm(131.97, -1), 0.0)
    }
}
