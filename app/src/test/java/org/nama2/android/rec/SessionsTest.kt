package org.nama2.android.rec

import org.nama2.android.playalong.SavedLoop
import org.nama2.android.rig.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sessioni della pagina Rec: salvataggio, tracce per il motore, esportazione, latenza. */
class SessionsTest {
    private val base = BaseTrack("base.wav", 480_000, "brano.mp3", 0.9f, -2, 0, gain = 0.8f)
    private val t1 = Take("t1", "Take 1", "t1_di.wav", "t1_wet.wav", start = 0, frames = 470_000, latency = 960)
    private val t2 = Take("t2", "Take 2", "t2_di.wav", "t2_wet.wav", start = 96_000, frames = 480_000, latency = 960, mute = true)
    private val s = Session("s1", "Prova", 123L, 48_000, base, listOf(t1, t2), reamp = null, alignMs = 0f)

    @Test fun salvataggioERiletturaIdentici() {
        val back = Sessions.fromJson(Sessions.toJson(s.copy(reamp = "t2", alignMs = -1.5f)))
        assertEquals(s.copy(reamp = "t2", alignMs = -1.5f), back)
        assertNull(Sessions.fromJson("{}"))
        assertNull(Sessions.fromJson("non json"))
    }

    @Test fun lunghezzaDallaTracciaPiuLunga() {
        // take 2: inizia a 96 000, suonata con 960 di ritardo -> finisce a 96 000 - 960 + 480 000
        assertEquals(96_000L - 960 + 480_000, s.lengthFrames)
        assertTrue(Session("x", "x", 0, 48_000).isEmpty)
        assertEquals(0L, Session("x", "x", 0, 48_000).lengthFrames)
    }

    @Test fun layoutBasePoiTakeConLatenzaERitocco() {
        val l = Sessions.layout(s.copy(alignMs = 1f), "/d")
        assertEquals(3, l.size)
        assertNull(l[0].takeId)
        assertEquals("/d/base.wav", l[0].path)
        assertEquals(0.8f, l[0].gain, 0f)
        assertEquals("/d/t1_wet.wav", l[1].path)
        assertEquals(960L + 48, l[1].latency) // +1 ms a 48 kHz
        assertTrue(l[2].mute)
        assertFalse(l.any { it.reamp })
    }

    @Test fun riamplificazioneUsaLaDiTranneInSovraincisione() {
        val r = s.copy(reamp = "t1")
        val l = Sessions.layout(r, "/d")
        assertEquals("/d/t1_di.wav", l[1].path)
        assertTrue(l[1].reamp)
        val o = Sessions.layout(r, "/d", allowReamp = false)
        assertEquals("/d/t1_wet.wav", o[1].path)
        assertFalse(o[1].reamp)
    }

    @Test fun takeInRegistrazioneEsclusa() {
        val l = Sessions.layout(s.copy(takes = s.takes + Take("t3", "Take 3", "a", "b", 0, 0, 0, recording = true)), "/d")
        assertEquals(3, l.size)
    }

    @Suppress("UNCHECKED_CAST")
    private fun job(content: Sessions.Content, ss: Session = s, take: String? = null): Map<String, Any?> =
        MiniJson.parse(Sessions.renderJson(ss, "/d", "/o.wav", content, "pcm24", take)) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun tracks(m: Map<String, Any?>) = m["tracks"] as List<Map<String, Any?>>

    @Test fun esportazioneMixSenzaTakeSilenziate() {
        val m = job(Sessions.Content.MIX)
        val tr = tracks(m)
        assertEquals(2, tr.size) // base + take 1 (la 2 è silenziata)
        assertEquals("/d/base.wav", tr[0]["path"])
        assertEquals(s.lengthFrames.toDouble(), m["length"] as Double, 0.0)
        assertEquals(0.0, m["tail"] as Double, 0.0)
        assertEquals(true, m["clip"])
    }

