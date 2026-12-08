package org.nama2.android.rig

import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T

/**
 * Suoni di serie: al primo avvio (nessun preset e nessun modello già caricato) l'app copia un modello NAM A2 incluso
 * (A2.nam di NeuralAmpModelerCore, licenza MIT) e crea tre preset globali che lo usano, così la modalità Easy
 * suona subito, senza dover caricare nulla. Funzioni pure: provate nei test.
 */
object FactorySounds {
    /** Percorso nelle risorse dell'app e nome con cui il modello compare nell'elenco. */
    const val ASSET = "factory/amp_a2.nam"
    const val FILE_NAME = "Amp A2 (di serie).nam"

    private class Sound(val id: String, val nameRes: Int, val changes: Map<Int, Float>)

    // NAM 2 spento in tutti: non ha un modello e non fa parte dell'impostazione di partenza (acceso ricomparirebbe vuoto nella Board)
    private val sounds = listOf(
        // «Base» è il suono con cui si apre l'app appena installata: acceso solo NAM 1, come nell'impostazione di partenza (2/12)
        Sound("factory-base", R.string.factory_base, mapOf(Param.AMP1_ON to 1f, Param.AMP1_IN_DB to 0f, Param.GATE_ON to 0f, Param.AMP2_ON to 0f)),
        Sound("factory-grinta", R.string.factory_more_grit, mapOf(Param.AMP1_ON to 1f, Param.AMP1_IN_DB to 8f, Param.AMP2_ON to 0f)),
        Sound(
            "factory-eco", R.string.factory_echo_reverb,
            mapOf(Param.AMP1_ON to 1f, Param.AMP1_IN_DB to 0f, Param.AMP2_ON to 0f, Param.DELAY_ON to 1f, Param.REVERB_ON to 1f),
        ),
    )

    /** I preset globali di serie, che puntano al modello [modelUri] nello slot 1 (indice 0). */
    fun presets(modelUri: String): List<Preset> = sounds.map { s ->
        val params = LinkedHashMap<String, Any?>()
        for (id in Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY) params[id.toString()] = (s.changes[id] ?: Param.DEFAULTS[id]).toDouble()
        val data = linkedMapOf<String, Any?>(
            "params" to params,
            "order" to Block.DEFAULT_ORDER,
            "models" to listOf(mapOf("slot" to 0, "uri" to modelUri, "name" to FILE_NAME, "full" to false)),
        )
        Preset(s.id, PresetKind.GLOBAL, T.s(s.nameRes), -1, data)
    }
}
