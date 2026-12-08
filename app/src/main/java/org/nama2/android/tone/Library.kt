package org.nama2.android.tone

import java.io.File

/** Tipo di file della libreria: modelli NAM o risposte all'impulso (cabinet). */
enum class LibKind(val dir: String, val ext: String, val fallbackName: String) {
    MODEL("models", "nam", "model"),
    IR("irs", "wav", "ir"),
}

/** Un file della libreria. [legacy] = salvato da una versione precedente (scarico TONE3000, modello di serie). */
class LibItem(
    val name: String, val file: File, val size: Long, val modified: Long, val legacy: Boolean = false,
    /** Nome della cartella (per esempio il profilo TONE3000 con più modelli); null = file sciolto. */
    val group: String? = null,
    /** Categorie assegnate (vuoto = nessuna indicazione). */
    val categories: Set<LibCategory> = emptySet(),
    /** Immagine del profilo (miniatura JPEG scaricata con il modello da TONE3000); null = nessuna. */
    val image: File? = null,
)

/**
 * La libreria di modelli e IR dell'app: copie dei file caricati, nella memoria privata dell'app
 * (`files/library/models` e `files/library/irs`). Così i preset li ritrovano sempre, anche se il file di origine
 * viene spostato, il permesso di Android scade o si cambia telefono (il backup diretto porta con sé la cartella).
 * Logica pura, senza Android: provata nei test.
 *
 * @param legacyDirs cartelle delle versioni precedenti (per esempio `files/tone3000`): i file ci restano dove sono
 *   (i preset salvati li citano) ma compaiono nell'elenco.
 */
class Library(private val root: File, private val legacyDirs: Map<LibKind, List<File>> = emptyMap()) {

    private fun dir(kind: LibKind) = File(root, kind.dir)

    // ---- categorie: un indice di testo (`categories.txt`, una riga «percorso<TAB>id,id»); il percorso è relativo alla libreria ----
    private val indexFile get() = File(root, "categories.txt")

    private fun keyOf(file: File): String {
        val f = runCatching { file.canonicalFile }.getOrDefault(file)
        val r = runCatching { root.canonicalFile }.getOrDefault(root)
        return if (f.path.startsWith(r.path + File.separator)) f.path.removePrefix(r.path + File.separator) else f.path
    }

    @Synchronized private fun readIndex(): MutableMap<String, Set<LibCategory>> {
        val m = LinkedHashMap<String, Set<LibCategory>>()
        val lines = runCatching { indexFile.readLines() }.getOrDefault(emptyList())
        for (l in lines) {
            val i = l.lastIndexOf('\t')
            if (i <= 0) continue
            val cats = l.substring(i + 1).split(',').mapNotNull { LibCategory.fromId(it.trim()) }.toSet()
            if (cats.isNotEmpty()) m[l.substring(0, i)] = cats
        }
        return m
    }

    @Synchronized private fun writeIndex(m: Map<String, Set<LibCategory>>) {
        root.mkdirs()
        val tmp = File(root, ".categories.tmp")
        tmp.writeText(m.entries.joinToString("\n") { it.key + "\t" + it.value.joinToString(",") { c -> c.id } } + "\n")
        if (!tmp.renameTo(indexFile)) { tmp.delete() }
    }

    /** Assegna le categorie ai file (vuoto = le toglie). */
    fun setCategories(files: List<File>, cats: Set<LibCategory>) {
        val m = readIndex()
        files.forEach { if (cats.isEmpty()) m.remove(keyOf(it)) else m[keyOf(it)] = cats }
        writeIndex(m)
    }

    /** Nome sicuro: solo lettere, cifre e . _ ( ) - ; niente percorsi; estensione giusta per il tipo. */
    fun safeName(kind: LibKind, raw: String?): String {
        var n = (raw ?: "").substringAfterLast('/').substringAfterLast('\\').trim()
        n = n.map { if (it.isLetterOrDigit() || it in "._()- ") it else '_' }.joinToString("").trim().trimStart('.')
        if (n.length > 80) n = n.take(80)
        if (n.isEmpty()) n = kind.fallbackName
        if (!n.endsWith("." + kind.ext, ignoreCase = true)) n += "." + kind.ext
        return n
    }

    /** Nome sicuro di una cartella: stesse regole dei file, senza estensione. */
    fun safeFolder(raw: String?): String {
        var n = (raw ?: "").substringAfterLast('/').substringAfterLast('\\').trim()
        n = n.map { if (it.isLetterOrDigit() || it in "._()- ") it else '_' }.joinToString("").trim().trimStart('.').trimEnd('.', ' ')
        if (n.length > 80) n = n.take(80).trimEnd('.', ' ')
        return n.ifEmpty { "profilo" }
    }

    /** True se [file] sta già nella memoria dell'app gestita da questa libreria (compresi i vecchi percorsi). */
    fun owns(file: File): Boolean {
        val p = runCatching { file.canonicalPath }.getOrNull() ?: return false
        val roots = listOf(root) + legacyDirs.values.flatten()
        return roots.any { r -> runCatching { r.canonicalPath }.getOrNull()?.let { p.startsWith(it + File.separator) } == true }
    }

