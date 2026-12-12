package org.nama2.android.playalong

/**
 * Scelte pure (senza rete né NewPipe) dello scarico dell'audio da YouTube: quale stream prendere, come spezzare il
 * file in richieste, come dare un nome ai file. Provate in `YouTubeAudioPickTest`.
 */
object YouTubeAudioPick {

    /** Uno degli stream audio offerti da YouTube per un video. */
    class Candidate(
        val index: Int,
        /** kbit/s medi; ≤ 0 se sconosciuti. */
        val bitrateKbps: Int,
        /** Estensione del contenitore (m4a, webm…), minuscola; null se sconosciuta. */
        val suffix: String?,
        /** File unico scaricabile a pezzi: niente manifest HLS/DASH. */
        val progressive: Boolean,
        /** Traccia originale (non doppiaggio automatico). */
        val original: Boolean,
    )

    /**
     * Indice dello stream da scaricare: solo file progressivi; fra questi la traccia originale; M4A (AAC) prima di
     * WebM (Opus), perché ogni telefono lo decodifica; poi il bitrate più alto. Null se non c'è niente di usabile.
     */
    fun best(list: List<Candidate>): Int? {
        val usable = list.filter { it.progressive }
        if (usable.isEmpty()) return null
        val originals = usable.filter { it.original }.ifEmpty { usable }
        return originals
            .sortedWith(compareByDescending<Candidate> { it.suffix == "m4a" }.thenByDescending { it.bitrateKbps })
            .first().index
    }

    /** Uno degli stream video offerti da YouTube. */
    class VideoCandidate(
        val index: Int,
        val height: Int,
        val suffix: String?,
        val progressive: Boolean,
        /** Senza audio: è quello che serve (il suono è quello del Player). */
        val videoOnly: Boolean,
    )

    /**
     * Stream video da mostrare (muto): solo file progressivi senza audio; MP4 prima di WebM (decodifica sicura ovunque);
     * l'altezza più alta fino a 360 (basta per vedere le mani e pesa poco), altrimenti la più bassa disponibile.
     */
    fun bestVideo(list: List<VideoCandidate>): Int? {
        val usable = list.filter { it.progressive && it.videoOnly && it.height > 0 }
        if (usable.isEmpty()) return null
        val mp4 = usable.filter { it.suffix == "mp4" }.ifEmpty { usable }
        val small = mp4.filter { it.height <= 360 }
        return (if (small.isNotEmpty()) small.maxByOrNull { it.height } else mp4.minByOrNull { it.height })?.index
    }

    /** Lunghezza del file dal parametro `clen=` dell'indirizzo dello stream (YouTube la indica); null se manca. */
    fun contentLength(url: String): Long? {
        val q = url.substringAfter('?', "")
        val v = q.split('&').firstOrNull { it.startsWith("clen=") }?.substringAfter('=') ?: return null
        return v.toLongOrNull()?.takeIf { it > 0 }
    }

    /** Estremi (inclusi) della richiesta che parte da [pos]; con lunghezza nota non supera la fine. */
    fun rangeEnd(pos: Long, chunk: Long, total: Long): Long {
        val end = pos + chunk - 1
        return if (total > 0) minOf(end, total - 1) else end
    }

    /** Un identificativo YouTube (11 caratteri) è sicuro come nome di file; altro no. */
    fun isSafeId(id: String): Boolean = id.length == 11 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }
}
