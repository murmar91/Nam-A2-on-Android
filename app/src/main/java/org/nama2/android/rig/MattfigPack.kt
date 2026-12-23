package org.nama2.android.rig

import org.nama2.android.Param
import org.nama2.android.tone.LibCategory

/**
 * Pacchetto «mattfig pack»: profili NAM A2 di mattfig (uso gratuito, accordo con l'autore) e preset globali pronti,
 * inclusi nell'app in `assets/mattfig/` (l'elenco è `index.json`). Si installa una volta sola e solo AGGIUNGENDO:
 * mai si toccano, si sostituiscono o si cancellano profili e preset dell'utente, e ciò che l'utente toglie non ritorna.
 * Un preset del pacchetto mai toccato prende i valori nuovi quando il pacchetto cambia ([PackPreset.renews]).
 *
 * Regola dei preset (§7z53): il profilo suona com'è stato catturato. Drive e Volume del NAM a 0 dB, Boost e Drive spenti,
 * niente che ne cambi il livello d'ingresso; il compressore, se serve, sta dopo l'ampli. L'ingresso generale non è nel preset:
 * resta la taratura dell'utente.
 * Funzioni pure: provate nei test (il lavoro sui file lo fa MainActivity.installMattfigPack).
 */
object MattfigPack {
    const val ASSET_DIR = "mattfig"
    const val INDEX = "mattfig/index.json"

    /** Un profilo del pacchetto: [path] è relativo a [ASSET_DIR], [folder] è la cartella nella Libreria. */
    class Profile(val path: String, val folder: String, val name: String, val categories: Set<LibCategory>) {
        /** Chiave con cui si ricorda che il profilo è già stato offerto. */
        val key: String get() = "f:$path"
    }

    /** Com'era un preset in una versione di prima del pacchetto: nome e soli valori diversi dai predefiniti. */
    class Previous(val name: String, val values: Map<Int, Double>)

    /** Un preset globale del pacchetto: usa il profilo [modelPath] nello slot 1. */
    class PackPreset(
        val id: String, val name: String, val modelPath: String, val order: List<Int>, val params: Map<String, Any?>,
        val previous: List<Previous> = emptyList(),
    ) {
        val key: String get() = "p:$id"

        /**
         * true se [stored] è la copia intatta di una versione di prima, installata dall'app o dal backup del pacchetto: stesso
         * nome, stessi valori e mai risalvata (un salvataggio dall'app aggiunge scene, fila e memoria per tipo).
         */
        fun renews(stored: Preset): Boolean {
            if (stored.id != id || stored.kind != PresetKind.GLOBAL || stored.data.keys != INSTALLED_KEYS) return false
            val have = stored.data.obj("params") ?: return false
            if (have.size != PREVIOUS_PARAMS) return false
            return previous.any { old ->
                old.name == stored.name && (0 until PREVIOUS_PARAMS).all { p ->
                    val v = (have[p.toString()] as? Number)?.toDouble()
                    v != null && kotlin.math.abs(v - (old.values[p] ?: Param.DEFAULTS[p].toDouble())) < 1e-4
                }
            }
        }
    }

    /** I dati di un preset appena installato ([toPreset]). */
    private val INSTALLED_KEYS = setOf("params", "order", "models")

    /** I preset della prima versione avevano i parametri 0..184. */
    private const val PREVIOUS_PARAMS = 185

    class Index(val profiles: List<Profile>, val presets: List<PackPreset>)

    @Suppress("UNCHECKED_CAST")
    fun parse(text: String): Index? {
        val root = MiniJson.parse(text) as? Map<String, Any?> ?: return null
        val profiles = root.list("profiles")?.mapNotNull { p ->
            val m = p as? Map<String, Any?> ?: return@mapNotNull null
            val path = m.str("path") ?: return@mapNotNull null
            val folder = m.str("folder") ?: return@mapNotNull null
            val name = m.str("name") ?: return@mapNotNull null
            val cats = (m.list("categories") ?: emptyList()).mapNotNull { c -> (c as? String)?.let { LibCategory.fromId(it) } }.toSet()
            Profile(path, folder, name, cats)
        } ?: return null
        val presets = root.list("presets")?.mapNotNull { p ->
            val m = p as? Map<String, Any?> ?: return@mapNotNull null
            PackPreset(
                m.str("id") ?: return@mapNotNull null, m.str("name") ?: return@mapNotNull null, m.str("model") ?: return@mapNotNull null,
                (m.list("order") ?: return@mapNotNull null).mapNotNull { (it as? Number)?.toInt() },
                m.obj("params") ?: return@mapNotNull null,
                (m.list("previous") ?: emptyList()).mapNotNull { o ->
                    val old = o as? Map<String, Any?> ?: return@mapNotNull null
                    val values = (old.obj("values") ?: emptyMap()).entries
                        .mapNotNull { (k, v) -> k.toIntOrNull()?.let { id -> (v as? Number)?.let { id to it.toDouble() } } }.toMap()
                    Previous(old.str("name") ?: return@mapNotNull null, values)
                },
            )
        } ?: emptyList()
        return Index(profiles, presets)
    }

    /** Il preset globale per l'app; [uri] è l'indirizzo del profilo già nella Libreria. */
    fun toPreset(p: PackPreset, uri: String, fileName: String): Preset {
        val data = linkedMapOf<String, Any?>(
            "params" to p.params,
            "order" to p.order,
            "models" to listOf(mapOf("slot" to 0, "uri" to uri, "name" to fileName, "full" to false)),
        )
        return Preset(p.id, PresetKind.GLOBAL, p.name, -1, data)
    }
}
