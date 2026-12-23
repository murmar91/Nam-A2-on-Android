@file:Suppress("UNCHECKED_CAST")

package org.nama2.android.backup

import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.list
import org.nama2.android.rig.obj
import org.nama2.android.rig.str
import org.nama2.android.tone.LibCategory
import org.nama2.android.tone.LibKind
import org.nama2.android.tone.Library
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup completo dell'app: un file zip con impostazioni, preset, modelli e IR (con cartelle e categorie).
 * NON contiene mai le sessioni registrate, né dati legati a questo telefono (scheda audio scelta, dispositivi
 * Bluetooth, latenze misurate). Logica pura, senza Android: provata nei test. Il formato è descritto in README.txt dentro il file.
 *
 *     manifest.json            formato e versione
 *     README.txt               descrizione del formato (per chi lo legge da un'altra piattaforma)
 *     settings.json            "prefs" (impostazioni) e "params" (valori degli effetti, per NOME)
 *     presets/<tipo>.json      preset globali, di pedalboard e di effetto
 *     library/index.json       categorie dei file della libreria
 *     library/models|irs/...   i file, in cartelle come nella Libreria
 *
 * I file citati da preset e impostazioni si scrivono come «lib:<percorso nel file>» invece dell'indirizzo del telefono.
 */
object Backup {
    const val FORMAT = "nam-a2-player-backup"
    const val VERSION = 1
    const val LIB_PREFIX = "lib:"
    private const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    private const val MAX_ENTRIES = 20_000

    enum class Type { INT, FLOAT, BOOL, STRING, URI }

    /** Impostazioni portabili (chiave nelle preferenze → tipo). Il resto non si esporta. */
    val SETTINGS: Map<String, Type> = linkedMapOf(
        "skin" to Type.INT, "easy" to Type.BOOL,
        "buffer_bursts" to Type.INT, "min_latency" to Type.BOOL, "sample_rate_pref" to Type.INT, "input_channel" to Type.INT,
        "slot_full_0" to Type.BOOL, "slot_full_1" to Type.BOOL, "auto_start" to Type.BOOL,
        "chain_order" to Type.STRING, "type_mem" to Type.STRING,
        // split (7z31): la fila con i segnaposti e l'interruttore (un backup di prima ha solo chain_order: vale quello)
        "chain_topo" to Type.STRING, "split_on" to Type.BOOL,
        "active_global" to Type.STRING,
        // scene del suono attuale (2/12): vanno con i valori `p_<indice>`, altrimenti la scena attiva non sarebbe più quella
        "scenes_work" to Type.STRING,
        "midi_map" to Type.STRING,
        // pedaliera della vista Performance (2/12): tasti, modalità, assegnazioni
        "perf_setup" to Type.STRING,
        "display_style" to Type.INT, "tuner_a4" to Type.FLOAT, "tuner_mute" to Type.BOOL,
        "pl_skip" to Type.INT, "pl_preroll" to Type.INT, "pl_volume" to Type.FLOAT, "pl_snap_div" to Type.INT,
        "model_uri_0" to Type.URI, "model_uri_1" to Type.URI,
        "ir_uri_0" to Type.URI, "ir_uri_1" to Type.URI, "ir_uri_2" to Type.URI, "ir_uri_3" to Type.URI,
    )

    private val PRESET_KINDS = listOf("global", "effect")

    class Report(var models: Int = 0, var irs: Int = 0, var presets: Int = 0, var settings: Int = 0)

    enum class Reason { NOT_A_BACKUP, TOO_NEW, CORRUPT }
    class BackupException(val reason: Reason, detail: String = reason.name) : Exception(detail)

    // ---------------------------------------------------------------------------------------- esportazione

    private class Entry(val key: String, val file: File, val kind: LibKind, val categories: Set<LibCategory>)

    /**
     * @param prefs  tutte le preferenze dell'app (si prendono solo quelle di [SETTINGS] e i valori `p_<indice>`)
     * @param presetTexts testo dei file dei preset, per tipo ("global", "effect")
     * @param fileOf da un indirizzo salvato (come «file:///…») al file locale, o null se non è un file
     */
    fun export(
        out: OutputStream, prefs: Map<String, Any?>, presetTexts: Map<String, String>, library: Library,
        appVersion: String, createdAt: String, fileOf: (String) -> File?,
    ): Report {
        val report = Report()
        // elenco dei file della libreria, con un percorso unico nel zip (i file dei vecchi percorsi vanno sciolti)
        val used = HashSet<String>()
        val entries = ArrayList<Entry>()
        for (kind in LibKind.entries) {
            for (item in library.list(kind)) {
                val folder = if (item.legacy) null else item.group
                var key = "library/${kind.dir}/" + (folder?.let { "$it/" } ?: "") + item.name
                var n = 2
                while (!used.add(key.lowercase())) {
                    val base = item.name.dropLast(kind.ext.length + 1)
                    key = "library/${kind.dir}/" + (folder?.let { "$it/" } ?: "") + "$base ($n).${kind.ext}"
                    n++
                }
                entries += Entry(key, item.file, kind, item.categories)
            }
        }
        val keyByPath = HashMap<String, String>()
        for (e in entries) keyByPath[canon(e.file)] = e.key
        fun portable(uri: String): String? = fileOf(uri)?.let { keyByPath[canon(it)] }?.let { LIB_PREFIX + it }

        ZipOutputStream(out).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            // impostazioni
            val settings = LinkedHashMap<String, Any?>()
            for ((k, t) in SETTINGS) {
                val v = prefs[k] ?: continue
                when (t) {
                    Type.URI -> (v as? String)?.let { portable(it) }?.let { settings[k] = it }
                    Type.INT -> (v as? Number)?.let { settings[k] = it.toInt() }
                    Type.FLOAT -> (v as? Number)?.let { settings[k] = it.toDouble() }
                    Type.BOOL -> (v as? Boolean)?.let { settings[k] = it }
                    Type.STRING -> (v as? String)?.let { settings[k] = it }
                }
            }
            val params = LinkedHashMap<String, Any?>()
            ParamNames.ALL.forEachIndexed { i, name -> (prefs["p_$i"] as? Number)?.let { params[name] = it.toDouble() } }
            report.settings = settings.size + params.size

            val presets = LinkedHashMap<String, String>()
            for (k in PRESET_KINDS) {
                val text = presetTexts[k] ?: continue
                val mapped = mapPresetUris(text) { portable(it) ?: it } ?: continue
                presets[k] = mapped
                report.presets += countPresets(mapped)
            }
            report.models = entries.count { it.kind == LibKind.MODEL }
            report.irs = entries.count { it.kind == LibKind.IR }

            put("manifest.json", MiniJson.write(linkedMapOf(
                "format" to FORMAT, "version" to VERSION, "app" to "NAM A2 on Android", "appVersion" to appVersion,
                "createdAt" to createdAt,
                "counts" to linkedMapOf("models" to report.models, "irs" to report.irs, "presets" to report.presets),
                "notIncluded" to listOf("recordedSessions", "audioDevices", "bluetoothDevices", "measuredLatency"),
            )))
            put("README.txt", README)
            put("settings.json", MiniJson.write(linkedMapOf("version" to VERSION, "prefs" to settings, "params" to params)))
            for ((k, text) in presets) put("presets/$k.json", text)
            put("library/index.json", MiniJson.write(linkedMapOf(
                "version" to VERSION,
                "items" to entries.filter { it.categories.isNotEmpty() }.map {
                    linkedMapOf("key" to it.key, "categories" to it.categories.map { c -> c.id })
                },
            )))
            for (e in entries) {
                zip.putNextEntry(ZipEntry(e.key))
                e.file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return report
    }

    private fun canon(f: File) = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)

    // ---------------------------------------------------------------------------------------- ripristino

    /** Quello che il ripristino ha deciso di scrivere: l'app lo applica (preferenze e file dei preset). */
    class Restored(
        /** Preferenze da scrivere (chiave → Int, Float, Boolean o String). */
        val prefs: Map<String, Any?>,
        /** Preferenze da togliere (per esempio il modello caricato, se nel backup non c'era). */
        val removePrefs: Set<String>,
        /** Nuovo testo dei file dei preset, per tipo. */
        val presets: Map<String, String>,
        val report: Report,
    )

    /**
     * Legge un backup. I file vanno subito nella [library] (senza mai cancellare o sovrascrivere quelli che ci sono).
     * @param replace true = usa impostazioni e preset del backup; false = «unisci»: aggiunge file e preset nuovi
     *   senza toccare impostazioni e preset presenti (a parità di id vince quello già nell'app).
     * @param existingPresets testo attuale dei file dei preset, per tipo
     * @param uriOf indirizzo da salvare per un file della libreria (come «file:///…»)
     */
    fun restore(
        input: InputStream, library: Library, existingPresets: Map<String, String>, replace: Boolean, uriOf: (File) -> String,
    ): Restored {
        val report = Report()
        val zip = ZipInputStream(input)
        var count = 0
        var manifestOk = false
        var settingsText: String? = null
        var indexText: String? = null
        val incoming = LinkedHashMap<String, String>()
        val fileByKey = HashMap<String, File>()
        try {
            while (true) {
                val e = zip.nextEntry ?: break
                if (++count > MAX_ENTRIES) throw BackupException(Reason.CORRUPT, "troppi elementi")
                if (e.isDirectory) continue
                val name = e.name
                if (!manifestOk && name != "manifest.json") throw BackupException(Reason.NOT_A_BACKUP)
                when {
                    name == "manifest.json" -> {
                        val m = MiniJson.parse(String(readBounded(zip), Charsets.UTF_8)) as? Map<String, Any?>
                            ?: throw BackupException(Reason.NOT_A_BACKUP)
                        if (m.str("format") != FORMAT) throw BackupException(Reason.NOT_A_BACKUP)
                        if (((m["version"] as? Number)?.toInt() ?: 0) > VERSION) throw BackupException(Reason.TOO_NEW)
                        manifestOk = true
                    }
                    name == "settings.json" -> settingsText = String(readBounded(zip), Charsets.UTF_8)
                    name == "library/index.json" -> indexText = String(readBounded(zip), Charsets.UTF_8)
                    name.startsWith("presets/") && name.endsWith(".json") -> {
                        val kind = name.removePrefix("presets/").removeSuffix(".json")
                        if (kind in PRESET_KINDS) incoming[kind] = String(readBounded(zip), Charsets.UTF_8)
                    }
                    name.startsWith("library/models/") || name.startsWith("library/irs/") -> {
                        val kind = if (name.startsWith("library/models/")) LibKind.MODEL else LibKind.IR
                        val rest = name.removePrefix("library/${kind.dir}/").split('/').filter { it.isNotEmpty() }
                        if (rest.isEmpty()) continue
                        val fileName = rest.last()
                        // solo i file del tipo giusto: Library.save aggiunge l'estensione, qui si scarta il resto
                        if (!fileName.endsWith("." + kind.ext, ignoreCase = true)) continue
                        val saved = library.save(kind, fileName, readBounded(zip), rest.dropLast(1).firstOrNull())
                        fileByKey[name] = saved
                        if (kind == LibKind.MODEL) report.models++ else report.irs++
                    }
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: java.io.IOException) {
            throw BackupException(Reason.CORRUPT, e.message ?: "illeggibile")
        } catch (e: java.util.zip.ZipException) {
            throw BackupException(Reason.CORRUPT, e.message ?: "zip")
        }
        if (!manifestOk) throw BackupException(Reason.NOT_A_BACKUP)

        // categorie
        (MiniJson.parse(indexText ?: "") as? Map<String, Any?>)?.list("items")?.forEach { it ->
            @Suppress("UNCHECKED_CAST")
            val m = it as? Map<String, Any?> ?: return@forEach
            val f = fileByKey[m.str("key") ?: return@forEach] ?: return@forEach
            val cats = (m.list("categories") ?: emptyList()).mapNotNull { c -> (c as? String)?.let { LibCategory.fromId(it) } }.toSet()
            if (cats.isNotEmpty()) library.setCategories(listOf(f), cats)
        }

        fun resolve(uri: String): String? =
            if (uri.startsWith(LIB_PREFIX)) fileByKey[uri.removePrefix(LIB_PREFIX)]?.let(uriOf) else uri

        // preset
        val presets = LinkedHashMap<String, String>()
        for ((k, text) in incoming) {
            val mapped = mapPresetUris(text) { resolve(it) } ?: continue
            presets[k] = mergePresets(existingPresets[k], mapped, replace)
            report.presets += countPresets(mapped)
        }

        // impostazioni (solo in «sostituisci»)
        val prefs = LinkedHashMap<String, Any?>()
        val remove = HashSet<String>()
        if (replace) {
            val s = MiniJson.parse(settingsText ?: "") as? Map<String, Any?>
            val sp = s?.obj("prefs")
            for ((k, t) in SETTINGS) {
                val v = sp?.get(k)
                // un indirizzo che manca si toglie; le scene di lavoro anche (copia di prima: si ripartirà dai valori ripristinati)
                if (v == null) { if (t == Type.URI || k == "scenes_work") remove += k; continue }
                when (t) {
                    Type.INT -> (v as? Number)?.let { prefs[k] = it.toInt() }
                    Type.FLOAT -> (v as? Number)?.let { prefs[k] = it.toFloat() }
                    Type.BOOL -> (v as? Boolean)?.let { prefs[k] = it }
                    Type.STRING -> (v as? String)?.let { prefs[k] = it }
                    Type.URI -> {
                        val u = (v as? String)?.let { resolve(it) }
                        if (u != null) prefs[k] = u else remove += k
                    }
                }
            }
            s?.obj("params")?.forEach { (name, v) ->
                val i = ParamNames.indexOf(name) ?: return@forEach
                (v as? Number)?.let { prefs["p_$i"] = it.toFloat() }
            }
            report.settings = prefs.size
        }
        return Restored(prefs, remove, presets, report)
    }

    private fun readBounded(zip: InputStream): ByteArray {
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(chunk)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY_BYTES) throw BackupException(Reason.CORRUPT, "elemento troppo grande")
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }

    // ---------------------------------------------------------------------------------------- preset

    /**
     * Riscrive gli indirizzi dei file («uri», «irUri») nei modelli dei preset. [f] dà il nuovo indirizzo,
     * o null per togliere la voce. Ritorna null se il testo non è un file di preset valido.
     */
    internal fun mapPresetUris(text: String, f: (String) -> String?): String? {
        @Suppress("UNCHECKED_CAST")
        val root = MiniJson.parse(text) as? Map<String, Any?> ?: return null
        val list = root.list("presets") ?: return null
        val out = list.map { p ->
            @Suppress("UNCHECKED_CAST")
            val pm = p as? Map<String, Any?> ?: return@map p
            val data = pm.obj("data") ?: return@map pm
            val models = data.list("models") ?: return@map pm
            val newModels = models.map { m ->
                @Suppress("UNCHECKED_CAST")
                val mm = m as? Map<String, Any?> ?: return@map m
                val r = LinkedHashMap<String, Any?>()
                for ((k, v) in mm) {
                    if ((k == "uri" || k == "irUri") && v is String) f(v)?.let { r[k] = it } else r[k] = v
                }
                r
            }
            pm + ("data" to (data + ("models" to newModels)))
        }
        return MiniJson.write(LinkedHashMap(root).also { it["presets"] = out })
    }

    internal fun countPresets(text: String): Int =
        (MiniJson.parse(text) as? Map<String, Any?>)?.list("presets")?.size ?: 0

    /** Sostituisci: il testo del backup. Unisci: i preset presenti restano, si aggiungono quelli con id nuovo. */
    internal fun mergePresets(existing: String?, incoming: String, replace: Boolean): String {
        if (replace || existing == null) return incoming
        @Suppress("UNCHECKED_CAST")
        val ex = MiniJson.parse(existing) as? Map<String, Any?> ?: return incoming
        @Suppress("UNCHECKED_CAST")
        val inc = MiniJson.parse(incoming) as? Map<String, Any?> ?: return existing
        val exList = ex.list("presets") ?: emptyList()
        val ids = exList.mapNotNull { (it as? Map<*, *>)?.get("id") as? String }.toSet()
        val added = (inc.list("presets") ?: emptyList()).filter { (it as? Map<*, *>)?.get("id") as? String !in ids }
        return MiniJson.write(LinkedHashMap(ex).also { it["presets"] = exList + added })
    }

    private const val README = """NAM A2 on Android - backup / backup
Format: $FORMAT, version $VERSION. A zip file with UTF-8 JSON and the original model (.nam) and impulse response (.wav) files.

manifest.json        format, version, app version, counts
settings.json        "prefs": app settings (types: int, float, bool, string); "params": effect values by NAME (floats)
presets/*.json       global, pedalboard and effect presets. Files they use are written as "lib:<path inside this zip>"
library/index.json   categories (guitar / bass / other) of library files
library/models|irs/  the files, in the same folders as the in-app Library

Not included on purpose: recorded sessions, selected audio devices, Bluetooth devices, measured latency.
Restore modes: "merge" adds files and presets without touching current ones; "replace" also uses the backup's settings and presets.
"""
}