    /**
     * Salva una copia. Se esiste già un file con lo stesso contenuto lo riusa (e lo porta in cima all'elenco);
     * se esiste un file con lo stesso nome ma contenuto diverso aggiunge « (2)», « (3)»…
     */
    fun save(
        kind: LibKind, rawName: String?, bytes: ByteArray, folder: String? = null, categories: Set<LibCategory> = emptySet(),
        image: ByteArray? = null,
    ): File {
        val f = saveFile(kind, rawName, bytes, folder)
        if (categories.isNotEmpty()) setCategories(listOf(f), categories)
        if (image != null && image.isNotEmpty()) runCatching { imageFile(f, folder != null).writeBytes(image) }
        return f
    }

    /** Dove sta l'immagine di [f]: una per cartella (profilo con più file) oppure una accanto al file sciolto. File nascosti. */
    private fun imageFile(f: File, inFolder: Boolean) = File(f.parentFile, if (inFolder) ".cover.jpg" else ".${f.name}.jpg")

    private fun saveFile(kind: LibKind, rawName: String?, bytes: ByteArray, folder: String?): File {
        val d = if (folder == null) dir(kind) else File(dir(kind), safeFolder(folder))
        d.mkdirs()
        val name = safeName(kind, rawName)
        val base = name.dropLast(kind.ext.length + 1)
        var candidate = File(d, name)
        var n = 2
        while (candidate.exists()) {
            if (candidate.length() == bytes.size.toLong() && candidate.readBytes().contentEquals(bytes)) {
                candidate.setLastModified(System.currentTimeMillis())
                return candidate
            }
            candidate = File(d, "$base ($n).${kind.ext}")
            n++
        }
        // scrittura atomica: file temporaneo + rinomina (un'interruzione non lascia un file a metà)
        val tmp = File(d, ".${candidate.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(candidate)) { tmp.delete(); throw java.io.IOException("rename") }
        return candidate
    }

    /** I file del tipo richiesto, i più recenti per primi. */
    fun list(kind: LibKind): List<LibItem> {
        val out = ArrayList<LibItem>()
        val index = readIndex()
        fun scan(d: File, legacy: Boolean, depth: Int, group: String?) {
            val files = d.listFiles() ?: return
            for (f in files) {
                if (f.isDirectory) { if (depth > 0 && !f.name.startsWith(".")) scan(f, legacy, depth - 1, f.name); continue }
                if (f.name.startsWith(".") || !f.name.endsWith("." + kind.ext, ignoreCase = true)) continue
                out += LibItem(f.name, f, f.length(), f.lastModified(), legacy, group, index[keyOf(f)].orEmpty(),
                    imageFile(f, group != null).takeIf { it.isFile })
            }
        }
        scan(dir(kind), false, 1, null)
        legacyDirs[kind].orEmpty().forEach { scan(it, true, 1, null) }
        return out.sortedWith(compareByDescending<LibItem> { it.modified }.thenBy { it.name.lowercase() })
    }

    /** Toglie il file dalla libreria (solo se sta nella memoria dell'app). */
    fun delete(item: LibItem): Boolean {
        if (!(owns(item.file) && item.file.delete())) return false
        if (item.categories.isNotEmpty()) setCategories(listOf(item.file), emptySet())
        if (item.group == null) imageFile(item.file, false).delete()
        // una cartella rimasta vuota (solo nella libreria nuova) si toglie
        item.file.parentFile?.takeIf { item.group != null && !item.legacy && it.listFiles()?.none { f -> !f.name.startsWith(".") } == true }
            ?.let { File(it, ".cover.jpg").delete(); it.delete() }
        return true
    }

    /**
     * Rinomina una cartella della libreria nuova (non quelle delle versioni precedenti). Restituisce il nuovo nome e, per ogni
     * file, vecchio e nuovo percorso (serve a chi li ha citati: preset, file in uso), oppure null se non è possibile.
     * Se il nome esiste già si aggiunge « (2)».
     */
    @Synchronized
    fun renameGroup(kind: LibKind, oldName: String, newRaw: String): Pair<String, Map<File, File>>? {
        val from = File(dir(kind), oldName)
        if (!from.isDirectory || oldName.startsWith(".")) return null
        val wanted = safeFolder(newRaw)
        if (wanted == oldName) return oldName to emptyMap()
        var to = File(dir(kind), wanted)
        var n = 2
        while (to.exists()) { to = File(dir(kind), "$wanted ($n)"); n++ }
        val moved = (from.listFiles() ?: emptyArray()).filter { it.isFile }.associateWith { File(to, it.name) }
        if (!from.renameTo(to)) return null
        val oldPrefix = kind.dir + "/" + oldName + "/"
        val newPrefix = kind.dir + "/" + to.name + "/"
        val index = readIndex()
        val updated = LinkedHashMap<String, Set<LibCategory>>()
        for ((k, v) in index) updated[if (k.startsWith(oldPrefix)) newPrefix + k.removePrefix(oldPrefix) else k] = v
        if (updated != index) writeIndex(updated)
        return to.name to moved
    }

    /** Toglie tutti i file di una cartella della libreria. */
    fun deleteGroup(items: List<LibItem>): Boolean = items.map { delete(it) }.all { it }
}
