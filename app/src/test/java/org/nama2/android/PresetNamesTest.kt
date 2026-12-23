package org.nama2.android

import org.nama2.android.rig.FactoryEffects
import org.nama2.android.rig.FactorySounds
import org.nama2.android.rig.MattfigPack
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.PresetNames
import org.nama2.android.rig.PresetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** I preset inclusi hanno nomi in inglese in ogni lingua dell'app (§7z54), anche quelli già installati con il nome italiano. */
class PresetNamesTest {
    private val pack = MattfigPack.parse(
        listOf("src/main/assets", "app/src/main/assets").map { File(it, MattfigPack.INDEX) }.first { it.isFile }.readText(),
    )!!
    private val names = FactoryEffects.presets().map { it.name } + FactorySounds.presets("file:///a.nam").map { it.name } +
        pack.presets.map { it.name }

    private fun preset(id: String, name: String, kind: PresetKind = PresetKind.EFFECT) =
        Preset(id, kind, name, -1, mapOf("params" to mapOf("1" to 0.5)))

    /** Una lettera accentata o una parola italiana: quel nome è da tradurre. */
    @Test fun nomiInInglese() {
        val italian = Regex(
            "[àèéìòù]|\\b(e|di|da|del|dell|della|dalla|con|senza|per|su|più|anni|stadi|lento|veloce|morbido|pulito|sporco|caldo|scuro|" +
                "largo|lungo|basso|chitarra|organo|ottava|ottave|assolo|ritmica|puntato|nastro|stile|medio|spinto|profondo|classico)\\b",
            RegexOption.IGNORE_CASE,
        )
        for (n in names + PresetNames.ENGLISH.values + Preset.UNNAMED) assertFalse(n, italian.containsMatchIn(n))
    }

    /** I nomi vecchi portano a quelli di adesso; fanno eccezione i cinque «POG» e i cinque di mattfig che oggi sono altri preset. */
    @Test fun iNomiVecchiPortanoAQuelliDiAdesso() {
        assertTrue(PresetNames.ENGLISH.keys.none { it in names })
        assertEquals(10, PresetNames.ENGLISH.values.count { it !in names })
        for (p in pack.presets) for (old in p.previous) assertTrue(old.name, old.name in names || old.name in PresetNames.ENGLISH)
    }

    @Test fun cambianoSoloIPresetDellAppColNomeDiPrima() {
        assertEquals("Edge · dotted 1/8", PresetNames.english(preset("fx-dly-edge", "Edge · 1/8 puntato")))
        assertNull("rinominato dall'utente", PresetNames.english(preset("fx-dly-edge", "Il mio delay")))
        assertNull("preset dell'utente", PresetNames.english(preset("0b6c1f", "Edge · 1/8 puntato")))
        assertNull("già in inglese", PresetNames.english(preset("fx-dly-edge", "Edge · dotted 1/8")))
    }

    /** Nell'archivio cambia solo il nome: valori e posto (il numero MIDI) restano. */
    @Test fun lArchivioCambiaSoloIlNome() {
        val dir = Files.createTempDirectory("presets").toFile()
        try {
            val store = PresetStore(dir)
            store.save(preset("mio", "Il mio", PresetKind.GLOBAL))
            store.save(preset("factory-grinta", "Amp A2 · più grinta", PresetKind.GLOBAL))
            store.save(preset("mattfig-06", "Edge · chime e delay puntato", PresetKind.GLOBAL))
            assertTrue(store.renameAll(PresetKind.GLOBAL, PresetNames::english))
            val after = PresetStore(dir).list(PresetKind.GLOBAL) // riletto dal disco
            assertEquals(listOf("mio", "factory-grinta", "mattfig-06"), after.map { it.id })
            assertEquals(listOf("Il mio", "Amp A2 · more grit", "Edge · chime and dotted delay"), after.map { it.name })
            for (p in after) assertEquals(0.5, ((p.data["params"] as Map<*, *>)["1"] as Number).toDouble(), 0.0)
            assertFalse("la seconda volta non c'è niente da cambiare", store.renameAll(PresetKind.GLOBAL, PresetNames::english))
        } finally {
            dir.deleteRecursively()
        }
    }
}
