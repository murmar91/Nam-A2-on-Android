package org.nama2.android

import org.nama2.android.ui.Skin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Skin offerte e skin salvate (§7z29): Minimal e Notte restano nel codice ma non si scelgono più. */
class SkinTest {
    @Test fun onlyClassicSkinsAreOffered() {
        assertEquals(listOf(Skin.CLASSIC_M, Skin.CLASSIC_F), Skin.choices)
        assertFalse(Skin.MINIMAL.offered)
        assertFalse(Skin.NIGHT.offered)
    }

    @Test fun savedIndexKeepsItsMeaning() {
        // l'indice è quello salvato nelle impostazioni e nel backup: l'ordine non deve cambiare
        assertEquals(listOf(0, 1, 2, 3), listOf(Skin.MINIMAL, Skin.NIGHT, Skin.CLASSIC_M, Skin.CLASSIC_F).map { it.ordinal })
        assertEquals(Skin.CLASSIC_M, Skin.fromId(Skin.CLASSIC_M.ordinal))
        assertEquals(Skin.CLASSIC_F, Skin.fromId(Skin.CLASSIC_F.ordinal))
    }

    @Test fun hiddenOrUnknownSkinBecomesClassicM() {
        assertEquals(Skin.CLASSIC_M, Skin.fromId(Skin.MINIMAL.ordinal))
        assertEquals(Skin.CLASSIC_M, Skin.fromId(Skin.NIGHT.ordinal))
        assertEquals(Skin.CLASSIC_M, Skin.fromId(-1))
        assertEquals(Skin.CLASSIC_M, Skin.fromId(99))
    }
}
