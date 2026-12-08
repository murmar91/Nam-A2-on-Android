package org.nama2.android.rec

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
        assertNotNull(s.withTake(t1.copy(gain = 2f)).takes.first { it.gain == 2f })
    }
}
