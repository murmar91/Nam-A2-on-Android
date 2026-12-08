package org.nama2.android.rec

/** Qualità della ripresa, dalla migliore: 4K (2160p), Full HD (1080p), HD (720p). */
enum class VideoQuality(val label: String, val key: String) {
    UHD("4K", "uhd"), FHD("1080p", "fhd"), HD("720p", "hd");

    companion object {
        fun fromKey(k: String?): VideoQuality = entries.firstOrNull { it.key == k } ?: FHD
    }
}

/**
 * Scelte dell'utente per il video: acceso/spento, camera (frontale o posteriore), qualità, fotogrammi al secondo
 * (24 o 30: 60 non serve per la musica) e la messa a punto della sincronia (ms, + = suono più tardi).
 */
data class VideoSettings(
    val enabled: Boolean = false,
    val front: Boolean = false,
    val quality: VideoQuality = VideoQuality.FHD,
    val fps: Int = 30,
    val nudgeMs: Int = 0,
    /** Quarti di giro in senso orario (0..3) dati al video: anteprima e file di ogni nuova ripresa. */
    val turns: Int = 0,
) {
    /** Una riga per le preferenze: "1|0|fhd|30|0|0". */
    fun encode(): String = listOf(if (enabled) 1 else 0, if (front) 1 else 0, quality.key, fps, nudgeMs, VideoTurn.normalize(turns)).joinToString("|")

    /** Qualità realmente usabile: la scelta se la camera la offre, altrimenti la più vicina verso il basso (poi verso l'alto). */
    fun effectiveQuality(supported: List<VideoQuality>): VideoQuality? =
        supported.sortedBy { it.ordinal }.let { s -> s.firstOrNull { it.ordinal >= quality.ordinal } ?: s.lastOrNull() }

    /** Fotogrammi al secondo realmente usabili fra quelli offerti dalla camera. */
    fun effectiveFps(options: List<Int>): Int = when {
        fps in options -> fps
        30 in options -> 30
        else -> options.minOrNull() ?: 30
    }

    companion object {
        val FPS_CHOICES = listOf(24, 30)

        fun decode(text: String?): VideoSettings {
            val p = text?.split('|') ?: return VideoSettings()
            if (p.size != 5 && p.size != 6) return VideoSettings() // 5 campi = salvato da una versione senza rotazione
            val fps = p[3].toIntOrNull()?.takeIf { it in FPS_CHOICES } ?: 30
            return VideoSettings(
                enabled = p[0] == "1", front = p[1] == "1", quality = VideoQuality.fromKey(p[2]), fps = fps,
                nudgeMs = VideoSync.clampNudge(p[4].toIntOrNull() ?: 0),
                turns = VideoTurn.normalize(p.getOrNull(5)?.toIntOrNull() ?: 0),
            )
        }

        /**
         * Frame rate offerti: 30 sempre; 24 solo se la camera ha un intervallo fisso a 24 (ripresa a 24 vera,
         * non variabile). [ranges] sono le coppie (minimo, massimo) di CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES.
         */
        fun fpsOptions(ranges: List<Pair<Int, Int>>): List<Int> =
            if (ranges.any { it.first == 24 && it.second == 24 }) listOf(24, 30) else listOf(30)
    }
}
