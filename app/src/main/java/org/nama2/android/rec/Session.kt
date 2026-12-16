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
    /**
     * Strato di un giro del loop (§7z38): il giro comincia al frame [segStart] del file e dura [segLen] frame ([segLen] 0 =
     * take normale, tutto il file). Gli strati dell'overdub continuo sono tratti degli stessi file ([group]).
     */
    val segStart: Long = 0L,
    val segLen: Long = 0L,
    val group: String? = null,
) {
    val isLayer: Boolean get() = segLen > 0
    /** Ultimo frame di sessione in cui suona (escluso). */
    val endFrame: Long get() = if (isLayer) start + segStart + segLen else start - latency + frames
}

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
    /** Loop A-B della sessione (frame, -1 = marker non messo), acceso o no, e loop salvati (§7z38). */
    val loopA: Long = -1L,
    val loopB: Long = -1L,
    val loopOn: Boolean = false,
    val loops: List<org.nama2.android.playalong.SavedLoop> = emptyList(),
    /** Battiti della base (secondi di sessione): per agganciare il loop alle battute. null = non noti. */
    val grid: SessionGrid? = null,
) {
    val lengthFrames: Long
        get() = maxOf(base?.frames ?: 0L, takes.maxOfOrNull { it.endFrame } ?: 0L, if (hasLoop) loopB else 0L).coerceAtLeast(0L)
    val hasLoop: Boolean get() = loopA >= 0 && loopB > loopA
    val lengthSeconds: Double get() = lengthFrames.toDouble() / rate
    /** Ha tracce registrate (base o take). */
    val hasTracks: Boolean get() = base != null || takes.isNotEmpty()
    /** Senza tracce e senza loop (una sessione del loop sul metronomo ha solo il loop, finché non si registra). */
    val isEmpty: Boolean get() = !hasTracks && !hasLoop
    fun alignFrames(): Long = (alignMs * rate / 1000f).roundToLong()

    fun withTake(t: Take): Session = copy(takes = takes.map { if (it.id == t.id) t else it })
}

/**
 * Battiti della sessione in secondi, battiti per battuta e indice del primo battere. [metronome] = sono i battiti del
 * metronomo con cui si è registrato (loop sul metronomo o registrazione libera col clic): il clic li segue sempre (§7z39).
 */
data class SessionGrid(val beats: List<Double>, val meter: Int, val downbeat: Int, val metronome: Boolean = false)

/**
 * Una traccia del layout del motore: [takeId] null = la base. [growing] = file ancora in scrittura, [activeFrom] = suona da
 * questo istante dell'orologio della sessione, [fileFrom]/[fileTo] = tratto del file (0 = fino alla fine).
 */
data class LayoutTrack(
    val takeId: String?, val path: String, val start: Long, val latency: Long, val gain: Float, val mute: Boolean, val reamp: Boolean,
    val growing: Boolean = false, val expect: Long = 0L, val activeFrom: Long? = null, val fileFrom: Long = 0L, val fileTo: Long = 0L,
)

object Sessions {
    const val FILE = "session.json"
    /** Il loop della loop station salvato come sessione (§7z43). */
    const val LOOP_FILE = "loop_wet.wav"
    /** Frame prima di A registrati all'inizio di ogni giro (rec::Recorder::kPreFrames): la dissolvenza del loop ne usa 10 ms. */
    const val PRE_FRAMES = 1024L
    /** Margine dopo la fine di un giro (oltre la latenza): la coda della chitarra. */
    const val TAIL_MARGIN = 64L
    /** Tracce che il motore suona insieme (rec::SessionPlayer::kMaxTracks). */
    const val MAX_TRACKS = 24

    /** Tratto del file suonato da uno strato del loop, con la latenza usata in riproduzione. */
    fun layerRange(t: Take, latency: Long): Pair<Long, Long> =
        max(0L, t.segStart - PRE_FRAMES) to t.segStart + t.segLen + max(0L, latency) + TAIL_MARGIN

