package org.nama2.android

import org.nama2.android.backup.Backup
import org.nama2.android.backup.ParamNames
import org.nama2.android.rig.MiniJson
import org.nama2.android.tone.LibCategory
import org.nama2.android.tone.LibKind
import org.nama2.android.tone.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("bk").toFile()
    private val fileOf: (String) -> File? = { s -> if (s.startsWith("file:")) File(java.net.URI(s)) else null }
    private val uriOf: (File) -> String = { it.toURI().toString() }

    private class Fixture(val lib: Library, val model: File, val ir: File, val folderModel: File, val prefs: Map<String, Any?>, val presets: Map<String, String>)

    private fun fixture(): Fixture {
        val lib = Library(tmp())
        val model = lib.save(LibKind.MODEL, "Marshall.nam", byteArrayOf(1, 2, 3), null, setOf(LibCategory.GUITAR))
        val folderModel = lib.save(LibKind.MODEL, "SLAMMIN_OD_1.nam", byteArrayOf(4, 5), "Dumble ODS", setOf(LibCategory.GUITAR, LibCategory.BASS))
        val ir = lib.save(LibKind.IR, "cab.wav", byteArrayOf(9, 9, 9, 9))
        val prefs = mapOf<String, Any?>(
            "skin" to 2, "easy" to true, "tuner_a4" to 432f, "chain_order" to "0,1,2",
            "model_uri_0" to uriOf(model), "ir_uri_2" to uriOf(ir), "p_0" to 3.5f, "p_5" to -2f,
            "input_dev" to "USB Audio", "rec_current" to "sess1", "pl_uri" to "content://x/y", "alias:file:///old" to "file:///new",
            "ir_uri_0" to "content://external/ir.wav", // non esportabile: sparisce
        )
        val global = MiniJson.write(mapOf("version" to 1, "presets" to listOf(
            mapOf("id" to "g1", "kind" to "global", "name" to "Rock", "data" to mapOf("models" to listOf(
                mapOf("slot" to 0, "uri" to uriOf(model), "name" to "Marshall.nam", "irUri" to uriOf(ir)),
                mapOf("slot" to 1, "uri" to uriOf(folderModel)),
            ))),
        )))
        return Fixture(lib, model, ir, folderModel, prefs, mapOf("global" to global))
    }

    private fun export(f: Fixture): ByteArray {
        val out = ByteArrayOutputStream()
        Backup.export(out, f.prefs, f.presets, f.lib, "0.2.0", "2026-11-05T21:00:00", fileOf)
        return out.toByteArray()
    }

    private fun names(zip: ByteArray): List<String> {
        val z = ZipInputStream(ByteArrayInputStream(zip)); val l = ArrayList<String>()
        while (true) { val e = z.nextEntry ?: break; l += e.name }
        return l
    }

    @Test fun roundTripReplace() {
        val f = fixture()
        val zip = export(f)
        val n = names(zip)
        assertEquals("manifest.json", n[0])
        assertTrue("library/models/Dumble ODS/SLAMMIN_OD_1.nam" in n)
        assertTrue("library/irs/cab.wav" in n)
        assertFalse(n.any { it.contains("session", ignoreCase = true) || it.contains("rec") })

        val lib2 = Library(tmp())
        val r = Backup.restore(ByteArrayInputStream(zip), lib2, emptyMap(), true, uriOf)
        assertEquals(2, r.report.models); assertEquals(1, r.report.irs); assertEquals(1, r.report.presets)

        val models = lib2.list(LibKind.MODEL)
        assertEquals(2, models.size)
        val od = models.first { it.name == "SLAMMIN_OD_1.nam" }
        assertEquals("Dumble ODS", od.group)
        assertEquals(setOf(LibCategory.GUITAR, LibCategory.BASS), od.categories)
        val mars = models.first { it.name == "Marshall.nam" }
        assertEquals(setOf(LibCategory.GUITAR), mars.categories)
        assertTrue(mars.file.readBytes().contentEquals(byteArrayOf(1, 2, 3)))

        // impostazioni
        assertEquals(2, r.prefs["skin"]); assertEquals(true, r.prefs["easy"]); assertEquals(432f, r.prefs["tuner_a4"])
        assertEquals("0,1,2", r.prefs["chain_order"])
        assertEquals(uriOf(mars.file), r.prefs["model_uri_0"])
        assertEquals(uriOf(lib2.list(LibKind.IR)[0].file), r.prefs["ir_uri_2"])
        assertEquals(3.5f, r.prefs["p_0"]); assertEquals(-2f, r.prefs["p_5"])
        // dati legati al telefono: mai
        for (k in listOf("input_dev", "rec_current", "pl_uri", "alias:file:///old")) assertFalse(r.prefs.containsKey(k))
        assertTrue("ir_uri_0" in r.removePrefs)
        // copia senza le scene di lavoro: quelle del telefono si tolgono, si riparte dai valori ripristinati
        assertTrue("scenes_work" in r.removePrefs)

        // preset: indirizzi sulla nuova libreria
        val g = MiniJson.parse(r.presets["global"]!!) as Map<*, *>
        val p = (g["presets"] as List<*>)[0] as Map<*, *>
        val ms = (p["data"] as Map<*, *>)["models"] as List<*>
        assertEquals(uriOf(mars.file), (ms[0] as Map<*, *>)["uri"])
        assertEquals(uriOf(od.file), (ms[1] as Map<*, *>)["uri"])
        assertFalse(r.presets["global"]!!.contains(f.model.parent!!))
    }

    @Test fun mergeKeepsExistingSettingsAndPresets() {
        val f = fixture()
        val zip = export(f)
        val lib2 = Library(tmp())
        val existing = MiniJson.write(mapOf("version" to 1, "presets" to listOf(
            mapOf("id" to "g1", "kind" to "global", "name" to "Mio", "data" to emptyMap<String, Any?>()),
            mapOf("id" to "g9", "kind" to "global", "name" to "Altro", "data" to emptyMap<String, Any?>()),
        )))
        val r = Backup.restore(ByteArrayInputStream(zip), lib2, mapOf("global" to existing), false, uriOf)
        assertTrue(r.prefs.isEmpty()); assertTrue(r.removePrefs.isEmpty())
        val list = (MiniJson.parse(r.presets["global"]!!) as Map<*, *>)["presets"] as List<*>
        assertEquals(listOf("g1", "g9"), list.map { (it as Map<*, *>)["id"] })
        assertEquals("Mio", (list[0] as Map<*, *>)["name"])
        assertEquals(2, lib2.list(LibKind.MODEL).size) // i file si aggiungono comunque
    }

    @Test fun mergeAddsNewPresetIds() {
        val f = fixture()
        val existing = MiniJson.write(mapOf("version" to 1, "presets" to listOf(
            mapOf("id" to "zz", "kind" to "global", "name" to "Altro", "data" to emptyMap<String, Any?>()))))
        val r = Backup.restore(ByteArrayInputStream(export(f)), Library(tmp()), mapOf("global" to existing), false, uriOf)
        val list = (MiniJson.parse(r.presets["global"]!!) as Map<*, *>)["presets"] as List<*>
        assertEquals(listOf("zz", "g1"), list.map { (it as Map<*, *>)["id"] })
    }

    @Test fun restoreTwiceDoesNotDuplicateFiles() {
        val zip = export(fixture())
        val lib2 = Library(tmp())
        Backup.restore(ByteArrayInputStream(zip), lib2, emptyMap(), true, uriOf)
        Backup.restore(ByteArrayInputStream(zip), lib2, emptyMap(), true, uriOf)
        assertEquals(2, lib2.list(LibKind.MODEL).size); assertEquals(1, lib2.list(LibKind.IR).size)
    }

    @Test fun rejectsFilesThatAreNotBackups() {
        fun reason(bytes: ByteArray): Backup.Reason? = try {
            Backup.restore(ByteArrayInputStream(bytes), Library(tmp()), emptyMap(), true, uriOf); null
        } catch (e: Backup.BackupException) { e.reason }
        fun zipOf(vararg e: Pair<String, String>): ByteArray {
            val o = ByteArrayOutputStream()
            ZipOutputStream(o).use { z -> for ((n, t) in e) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
            return o.toByteArray()
        }
        assertEquals(Backup.Reason.NOT_A_BACKUP, reason(zipOf("a.txt" to "x")))
        assertEquals(Backup.Reason.NOT_A_BACKUP, reason(zipOf("manifest.json" to "{\"format\":\"altro\",\"version\":1}")))
        assertEquals(Backup.Reason.TOO_NEW, reason(zipOf("manifest.json" to "{\"format\":\"${Backup.FORMAT}\",\"version\":99}")))
        assertEquals(Backup.Reason.NOT_A_BACKUP, reason("non è uno zip".toByteArray()))
    }

    @Test fun maliciousPathsStayInsideTheLibrary() {
        val root = tmp(); val lib = Library(File(root, "lib"))
        val o = ByteArrayOutputStream()
        ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write("{\"format\":\"${Backup.FORMAT}\",\"version\":1}".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("library/models/../../evil.nam")); z.write(byteArrayOf(1)); z.closeEntry()
            z.putNextEntry(ZipEntry("library/models/../../../etc/passwd")); z.write(byteArrayOf(2)); z.closeEntry()
        }
        Backup.restore(ByteArrayInputStream(o.toByteArray()), lib, emptyMap(), true, uriOf)
        assertFalse(File(root, "evil.nam").exists())
        assertTrue(lib.list(LibKind.MODEL).all { lib.owns(it.file) })
    }

    @Test fun paramNamesMatchParamObject() {
        val fields = Param::class.java.declaredFields.filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType && it.name != "COUNT" }
        assertEquals(Param.COUNT, ParamNames.ALL.size)
        for (fl in fields) {
            fl.isAccessible = true
            val idx = fl.getInt(null)
            if (idx in 0 until Param.COUNT && fl.name in ParamNames.ALL) assertEquals(fl.name, ParamNames.ALL[idx])
        }
        for ((i, n) in ParamNames.ALL.withIndex()) {
            if (i in Param.FX2_BASE until Param.FX2_END) { // secondi esemplari (split): il nome del primo con «_2»
                assertEquals(ParamNames.ALL[Param.FX_IDS[i - Param.FX2_BASE]] + "_2", n)
                assertEquals(i, Param.fx2(Param.FX_IDS[i - Param.FX2_BASE]))
                continue
            }
            if (i >= Param.FX2_END && (i - Param.FX2_END) % 2 == 1) { // in coda: il secondo esemplare subito dopo il primo
                assertEquals(ParamNames.ALL[i - 1] + "_2", n)
                assertEquals(i, Param.fx2(i - 1))
                assertEquals(i - 1, Param.fx1(i))
                continue
            }
            val fl = fields.firstOrNull { it.name == n } ?: fail("manca Param.$n").let { return }
            fl.isAccessible = true
            assertEquals(n, i, fl.getInt(null))
        }
        assertEquals(Param.FX2_BASE, ParamNames.NAMED.size)
        assertEquals(Param.FX_COUNT, Param.FX_IDS.size)
        assertNull(ParamNames.indexOf("NON_ESISTE"))
        assertNotNull(ParamNames.indexOf("INPUT_GAIN_DB"))
    }
}
