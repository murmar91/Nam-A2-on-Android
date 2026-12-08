package org.nama2.android.rec

import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.bool
import org.nama2.android.rig.float
import org.nama2.android.rig.int
import org.nama2.android.rig.list
import org.nama2.android.rig.num
import org.nama2.android.rig.obj
import org.nama2.android.rig.str
import kotlin.math.max
import kotlin.math.roundToLong
import org.nama2.android.R
import org.nama2.android.T

/**
 * Sessione di registrazione (mini-DAW): una base facoltativa e le take della chitarra, tutte in tempo di sessione
 * (frame alla frequenza [rate]). Ogni take ha la chitarra diretta (DI) e quella elaborata (wet), registrate nello
 * stesso istante; [Take.latency] è il ritardo con cui la chitarra è arrivata rispetto a ciò che si sentiva, tolto
 * in riproduzione e in esportazione. La base, dopo la prima take, è un file registrato: velocità e tonalità
 * restano quelle con cui la si è suonata (non si possono più cambiare per sbaglio).
 *
 * Classi immutabili e funzioni pure: provate sul PC.
 */
data class BaseTrack(
    val file: String,
    val frames: Long,
    val source: String? = null,   // nome del brano nel player
    val speed: Float = 1f,
    val semitones: Int = 0,
    val cents: Int = 0,
    val gain: Float = 1f,
    val mute: Boolean = false,
)

data class Take(
    val id: String,
    val name: String,
    val di: String?,
    val wet: String?,
    val start: Long,
    val frames: Long,
    val latency: Long,
    val gain: Float = 1f,
    val mute: Boolean = false,
    val created: Long = 0L,
    /** Frame persi durante la registrazione (disco troppo lento): la take è da rifare. */
    val lost: Long = 0L,
    /** true mentre si registra: se l'app si chiude, al riavvio la take viene recuperata dal file. */
    val recording: Boolean = false,
    /** File video ripreso insieme alla take (senza audio: il suono è quello registrato dal motore), o null. */
    val video: String? = null,
    /**
     * Ms tra l'inizio del video (evento di partenza della camera) e il primo campione audio registrato,
     * sullo stesso orologio. Non include il ritardo di uscita né la messa a punto: vedi [VideoSync].
     */
    val videoLeadMs: Double = 0.0,
    /** Quarti di giro in senso orario (0..3) dati al video oltre alla rotazione della camera. */
    val videoTurns: Int = 0,
)

data class Session(
    val id: String,
    val name: String,
    val created: Long,
    val rate: Int,
    val base: BaseTrack? = null,
    val takes: List<Take> = emptyList(),
    /** Take la cui DI passa dalla catena attuale (ri-amplificazione) invece della chitarra registrata. */
    val reamp: String? = null,
    /** Ritocco dell'allineamento della chitarra (ms, + = chitarra prima). */
    val alignMs: Float = 0f,
) {
    val lengthFrames: Long
        get() = max(base?.frames ?: 0L, takes.maxOfOrNull { it.start - it.latency + it.frames } ?: 0L).coerceAtLeast(0L)
    val lengthSeconds: Double get() = lengthFrames.toDouble() / rate
    val isEmpty: Boolean get() = base == null && takes.isEmpty()
    fun alignFrames(): Long = (alignMs * rate / 1000f).roundToLong()

    fun withTake(t: Take): Session = copy(takes = takes.map { if (it.id == t.id) t else it })
}

/** Una traccia del layout del motore: [takeId] null = la base. */
data class LayoutTrack(val takeId: String?, val path: String, val start: Long, val latency: Long, val gain: Float, val mute: Boolean, val reamp: Boolean)

object Sessions {
    const val FILE = "session.json"

    /**
     * Tracce per il motore, nell'ordine base, take. Le take ri-amplificate suonano la DI (alla catena), le altre la
     * chitarra registrata. [allowReamp] = false durante la sovraincisione (la catena serve alla chitarra dal vivo).
     */
    fun layout(s: Session, dir: String, allowReamp: Boolean = true): List<LayoutTrack> {
        val out = ArrayList<LayoutTrack>()
        s.base?.let { out += LayoutTrack(null, "$dir/${it.file}", 0, 0, it.gain, it.mute, false) }
        val align = s.alignFrames()
        for (t in s.takes) {
            if (t.recording) continue
            val reamp = allowReamp && s.reamp == t.id && t.di != null
            val file = if (reamp) t.di else (t.wet ?: t.di) ?: continue
            out += LayoutTrack(t.id, "$dir/$file", t.start, t.latency + align, t.gain, t.mute, reamp)
        }
        return out
    }

    fun layoutJson(rate: Int, tracks: List<LayoutTrack>): String = MiniJson.write(
        mapOf(
            "rate" to rate,
            "tracks" to tracks.map {
                mapOf("path" to it.path, "start" to it.start, "latency" to it.latency, "gain" to it.gain.toDouble(), "mute" to it.mute, "reamp" to it.reamp)
            },
        ),
    )

    enum class Content { MIX, GUITAR, BASE, DI }