    @Test fun esportazioneSoloChitarraESoloBase() {
        assertEquals(listOf("/d/t1_wet.wav"), tracks(job(Sessions.Content.GUITAR)).map { it["path"] })
        assertEquals(listOf("/d/base.wav"), tracks(job(Sessions.Content.BASE)).map { it["path"] })
    }

    @Test fun esportazioneRiamplificataConCoda() {
        val m = job(Sessions.Content.GUITAR, s.copy(reamp = "t1"))
        val tr = tracks(m)
        assertEquals("/d/t1_di.wav", tr[0]["path"])
        assertEquals(true, tr[0]["reamp"])
        assertTrue((m["tail"] as Double) > 0.0)
    }

    @Test fun esportazioneDiDellaTakeIndicataSenzaClip() {
        val m = job(Sessions.Content.DI, take = "t2")
        assertEquals(listOf("/d/t2_di.wav"), tracks(m).map { it["path"] }) // anche se silenziata nel mix
        assertEquals(false, m["clip"])
    }

    @Test fun nomiDelleTake() {
        assertEquals("Take 3", Sessions.nextTakeName(s))
        assertEquals("Take 4", Sessions.nextTakeName(s.copy(takes = listOf(t1, t2.copy(name = "Take 3")))))
        assertEquals("Prova_1 riff", Sessions.safeFileName("Prova/1 riff"))
        assertEquals("registrazione", Sessions.safeFileName("///"))
    }

    @Test fun latenzaMisurataOStimata() {
        assertEquals(1234L, Sessions.latencyFrames(1234L, 20f, 48_000))
        assertEquals(960L, Sessions.latencyFrames(null, 20f, 48_000))
        assertEquals(0L, Sessions.latencyFrames(null, -3f, 48_000))
        // driver USB dell'app (§7z45): misura fatta con 4 ms di coda (192 + 76 frame), poi il driver l'ha allungata a 10 ms
        assertEquals(820L + 288L, Sessions.measuredNow(820L, pathThen = 268, pathNow = 556))
        assertEquals(820L - 288L, Sessions.measuredNow(820L, pathThen = 556, pathNow = 268))
        assertEquals(820L, Sessions.measuredNow(820L, pathThen = 0, pathNow = 556)) // misura vecchia: non si sa con che coda
        assertEquals(820L, Sessions.measuredNow(820L, pathThen = 268, pathNow = 0)) // scheda sul driver di Android
        assertNotNull(s.withTake(t1.copy(gain = 2f)).takes.first { it.gain == 2f })
    }

    // ---- loop della sessione e strati dell'overdub continuo (§7z38) ----
    private val layer1 = Take("g", "Take 3", "g_di.wav", "g_wet.wav", start = 40_000 - 1_024, frames = 0, latency = 960,
        segStart = 1_024, segLen = 48_000, group = "g")
    private val layer2 = Take("g_2", "Take 4", "g_di.wav", "g_wet.wav", start = 40_000 - 49_024, frames = 0, latency = 960,
        segStart = 49_024, segLen = 48_000, group = "g")
    private val looped = s.copy(takes = listOf(t1, layer1, layer2), loopA = 40_000, loopB = 88_000, loopOn = true,
        grid = SessionGrid(listOf(0.5, 1.0, 1.5, 2.0), 4, 1))

    @Test fun loopEStratiSalvatiERiletti() {
        val back = Sessions.fromJson(Sessions.toJson(looped.copy(loops = listOf(SavedLoop("Intro", 1.0, 2.0)))))!!
        assertEquals(40_000L, back.loopA)
        assertEquals(88_000L, back.loopB)
        assertTrue(back.loopOn && back.hasLoop)
        assertEquals(looped.takes, back.takes)
        assertEquals(looped.grid, back.grid)
        assertEquals("Intro", back.loops.single().name)
        assertEquals(2.0, back.loops.single().b, 0.0)
        // sessione salvata prima del loop: nessun marker
        val old = Sessions.fromJson(Sessions.toJson(s).replace("\"loop\"", "\"x\""))!!
        assertFalse(old.hasLoop)
        assertEquals(-1L, old.loopA)
    }

