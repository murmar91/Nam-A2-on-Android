package org.nama2.android.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Scatola nera nel rapporto (§7z46): quali sessioni ci vanno, e in che ordine. */
class BlackBoxTest {
    private val files = listOf("20261215-210301.txt", "20261216-195012.txt", "20261216-195412.txt", "altro.txt", "20261216-195412.bin").map { File("/scatola", it) }

    @Test
    fun newestSessionFirst() {
        val t = BlackBox.text(files, 1000) { "# ${it.name}\n1.0 F 0\n" }
        assertEquals(
            "--- sessione 20261216-195412 ---\n# 20261216-195412.txt\n1.0 F 0\n--- sessione 20261216-195012 ---\n# 20261216-195012.txt\n1.0 F 0\n" +
                "--- sessione 20261215-210301 ---\n# 20261215-210301.txt\n1.0 F 0\n", t,
        )
        assertEquals(BlackBox.NOTHING, BlackBox.text(emptyList(), 1000) { "" })
        assertEquals(BlackBox.NOTHING, BlackBox.text(files.drop(3), 1000) { "" })
    }

    @Test
    fun olderSessionsAreWholeOrLeftOut() {
        val t = BlackBox.text(files, 1000) { f -> if (f.name.startsWith("20261216")) "x".repeat(449) + "\n" else "y".repeat(200) }
        assertEquals(2, Regex("--- sessione").findAll(t).count())
        assertTrue(t, t.endsWith("(altre 1 sessioni più vecchie non ci stanno)\n"))
    }

    @Test
    fun shortPausesLeaveRoomForTheWholeEvening() {
        val lines = "# scatola nera 1\n" + (0 until 100).joinToString("\n") { "$it.0 P ${if (it % 10 == 0) "5.21" else "2.31"} a 7>4 w0.10 r0.40" } + "\n60000.0 m cpu 10/20\n61000.0 F 0\n"
        val t = BlackBox.text(files, lines.length + 900) { lines }
        val parts = t.split("--- sessione ").drop(1)
        assertEquals(3, parts.size)
        assertTrue("la più recente è intera", parts[0].endsWith(lines))
        for (p in parts.drop(1)) {
            assertEquals(10, Regex(" P 5.21 ").findAll(p).count())
            assertTrue(p, !p.contains(" P 2.31 ") && p.contains(" m cpu 10/20\n61000.0 F 0\n# senza le pause sotto i 3 ms, per far posto\n"))
        }
    }

    @Test
    fun aLongEveningKeepsStartAndEnd() {
        val lines = (0 until 5000).joinToString("\n") { "$it.0 P 5.21 a 7>4 w4.90 r2.10" } + "\n"
        val t = BlackBox.text(files, 10_000) { lines }
        assertTrue(t, t.contains("\n0.0 P ") && t.contains("\n(…)\n") && t.contains("\n4999.0 P "))
        assertTrue("${t.length}", t.length in 9_000..10_200)
        assertTrue("righe intere", t.lines().all { it.isEmpty() || it.startsWith("---") || it.startsWith("(") || it.endsWith("r2.10") })
    }

    @Test
    fun unreadableFileDoesNotStopTheReport() {
        val t = BlackBox.text(files, 1000) { f -> if (f.name.contains("195412")) throw java.io.IOException("rotto") else "ok\n" }
        assertTrue(t, t.contains("illeggibile: java.io.IOException: rotto\n") && t.contains("--- sessione 20261215-210301 ---\nok\n"))
    }
}