    /** File usati da altre take (o dalla base) oltre a [exceptId]: gli strati dello stesso overdub li condividono. */
    fun filesInUse(s: Session, exceptId: String?): Set<String> = buildSet {
        s.base?.let { add(it.file) }
        for (t in s.takes) if (t.id != exceptId) { t.di?.let { add(it) }; t.wet?.let { add(it) }; t.video?.let { add(it) } }
    }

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
            val lat = t.latency + align
            val range = if (t.isLayer) layerRange(t, lat) else 0L to 0L
            out += LayoutTrack(t.id, "$dir/$file", t.start, lat, t.gain, t.mute, reamp, fileFrom = range.first, fileTo = range.second)
        }
        return out
    }

    fun layoutJson(rate: Int, tracks: List<LayoutTrack>): String = MiniJson.write(
        mapOf(
            "rate" to rate,
            "tracks" to tracks.map {
                val m = linkedMapOf<String, Any?>(
                    "path" to it.path, "start" to it.start, "latency" to it.latency, "gain" to it.gain.toDouble(), "mute" to it.mute, "reamp" to it.reamp,
                )
                if (it.growing) { m["growing"] = true; if (it.expect > 0) m["expect"] = it.expect }
                it.activeFrom?.let { a -> m["activeFrom"] = a }
                if (it.fileFrom > 0) m["from"] = it.fileFrom
                if (it.fileTo > 0) m["to"] = it.fileTo
                m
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
            tracks += mapOf("path" to "$dir/$file", "start" to t.start, "latency" to t.latency + align, "gain" to t.gain.toDouble(), "reamp" to reamp) +
                rangeOf(t, t.latency + align)
        }
        if (content == Content.DI) for (t in s.takes) {
            if (t.recording || t.di == null || (takeId != null && t.id != takeId)) continue
            tracks += mapOf("path" to "$dir/${t.di}", "start" to t.start, "latency" to t.latency + align, "gain" to 1.0) + rangeOf(t, t.latency + align)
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

    private fun rangeOf(t: Take, latency: Long): Map<String, Any?> =
        if (!t.isLayer) emptyMap() else layerRange(t, latency).let { (a, b) -> mapOf("from" to a, "to" to b) }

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
                    "segStart" to it.segStart, "segLen" to it.segLen, "group" to it.group,
                )
            },
            "loop" to linkedMapOf("a" to s.loopA, "b" to s.loopB, "on" to s.loopOn),
            "loops" to s.loops.map { linkedMapOf("name" to it.name, "a" to it.a, "b" to it.b) },
            "grid" to s.grid?.let { linkedMapOf("beats" to it.beats, "meter" to it.meter, "downbeat" to it.downbeat, "metro" to it.metronome) },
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
                segStart = t.num("segStart")?.toLong() ?: 0L,
                segLen = t.num("segLen")?.toLong() ?: 0L,
                group = t.str("group"),
            )
        }
        val loop = m.obj("loop")
        val loops = (m.list("loops") ?: emptyList()).mapNotNull { e ->
            val l = e as? Map<String, Any?> ?: return@mapNotNull null
            val a = l.num("a")?.toDouble() ?: return@mapNotNull null
            val b = l.num("b")?.toDouble() ?: return@mapNotNull null
            org.nama2.android.playalong.SavedLoop(l.str("name") ?: "Loop", a, b)
        }
        val grid = m.obj("grid")?.let { g ->
            val beats = (g.list("beats") ?: emptyList()).mapNotNull { (it as? Number)?.toDouble() }
            if (beats.size < 2) null else SessionGrid(beats, g.int("meter", 4).coerceIn(2, 7), g.int("downbeat", 0), g.bool("metro", false))
        }
        return Session(
            id = id, name = m.str("name") ?: T.s(R.string.session), created = m.num("created")?.toLong() ?: 0L, rate = m.int("rate", 48000),
            base = base, takes = takes, reamp = m.str("reamp"), alignMs = m.float("alignMs", 0f),
            loopA = loop?.num("a")?.toLong() ?: -1L, loopB = loop?.num("b")?.toLong() ?: -1L, loopOn = loop?.bool("on", false) ?: false,
            loops = loops, grid = grid,
        )
    }

    /** Nome libero per una nuova take: "Take 1", "Take 2", … (il primo numero non usato). */
    /**
     * Battiti di un clic regolare in secondi di sessione (§7z39): [next] = frame dall'inizio della sessione al primo battito,
     * [beat] = suo numero (accento sui multipli di [meter]), [period] in frame; da 0 fino a [frames] e un battito oltre.
     */
    fun metronomeGrid(next: Double, beat: Long, period: Double, meter: Int, frames: Long, rate: Int): SessionGrid? {
        if (period <= 0.0 || rate <= 0 || frames <= 0L || next < 0.0) return null
        val m = meter.coerceIn(2, 7)
        val back = kotlin.math.floor(next / period).toLong() // battiti fra l'inizio e [next]
        val first = next - back * period
        val n = kotlin.math.floor((frames - first) / period).toLong() + 2
        if (n < 2 || n > 200_000) return null
        val beats = List(n.toInt()) { (first + it * period) / rate }
        val downbeat = Math.floorMod(-(beat - back), m.toLong()).toInt()
        return SessionGrid(beats, m, downbeat, metronome = true)
    }

    /**
     * Il loop della loop station come sessione (§7z43): una take con la sola chitarra elaborata ([LOOP_FILE], già allineata:
     * latenza 0), il loop A-B acceso su tutto il giro e, se era sul metronomo ([bpm] > 0), i suoi battiti dal primo frame.
     */
    fun loopSession(now: Long, name: String, takeName: String, frames: Long, rate: Int, bpm: Double, meter: Int): Session {
        val take = Take(id = "t$now", name = takeName, di = null, wet = LOOP_FILE, start = 0L, frames = frames, latency = 0L, created = now)
        val grid = if (bpm > 0.0) metronomeGrid(0.0, 0L, rate * 60.0 / bpm, meter, frames, rate) else null
        return Session(id = "s$now", name = name, created = now, rate = rate, takes = listOf(take), loopA = 0L, loopB = frames, loopOn = true, grid = grid)
    }

    fun nextTakeName(s: Session): String {
        var n = s.takes.size + 1
        val names = s.takes.map { it.name }.toSet()
        while ("Take $n" in names) n++
        return "Take $n"
    }

    /** Nome di file sicuro per l'esportazione. */
    fun safeFileName(name: String): String =
        name.map { c -> if (c.isLetterOrDigit() || c == ' ' || c == '-' || c == '_') c else '_' }.joinToString("").trim(' ', '_').ifEmpty { "registrazione" }

    /**
     * La misura vale per la coda del driver USB di quando è stata fatta: la coda cambia col buffer, e dopo un'interruzione del
     * flusso il driver la allunga da solo (§7z45). [pathThen] e [pathNow]: coda e scorta del driver (frame) allora e adesso, 0 se
     * non si sa o se la scheda non è sul driver dell'app (la misura resta com'è).
     */
    fun measuredNow(measuredFrames: Long, pathThen: Int, pathNow: Int): Long =
        if (pathThen > 0 && pathNow > 0) (measuredFrames + pathNow - pathThen).coerceAtLeast(0L) else measuredFrames

    /** Latenza in frame da compensare: misurata (se c'è) o stimata dal sistema. */
    fun latencyFrames(measuredFrames: Long?, estimatedMs: Float, rate: Int): Long =
        measuredFrames ?: (estimatedMs * rate / 1000f).roundToLong().coerceAtLeast(0L)
}
