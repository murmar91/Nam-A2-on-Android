package org.nama2.android

import org.nama2.android.tone.LibCategory
import org.nama2.android.tone.LibKind
import org.nama2.android.tone.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("lib").toFile()

    @Test
    fun sameContentIsReusedAndDifferentContentGetsANewName() {
        val lib = Library(tmp())
        val a = lib.save(LibKind.MODEL, "Marshall.nam", byteArrayOf(1, 2, 3))
        val b = lib.save(LibKind.MODEL, "Marshall.nam", byteArrayOf(1, 2, 3))
        val c = lib.save(LibKind.MODEL, "Marshall.nam", byteArrayOf(9, 9))
        assertEquals(a, b)
        assertEquals("Marshall (2).nam", c.name)
        assertEquals(2, lib.list(LibKind.MODEL).size)
        assertTrue(lib.list(LibKind.IR).isEmpty())
    }

    @Test
    fun namesAreSafeAndGetTheRightExtension() {
        val lib = Library(tmp())
        assertEquals("evil.wav", lib.safeName(LibKind.IR, "../../evil"))
        assertEquals("a_b.nam", lib.safeName(LibKind.MODEL, "a:b"))
        assertEquals("model.nam", lib.safeName(LibKind.MODEL, "  "))
        val f = lib.save(LibKind.IR, "../../etc/cab", byteArrayOf(5))
        assertTrue(lib.owns(f))
        assertEquals("cab.wav", f.name)
    }

    @Test
    fun legacyFolderIsListedAndOwnedButNotWritten() {
        val root = tmp(); val old = tmp()
        File(old, "abc123").mkdirs()
        File(old, "abc123/Fender.nam").writeBytes(byteArrayOf(7))
        val lib = Library(root, mapOf(LibKind.MODEL to listOf(old)))
        val l = lib.list(LibKind.MODEL)
        assertEquals(1, l.size)
        assertTrue(l[0].legacy)
        assertTrue(lib.owns(l[0].file))
        assertFalse(lib.owns(File(tmp(), "x.nam")))
        assertTrue(lib.delete(l[0]))
        assertTrue(lib.list(LibKind.MODEL).isEmpty())
    }

    @Test
    fun deleteRefusesFilesOutsideTheLibrary() {
        val lib = Library(tmp())
        val outside = File(tmp(), "keep.nam").also { it.writeBytes(byteArrayOf(1)) }
        assertFalse(lib.delete(org.nama2.android.tone.LibItem("keep.nam", outside, 1, 0)))
        assertTrue(outside.exists())
    }

    @Test
    fun profileFolderGroupsFilesAndIsRemovedWhenEmpty() {
        val lib = Library(tmp())
        val a = lib.save(LibKind.MODEL, "clean.nam", byteArrayOf(1), folder = "Fender Bassman 59")
        lib.save(LibKind.MODEL, "crunch.nam", byteArrayOf(2), folder = "Fender Bassman 59")
        lib.save(LibKind.MODEL, "solo.nam", byteArrayOf(3))
        val items = lib.list(LibKind.MODEL)
        assertEquals(3, items.size)
        assertEquals(setOf("Fender Bassman 59"), items.mapNotNull { it.group }.toSet())
        assertEquals(1, items.count { it.group == null })
        // stesso contenuto nella stessa cartella: riusato, nessun doppione
        assertEquals(a, lib.save(LibKind.MODEL, "clean.nam", byteArrayOf(1), folder = "Fender Bassman 59"))
        // cartelle diverse non si mescolano nemmeno con lo stesso nome file
        val other = lib.save(LibKind.MODEL, "clean.nam", byteArrayOf(1), folder = "Altro profilo")
        assertTrue(other != a)
        assertTrue(lib.deleteGroup(items.filter { it.group == "Fender Bassman 59" }))
        assertFalse(a.parentFile!!.exists())
        assertEquals(2, lib.list(LibKind.MODEL).size)
    }

    @Test
    fun folderNamesAreSafe() {
        val lib = Library(tmp())
        assertEquals("evil", lib.safeFolder("../../evil"))
        assertEquals("a_b", lib.safeFolder("a:b."))
        assertEquals("profilo", lib.safeFolder("..."))
        val f = lib.save(LibKind.IR, "x.wav", byteArrayOf(1), folder = "../fuori")
        assertTrue(lib.owns(f)); assertEquals("fuori", f.parentFile!!.name)
    }

    @Test
    fun categoriesAreStoredPerFileAndSurviveReload() {
        val root = tmp()
        val lib = Library(root)
        lib.save(LibKind.MODEL, "g.nam", byteArrayOf(1), categories = setOf(LibCategory.GUITAR))
        lib.save(LibKind.MODEL, "gb.nam", byteArrayOf(2), folder = "Pack", categories = setOf(LibCategory.GUITAR, LibCategory.BASS))
        lib.save(LibKind.MODEL, "n.nam", byteArrayOf(3))
        val again = Library(root).list(LibKind.MODEL).associateBy { it.name }
        assertEquals(setOf(LibCategory.GUITAR), again["g.nam"]!!.categories)
        assertEquals(setOf(LibCategory.GUITAR, LibCategory.BASS), again["gb.nam"]!!.categories)
        assertTrue(again["n.nam"]!!.categories.isEmpty())
        // correzione manuale, e togliere la categoria
        lib.setCategories(listOf(again["n.nam"]!!.file), setOf(LibCategory.BASS))
        lib.setCategories(listOf(again["g.nam"]!!.file), emptySet())
        val fixed = lib.list(LibKind.MODEL).associateBy { it.name }
        assertEquals(setOf(LibCategory.BASS), fixed["n.nam"]!!.categories)
        assertTrue(fixed["g.nam"]!!.categories.isEmpty())
        // eliminando il file sparisce anche la riga dell'indice
        lib.delete(fixed["n.nam"]!!)
        assertFalse(File(root, "categories.txt").readText().contains("n.nam"))
    }

    @Test
    fun profileImageIsKeptWithTheFileAndRemovedWithIt() {
        val lib = Library(tmp())
        val img = byteArrayOf(7, 7, 7)
        val loose = lib.save(LibKind.MODEL, "solo.nam", byteArrayOf(1), image = img)
        val inFolder = lib.save(LibKind.MODEL, "a.nam", byteArrayOf(2), folder = "Profilo", image = img)
        val items = lib.list(LibKind.MODEL).associateBy { it.name }
        assertTrue(items["solo.nam"]!!.image?.readBytes()?.contentEquals(img) == true)
        assertTrue(items["a.nam"]!!.image != null)
        assertTrue(lib.save(LibKind.MODEL, "senza.nam", byteArrayOf(3)).let { lib.list(LibKind.MODEL).first { i -> i.name == "senza.nam" }.image == null })
        lib.delete(items["solo.nam"]!!)
        assertFalse(File(loose.parentFile, ".solo.nam.jpg").exists())
        lib.delete(items["a.nam"]!!)
        assertFalse(inFolder.parentFile!!.exists())
    }
}
