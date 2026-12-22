package org.nama2.android.rig

import org.nama2.android.tone.LibCategory

/**
 * Pacchetto «mattfig pack»: profili NAM A2 di mattfig (uso gratuito, accordo con l'autore) e preset globali pronti,
 * inclusi nell'app in `assets/mattfig/` (l'elenco è `index.json`). Si installa una volta sola e solo AGGIUNGENDO:
 * mai si toccano, si sostituiscono o si cancellano profili e preset dell'utente, e ciò che l'utente toglie non ritorna.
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

    /** Un preset globale del pacchetto: usa il profilo [modelPath] nello slot 1. */
    class PackPreset(val id: String, val name: String, val modelPath: String, val order: List<Int>, val params: Map<String, Any?>) {
        val key: String get() = "p:$id"
    }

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
