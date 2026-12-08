package org.nama2.android.rec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sincronia video/suono, scelte della ripresa e salvataggio dei campi video della take. */
class VideoSyncTest {
    @Test fun differenzaFraGliOrologi() {
        // la camera è partita a 5,000 s, il primo campione audio a 5,230 s
        assertEquals(230.0, VideoSync.rawLeadMs(5_230_000L, 5_000_000_000L), 1e-9)
        assertEquals(-20.0, VideoSync.rawLeadMs(4_980_000L, 5_000_000_000L), 1e-9)
    }

    @Test fun ritardoDelSuonoSommaUscitaPipelineERitocco() {
        // 230 ms + metà di 20 ms (ritardo totale) + 80 ms di pipeline + 15 ms di ritocco
        assertEquals(230.0 + 10.0 + VideoSync.PIPELINE_MS + 15.0, VideoSync.audioDelayMs(230.0, 960, 48_000, 15), 1e-9)
        assertEquals(VideoSync.PIPELINE_MS, VideoSync.audioDelayMs(0.0, 0, 48_000, 0), 1e-9)
        assertEquals(VideoSync.PIPELINE_MS + 7.0, VideoSync.audioDelayMs(7.0, 100, 0, 0), 1e-9) // frequenza non valida: niente uscita
    }

    @Test fun silenzioDavantiOInizioTolto() {
        assertEquals(VideoSync.Cut(4800, 0), VideoSync.cut(100.0, 48_000))
        assertEquals(VideoSync.Cut(0, 2400), VideoSync.cut(-50.0, 48_000))
        assertEquals(VideoSync.Cut(0, 0), VideoSync.cut(0.0, 48_000))
        assertEquals(500, VideoSync.clampNudge(9999))
        assertEquals(-500, VideoSync.clampNudge(-9999))
    }

    @Test fun impostazioniSalvateERilette() {
        val v = VideoSettings(enabled = true, front = true, quality = VideoQuality.UHD, fps = 24, nudgeMs = -40)
        assertEquals(v, VideoSettings.decode(v.encode()))
        assertEquals(VideoSettings(), VideoSettings.decode(null))
        assertEquals(VideoSettings(), VideoSettings.decode("guasto"))
        assertEquals(30, VideoSettings.decode("1|0|fhd|60|0").fps) // 60 non esiste
        assertEquals(500, VideoSettings.decode("1|0|fhd|30|99999").nudgeMs)
    }

    @Test fun qualitaEFpsEffettivi() {
        val all = listOf(VideoQuality.HD, VideoQuality.UHD, VideoQuality.FHD)
        assertEquals(VideoQuality.UHD, VideoSettings(quality = VideoQuality.UHD).effectiveQuality(all))
        assertEquals(VideoQuality.FHD, VideoSettings(quality = VideoQuality.UHD).effectiveQuality(listOf(VideoQuality.HD, VideoQuality.FHD)))
        assertEquals(VideoQuality.FHD, VideoSettings(quality = VideoQuality.HD).effectiveQuality(listOf(VideoQuality.UHD, VideoQuality.FHD)))
        assertNull(VideoSettings().effectiveQuality(emptyList()))
        assertEquals(24, VideoSettings(fps = 24).effectiveFps(listOf(24, 30)))
        assertEquals(30, VideoSettings(fps = 24).effectiveFps(listOf(30)))
        assertEquals(15, VideoSettings(fps = 24).effectiveFps(listOf(15)))
        assertEquals(listOf(30), VideoSettings.fpsOptions(listOf(15 to 30, 30 to 30, 24 to 30)))
        assertEquals(listOf(24, 30), VideoSettings.fpsOptions(listOf(24 to 24, 30 to 30)))
    }

    @Test fun takeConVideoSalvataERiletta() {
        val t = Take("t1", "Take 1", "a", "b", 0, 100, 960, video = "t1_video.mp4", videoLeadMs = 123.5)
        val s = Session("s", "S", 1L, 48_000, takes = listOf(t))
        val back = Sessions.fromJson(Sessions.toJson(s))
        assertEquals(s, back)
        assertEquals("t1_video.mp4", back!!.takes[0].video)
        assertEquals(123.5, back.takes[0].videoLeadMs, 0.0)
        // sessione salvata prima del video: nessun campo, valori di partenza
        val rot = Session("s", "S", 1L, 48_000, takes = listOf(t.copy(videoTurns = 3)))
        assertEquals(3, Sessions.fromJson(Sessions.toJson(rot))!!.takes[0].videoTurns)
        val old = Sessions.fromJson("""{"id":"x","rate":48000,"takes":[{"id":"t","frames":5}]}""")!!
        assertEquals(0, old.takes[0].videoTurns)
        assertNull(old.takes[0].video)
        assertTrue(old.takes[0].videoLeadMs == 0.0)
    }

    @Test fun rotazioneASommaDiQuartiDiGiro() {
        assertEquals(0, VideoTurn.normalize(4))
        assertEquals(3, VideoTurn.normalize(-1))
        assertEquals(90, VideoTurn.degrees(5))
        // orientamento scritto nel file = rotazione della camera + quella dell'utente
        assertEquals(90, VideoTurn.total(0, 1))
        assertEquals(0, VideoTurn.total(90, 3))
        assertEquals(180, VideoTurn.total(270, 3))
        assertEquals(270, VideoTurn.total(270, 0))
        assertEquals(90, VideoTurn.total(-270, 0))
        for (cam in listOf(0, 90, 180, 270)) for (t in -8..8) {
            val r = VideoTurn.total(cam, t)
            assertTrue(r in listOf(0, 90, 180, 270))
            assertEquals(r, VideoTurn.total(cam, t + 4))
        }
    }

    @Test fun impostazioniConRotazioneEVecchioFormato() {
        val v = VideoSettings(enabled = true, turns = 2)
        assertEquals(v, VideoSettings.decode(v.encode()))
        assertEquals(1, VideoSettings.decode("1|0|fhd|30|0|5").turns) // 5 quarti = 1
        // salvato da una versione senza rotazione (5 campi): vale 0 e il resto resta
        val old = VideoSettings.decode("1|1|uhd|24|-40")
        assertEquals(0, old.turns)
        assertEquals(-40, old.nudgeMs)
        assertEquals(VideoSettings(), VideoSettings.decode("1|0|fhd|30|0|0|9")) // campi in più: guasto
    }

    @Test fun passoDellaSincroniaEsattamenteCinqueMs() {
        assertEquals(5, VideoSync.NUDGE_STEP_MS)
        assertEquals(5, VideoSync.clampNudge(0 + VideoSync.NUDGE_STEP_MS))
        assertEquals(-5, VideoSync.clampNudge(0 - VideoSync.NUDGE_STEP_MS))
        assertEquals(500, VideoSync.clampNudge(498 + VideoSync.NUDGE_STEP_MS)) // arriva al limite senza superarlo
    }
}
