package org.nama2.android

import org.nama2.android.tone.LibCategory
import org.nama2.android.tone.LibKind
import org.nama2.android.tone.LibNames
import org.nama2.android.tone.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibNamesTest {
    @Test
    fun cleanRemovesExtensionAndUnderscores() {
        assertEquals("SLAMMIN DUMBLE FORD OD 2", LibNames.clean("SLAMMIN_DUMBLE_FORD_OD_2.nam"))
        assertEquals("cab 1", LibNames.clean("cab_1.WAV"))
        assertEquals("King of Tone", LibNames.clean("King_of_Tone.pnam"))
    }

    @Test
    fun modelNameAlreadyInTheFileIsNotRepeated() {
        assertTrue(LibNames.repeats("SLAMMIN_DUMBLE_FORD_OD_MAIN_S", "SLAMMIN_DUMBLE_FORD_OD_MAIN_SM57.nam"))
        assertTrue(LibNames.repeats("Plexi 100W", "plexi-100w_di.nam"))
        assertFalse(LibNames.repeats("JCM 800", "model.nam"))
        assertFalse(LibNames.repeats("JCM 800", null))
        assertFalse(LibNames.repeats(" - ", "model.nam"))
    }

    @Test
    fun folderTitleDropsNamTail() {
        assertEquals("Dumble ODS 102 Ford Hyper Accuracy", LibNames.folderTitle("Dumble ODS _102 Ford Hyper Accuracy_ NAM Pack").replace("  ", " "))
        assertEquals("Marshall", LibNames.folderTitle("Marshall"))
    }

    @Test
    fun shortNamesStripCommonPrefix() {
        val s = LibNames.shortNames(listOf("DUMBLE_FORD_OD_1.nam", "DUMBLE_FORD_OD_2.nam", "DUMBLE_FORD_CLEAN.nam"))
        assertEquals(listOf("OD 1", "OD 2", "CLEAN"), s)
        assertEquals(listOf("A B"), LibNames.shortNames(listOf("A_B.nam")))
        assertEquals(listOf("X 1", "X"), LibNames.shortNames(listOf("X_1.nam", "X.nam")))
    }

    @Test
    fun searchIgnoresCaseAccentsAndNeedsAllWords() {
        assertTrue(LibNames.matches("fórd od", "DUMBLE_FORD_OD_1"))
        assertFalse(LibNames.matches("ford clean", "DUMBLE_FORD_OD_1"))
        assertTrue(LibNames.matches("  ", "qualsiasi"))
    }

    @Test
    fun renameGroupMovesFilesAndCategories() {
        val lib = Library(java.nio.file.Files.createTempDirectory("lib").toFile())
        val f = lib.save(LibKind.MODEL, "a.nam", byteArrayOf(1), "Vecchia", setOf(LibCategory.BASS))
        val r = lib.renameGroup(LibKind.MODEL, "Vecchia", "Nuova")
        assertNotNull(r)
        assertEquals("Nuova", r!!.first)
        assertTrue(r.second.containsKey(f))
        val l = lib.list(LibKind.MODEL)
        assertEquals(1, l.size)
        assertEquals("Nuova", l[0].group)
        assertEquals(setOf(LibCategory.BASS), l[0].categories)
        assertNull(lib.renameGroup(LibKind.MODEL, "Inesistente", "x"))
    }

    @Test
    fun renameGroupAvoidsExistingFolder() {
        val lib = Library(java.nio.file.Files.createTempDirectory("lib").toFile())
        lib.save(LibKind.IR, "a.wav", byteArrayOf(1), "A", emptySet())
        lib.save(LibKind.IR, "b.wav", byteArrayOf(2), "B", emptySet())
        assertEquals("B (2)", lib.renameGroup(LibKind.IR, "A", "B")!!.first)
    }
}
