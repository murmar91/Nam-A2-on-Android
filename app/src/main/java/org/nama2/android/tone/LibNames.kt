package org.nama2.android.tone

import java.text.Normalizer

/**
 * Nomi leggibili per l'elenco della Libreria. Solo per mostrare: i file sul disco non cambiano nome.
 * Logica pura, provata nei test.
 */
object LibNames {
    /** «SLAMMIN_DUMBLE_FORD_OD_SMOOTH_2.nam» → «SLAMMIN DUMBLE FORD OD SMOOTH 2»: senza estensione, con spazi al posto dei trattini bassi. */
    fun clean(name: String): String {
        var n = name.trim()
        for (ext in listOf(".nam", ".pnam", ".wav")) if (n.endsWith(ext, ignoreCase = true)) { n = n.dropLast(ext.length); break }
        return n.replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifEmpty { name }
    }

    /**
     * Titolo di una cartella di profilo: pulito e senza la coda «NAM …» che il sito aggiunge ai nomi dei pacchetti
     * («Dumble ODS _102 Ford Hyper Accuracy_ NAM Pack» → «Dumble ODS 102 Ford Hyper Accuracy»).
     */
    fun folderTitle(name: String): String {
        val c = clean(name)
        val cut = Regex("\\s*\\bNAM\\b.*$", RegexOption.IGNORE_CASE).replace(c, "").trim(' ', '-', '[', ']', '(', ')')
        return cut.ifEmpty { c }
    }

    /**
     * Nomi brevi per i file di una stessa cartella: si toglie la parte iniziale uguale per tutti (a parole intere),
     * così resta quella che distingue un file dall'altro. Con meno di due file, o se non resterebbe nulla, nessun taglio.
     */
    fun shortNames(names: List<String>): List<String> {
        val cleaned = names.map { clean(it) }
        if (cleaned.size < 2) return cleaned
        val tokens = cleaned.map { it.split(' ') }
        val minLen = tokens.minOf { it.size }
        var k = 0
        while (k < minLen - 1 && tokens.all { it[k].equals(tokens[0][k], ignoreCase = true) }) k++
        if (k == 0) return cleaned
        return tokens.map { it.drop(k).joinToString(" ") }
    }

    /**
     * Il nome scritto dentro il modello ripete quello del suo file («SLAMMIN_DUMBLE_FORD_OD_2» per «SLAMMIN_DUMBLE_FORD_OD_2_SM57.nam»)?
     * Allora mostrarlo una seconda volta non serve.
     */
    fun repeats(inner: String, file: String?): Boolean {
        fun key(s: String) = fold(clean(s)).filter { it.isLetterOrDigit() }
        val k = key(inner)
        return file != null && k.isNotEmpty() && k in key(file)
    }

    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    /** Ricerca: tutte le parole scritte devono comparire (senza maiuscole né accenti) in almeno uno dei testi. */
    fun matches(query: String, vararg texts: String): Boolean {
        val words = fold(query).split(' ', '_', '-').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = texts.joinToString(" ") { fold(it).replace('_', ' ') }
        return words.all { it in hay }
    }
}
