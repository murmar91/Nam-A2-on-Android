package org.nama2.android

import androidx.compose.ui.graphics.Color
import org.nama2.android.ui.Skin
import org.nama2.android.ui.knobRows
import org.nama2.android.ui.knobSlots
import org.nama2.android.ui.panelColors
import org.nama2.android.ui.pedalColors
import org.nama2.android.ui.tokensFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Pannello delle manopole nel colore del pedale (§7z55): righe, posti e scritte leggibili. */
class KnobPanelTest {
    @Test fun rowsAreBalanced() {
        val expected = mapOf(
            0 to emptyList(), 1 to listOf(1), 4 to listOf(4), 5 to listOf(3, 2), 6 to listOf(3, 3), 7 to listOf(4, 3),
            8 to listOf(4, 4), 9 to listOf(3, 3, 3), 10 to listOf(4, 3, 3), 13 to listOf(4, 3, 3, 3),
        )
        expected.forEach { (n, rows) -> assertEquals("$n manopole", rows, knobRows(n)) }
        for (n in 1..20) assertEquals(n, knobRows(n).sum())
    }

    @Test fun shortRowIsCentred() {
        val slots = knobSlots(listOf(70, 70), 3, 300)
        assertEquals(listOf(50, 150), slots.map { it.x })
        assertEquals(listOf(100, 100), slots.map { it.w })
    }

    @Test fun longTextsNeverOverlap() {
        for (want in listOf(listOf(120, 60, 60, 60), listOf(200, 200, 200, 200), listOf(90, 90, 90), listOf(400, 10))) {
            val slots = knobSlots(want, 4, 316)
            slots.zipWithNext().forEach { (a, b) -> assertTrue("$want", a.x + a.w <= b.x) }
            assertTrue(slots.last().let { it.x + it.w } <= 316)
        }
        // chi ha bisogno di più spazio lo prende da chi ne ha d'avanzo
        assertTrue(knobSlots(listOf(120, 60, 60, 60), 4, 316)[0].w >= 120)
    }

    @Test fun textIsReadableOnEveryPedal() {
        val names = listOf(
            "Gate", "Comp", "Boost", "Drive", "EQ", "Chorus", "Phaser", "Delay", "Reverb", "IR", "NAM param", "Tremolo", "Wah",
            "Pitch", "Rotary", "Pad", "NAM",
        )
        for (skin in Skin.choices) for (name in names) for (on in listOf(true, false)) {
            val c = panelColors(skin, name, on)
            // le scritte stanno sotto le manopole: dal colore pieno fino al fondo del pannello
            for (back in listOf(c.mid, c.bottom)) assertTrue("$name $on", contrast(c.ink, back) >= 4.5)
        }
    }

    /** Pannelli della pagina Amp (§7z58): scritte leggibili in ogni punto del metallo, e il colore è quello della skin. */
    @Test fun ampPanelIsReadableMetal() {
        for (skin in Skin.choices) for (on in listOf(true, false)) {
            val c = pedalColors(tokensFor(skin), "NAM", on)
            for (back in listOf(c.top, c.mid, c.bottom)) assertTrue("$skin $on", contrast(c.ink, back) >= 4.5)
        }
        val gold = pedalColors(tokensFor(Skin.CLASSIC_M), "NAM", true).mid
        val silver = pedalColors(tokensFor(Skin.CLASSIC_F), "NAM", true).mid
        assertTrue("oro in Classic M", gold.red - gold.blue > 0.3f)
        assertTrue("argento in Classic F", max(silver.red, max(silver.green, silver.blue)) - min(silver.red, min(silver.green, silver.blue)) < 0.03f)
    }

    private fun contrast(a: Color, b: Color): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    private fun luminance(c: Color): Double {
        fun lin(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }
}
