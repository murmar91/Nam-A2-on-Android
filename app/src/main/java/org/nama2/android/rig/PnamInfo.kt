package org.nama2.android.rig

import org.nama2.android.Param

/** Un controllo di un NAM parametrico: manopola continua (positions vuoto) o interruttore a più posizioni. */
data class PnamControl(
    val name: String,
    val min: Float,
    val max: Float,
    val default: Float,
    val positions: List<String>,
) {
    val isSwitch: Boolean get() = positions.isNotEmpty()
}

/** Descrizione di un NAM parametrico letta dal motore (JSON di nativeModelInfo / nativePedalInfo). */
data class PnamInfo(
    val name: String,
    val gearType: String,
    val hasLite: Boolean,
    val lite: Boolean,
    val controls: List<PnamControl>,
) {
    /**
     * Due o più controlli? Il sistema li ricava da solo dal file: quanti sono e di che tipo (manopole o interruttori)
     * non è scritto da nessuna parte nell'app. L'interfaccia li mostra sempre tutti insieme.
     */
    val multi: Boolean get() = controls.size >= 2

    companion object {
        /** Istanza dei controlli: 0 = NAM 1, 1 = NAM 2, 2 = pedale libero. */
        const val PEDAL_INSTANCE = 2
        /** Il secondo esemplare del pedale (split, 7z31): controlli in Param.pnamControl(3, i). */
        const val PEDAL2_INSTANCE = 3

        /** null se il testo non descrive un modello parametrico (NAM normale, "{}", JSON non valido). */
        fun parse(json: String): PnamInfo? {
            val o = MiniJson.parse(json) as? Map<*, *> ?: return null
            if (o["parametric"] != true) return null
            val cs = (o["controls"] as? List<*>)?.mapNotNull { c ->
                val m = c as? Map<*, *> ?: return@mapNotNull null
                val lo = (m["min"] as? Number)?.toFloat() ?: return@mapNotNull null
                val hi = (m["max"] as? Number)?.toFloat() ?: return@mapNotNull null
                if (!(hi > lo)) return@mapNotNull null
                PnamControl(
                    name = (m["name"] as? String).orEmpty().ifBlank { "?" },
                    min = lo, max = hi,
                    default = ((m["default"] as? Number)?.toFloat() ?: lo).coerceIn(lo, hi),
                    positions = (m["positions"] as? List<*>)?.map { it.toString() } ?: emptyList(),
                )
            }.orEmpty().take(Param.PNAM_MAX_CONTROLS)
            return PnamInfo(
                name = (o["name"] as? String).orEmpty(),
                gearType = (o["gearType"] as? String).orEmpty(),
                hasLite = o["hasLite"] == true,
                lite = o["lite"] != false,
                controls = cs,
            )
        }

        /**
         * Valori da mandare al motore dopo il caricamento: gli stessi di prima se è lo stesso modello (e stanno nei limiti),
         * altrimenti i predefiniti del file. Gli interruttori sono sempre un indice di posizione intero.
         */
        fun initialValues(controls: List<PnamControl>, previous: List<Float>?): List<Float> =
            controls.mapIndexed { i, c ->
                val p = previous?.getOrNull(i)
                val v = if (p != null && p >= c.min && p <= c.max) p else c.default
                if (c.isSwitch) Math.round(v).toFloat().coerceIn(c.min, c.max) else v
            }
    }
}
