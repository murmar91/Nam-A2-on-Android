package org.nama2.android.rig

import org.nama2.android.Block
import org.nama2.android.Param

/**
 * Suono di partenza: al primo avvio (nessun preset e nessun modello già caricato) l'app copia un modello NAM A2 incluso
 * (A2.nam di NeuralAmpModelerCore, licenza MIT) e lo carica, così suona subito. Non crea preset (§7z61).
 * Funzioni pure: provate nei test.
 */
object FactorySounds {
    /** Percorso nelle risorse dell'app e nome con cui il modello compare nell'elenco. */
    const val ASSET = "factory/amp_a2.nam"
    const val FILE_NAME = "Amp A2 (di serie).nam"

    /** Il suono con cui si apre l'app appena installata (acceso solo NAM 1), con il modello [modelUri] nello slot 1. */
    fun start(modelUri: String): Preset {
        val changes = mapOf(Param.AMP1_ON to 1f, Param.AMP1_IN_DB to 0f, Param.GATE_ON to 0f, Param.AMP2_ON to 0f)
        val params = LinkedHashMap<String, Any?>()
        for (id in Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY) params[id.toString()] = (changes[id] ?: Param.DEFAULTS[id]).toDouble()
        val data = linkedMapOf<String, Any?>(
            "params" to params,
            "order" to Block.DEFAULT_ORDER,
            "models" to listOf(mapOf("slot" to 0, "uri" to modelUri, "name" to FILE_NAME, "full" to false)),
        )
        return Preset("factory-base", PresetKind.GLOBAL, "Amp A2", -1, data)
    }
}