    /**
     * Esportazione: [content] MIX = base + chitarre (com'è nella sessione), GUITAR = solo chitarre, BASE = solo base,
     * DI = solo chitarra diretta della take [takeId] (o di tutte se null, sommate). Le take silenziate restano fuori.
     */
    fun renderJson(
        s: Session, dir: String, out: String, content: Content, format: String, takeId: String? = null,
        channels: Int = 2, tail: Double = 2.0,
    ): String {
        val tracks = ArrayList<Map<String, Any?>>()
        val align = s.alignFrames()
        if (content == Content.MIX || content == Content.BASE) s.base?.let {
            if (!it.mute) tracks += mapOf("path" to "$dir/${it.file}", "start" to 0L, "latency" to 0L, "gain" to it.gain.toDouble())
        }
        if (content == Content.MIX || content == Content.GUITAR) for (t in s.takes) {
            if (t.mute || t.recording) continue
            val reamp = s.reamp == t.id && t.di != null
            val file = if (reamp) t.di else (t.wet ?: t.di) ?: continue
            tracks += mapOf("path" to "$dir/$file", "start" to t.start, "latency" to t.latency + align, "gain" to t.gain.toDouble(), "reamp" to reamp)
        }
        if (content == Content.DI) for (t in s.takes) {
            if (t.recording || t.di == null || (takeId != null && t.id != takeId)) continue
            tracks += mapOf("path" to "$dir/${t.di}", "start" to t.start, "latency" to t.latency + align, "gain" to 1.0)
        }
        val anyReamp = tracks.any { it["reamp"] == true }
        return MiniJson.write(
            mapOf(
                "rate" to s.rate, "out" to out, "format" to format, "channels" to channels,
                "length" to s.lengthFrames,
                // code di riverbero e delay della catena (solo se c'è una take ri-amplificata)
                "tail" to if (anyReamp) tail else 0.0,
                "clip" to (content != Content.DI),
                "tracks" to tracks,
            ),
        )
    }

    // ------------------------------------------------------------------------------------ salvataggio

    fun toJson(s: Session): String = MiniJson.write(
        linkedMapOf(
            "version" to 1, "id" to s.id, "name" to s.name, "created" to s.created, "rate" to s.rate,
            "reamp" to s.reamp, "alignMs" to s.alignMs.toDouble(),
            "base" to s.base?.let {
                linkedMapOf(
                    "file" to it.file, "frames" to it.frames, "source" to it.source, "speed" to it.speed.toDouble(),
                    "semitones" to it.semitones, "cents" to it.cents, "gain" to it.gain.toDouble(), "mute" to it.mute,
                )
            },
            "takes" to s.takes.map {
                linkedMapOf(
                    "id" to it.id, "name" to it.name, "di" to it.di, "wet" to it.wet, "start" to it.start, "frames" to it.frames,
                    "latency" to it.latency, "gain" to it.gain.toDouble(), "mute" to it.mute, "created" to it.created,
                    "lost" to it.lost, "recording" to it.recording, "video" to it.video, "videoLead" to it.videoLeadMs, "videoTurns" to it.videoTurns,
                )
            },
        ),
    )

    @Suppress("UNCHECKED_CAST")
    fun fromJson(text: String): Session? {
        val m = MiniJson.parse(text) as? Map<String, Any?> ?: return null
        val id = m.str("id") ?: return null
        val base = m.obj("base")?.let { b ->
            val file = b.str("file") ?: return@let null
            BaseTrack(
                file, b.num("frames")?.toLong() ?: 0L, b.str("source"), b.float("speed", 1f), b.int("semitones", 0), b.int("cents", 0),
                b.float("gain", 1f), b.bool("mute", false),
            )
        }
        val takes = (m.list("takes") ?: emptyList()).mapNotNull { e ->
            val t = e as? Map<String, Any?> ?: return@mapNotNull null
            Take(
                id = t.str("id") ?: return@mapNotNull null,
                name = t.str("name") ?: "Take",
                di = t.str("di"), wet = t.str("wet"),
                start = t.num("start")?.toLong() ?: 0L,
                frames = t.num("frames")?.toLong() ?: 0L,
                latency = t.num("latency")?.toLong() ?: 0L,
                gain = t.float("gain", 1f), mute = t.bool("mute", false),
                created = t.num("created")?.toLong() ?: 0L,
                lost = t.num("lost")?.toLong() ?: 0L,
                recording = t.bool("recording", false),
                video = t.str("video"),
                videoLeadMs = t.num("videoLead")?.toDouble() ?: 0.0,
                videoTurns = VideoTurn.normalize(t.int("videoTurns", 0)),
            )
        }
        return Session(
            id = id, name = m.str("name") ?: T.s(R.string.session), created = m.num("created")?.toLong() ?: 0L, rate = m.int("rate", 48000),
            base = base, takes = takes, reamp = m.str("reamp"), alignMs = m.float("alignMs", 0f),
        )
    }

    /** Nome libero per una nuova take: "Take 1", "Take 2", … (il primo numero non usato). */
    fun nextTakeName(s: Session): String {
        var n = s.takes.size + 1
        val names = s.takes.map { it.name }.toSet()
        while ("Take $n" in names) n++
        return "Take $n"
    }

    /** Nome di file sicuro per l'esportazione. */
    fun safeFileName(name: String): String =
        name.map { c -> if (c.isLetterOrDigit() || c == ' ' || c == '-' || c == '_') c else '_' }.joinToString("").trim(' ', '_').ifEmpty { "registrazione" }

    /** Latenza in frame da compensare: misurata (se c'è) o stimata dal sistema. */
    fun latencyFrames(measuredFrames: Long?, estimatedMs: Float, rate: Int): Long =
        measuredFrames ?: (estimatedMs * rate / 1000f).roundToLong().coerceAtLeast(0L)
}