    @Test fun stratoSuonaSoloNelSuoGiro() {
        // lo strato va da A (inizio + inizio del giro nel file) a B: la sessione finisce a B
        assertEquals(88_000L, layer1.endFrame)
        assertEquals(88_000L, layer2.endFrame)
        val l = Sessions.layout(looped, "/d")
        val a = l.first { it.takeId == "g_2" }
        assertEquals(49_024L - Sessions.PRE_FRAMES, a.fileFrom)
        assertEquals(49_024L + 48_000 + 960 + Sessions.TAIL_MARGIN, a.fileTo)
        assertTrue(Sessions.layoutJson(48_000, l).contains("\"from\":48000"))
        // take normale: tutto il file
        val n = l.first { it.takeId == "t1" }
        assertEquals(0L, n.fileTo)
        assertFalse(Sessions.layoutJson(48_000, listOf(n)).contains("\"to\""))
    }

    @Test fun fileCondivisiFraGliStrati() {
        assertTrue("g_wet.wav" in Sessions.filesInUse(looped, "g_2"))
        assertFalse("g_wet.wav" in Sessions.filesInUse(looped.copy(takes = listOf(t1, layer2)), "g_2"))
    }

    @Test fun esportazioneConIlTrattoDelloStrato() {
        val j = Sessions.renderJson(looped, "/d", "/o.wav", Sessions.Content.MIX, "wav16")
        assertTrue(j.contains("\"from\":48000"))
        assertEquals(88_000L, looped.lengthFrames.coerceAtMost(88_000L))
    }

    @Test fun loopSulMetronomoSenzaTracce() {
        // solo il loop e i battiti del metronomo: non è vuota, è lunga fino a B, ma non c'è niente da esportare
        val grid = SessionGrid(List(13) { it * 0.5 }, 5, 0, metronome = true)
        val m = Session("m", "Loop", 1L, 48_000, loopA = 24_000, loopB = 120_000, loopOn = true, grid = grid)
        assertFalse(m.isEmpty)
        assertFalse(m.hasTracks)
        assertEquals(120_000L, m.lengthFrames)
        val back = Sessions.fromJson(Sessions.toJson(m))!!
        assertEquals(grid, back.grid) // 5 battiti per battuta e il segno del metronomo restano
        assertTrue(back.grid!!.metronome)
        // griglie salvate prima: niente segno, battuta 3 o 4 come prima
        val old = Sessions.fromJson(Sessions.toJson(m).replace(",\"metro\":true", ""))!!
        assertFalse(old.grid!!.metronome)
    }

    @Test fun battitiDelClicLibero() {
        // 120 BPM a 48 kHz: un battito ogni 24 000 frame; il primo dopo l'inizio a 10 000, ed è il terzo della battuta
        val g = Sessions.metronomeGrid(next = 10_000.0, beat = 6, period = 24_000.0, meter = 4, frames = 100_000, rate = 48_000)!!
        assertTrue(g.metronome)
        assertEquals(10_000.0 / 48_000, g.beats[0], 1e-12)
        assertEquals(34_000.0 / 48_000, g.beats[1], 1e-12)
        assertTrue(g.beats.last() * 48_000 >= 100_000)                   // copre tutta la take
        assertEquals(5, g.beats.size)                                    // 10 000 … 106 000
        assertEquals(2, g.downbeat)                                      // battiti 6, 7, 8 (accento) -> indice 2
        // il clic appena acceso: il primo battito subito, accentato
        val z = Sessions.metronomeGrid(0.0, 0, 24_000.0, 3, 48_000, 48_000)!!
        assertEquals(0.0, z.beats[0], 0.0)
        assertEquals(0, z.downbeat)
        assertEquals(3, z.meter)
        assertNull(Sessions.metronomeGrid(0.0, 0, 0.0, 4, 48_000, 48_000))
    }
}
