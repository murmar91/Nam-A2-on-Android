package org.nama2.android.playalong

import org.nama2.android.AnalysisField
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.bool
import org.nama2.android.rig.int
import org.nama2.android.rig.list
import org.nama2.android.rig.num
import org.nama2.android.rig.str
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Logica pura dello studio sul brano (DECISIONI §7z37): risultato dell'analisi, nomi delle tonalità, griglia dei battiti,
// loop a battute, allenamento progressivo, impostazioni salvate per brano. Kotlin puro: testato con JUnit sul PC.

/** Risultato dell'analisi del brano (cpp/player/TrackAnalyzer). Tempi in secondi del brano originale. */
class TrackAnalysis(
    val seconds: Double,
    val bpm: Double,
    val bpmConfidence: Double,
    val beats: DoubleArray,
    val downbeat4: Int,
    val downbeat3: Int,
    val keyTonic: Int,
    val keyMinor: Boolean,
    val keyConfidence: Double,
    val altTonic: Int,
    val altMinor: Boolean,
    val tuningCents: Double,
    val tuningConfidence: Double,
) {
    val hasTempo: Boolean get() = bpm > 0.0 && beats.size >= 8
    val hasKey: Boolean get() = keyTonic in 0..11
    /** Accordatura attendibile (picchi d'altezza netti, non solo batteria o rumore). */
    val hasTuning: Boolean get() = tuningConfidence >= TUNING_MIN_CONFIDENCE

    companion object {
        const val TUNING_MIN_CONFIDENCE = 0.35

        /** Dall'array di NativeEngine.nativeAnalyzerFinish; null se manca o se l'analisi non è riuscita. */
        fun parse(a: DoubleArray?): TrackAnalysis? {
            if (a == null || a.size < AnalysisField.HEADER || a[AnalysisField.OK] < 0.5) return null
            val n = a[AnalysisField.BEAT_COUNT].toInt().coerceIn(0, a.size - AnalysisField.HEADER)
            return TrackAnalysis(
                seconds = a[AnalysisField.SECONDS],
                bpm = a[AnalysisField.BPM],
                bpmConfidence = a[AnalysisField.BPM_CONFIDENCE],
                beats = a.copyOfRange(AnalysisField.HEADER, AnalysisField.HEADER + n),
                downbeat4 = a[AnalysisField.DOWNBEAT4].toInt(),
                downbeat3 = a[AnalysisField.DOWNBEAT3].toInt(),
                keyTonic = a[AnalysisField.KEY_TONIC].toInt(),
                keyMinor = a[AnalysisField.KEY_MINOR] > 0.5,
                keyConfidence = a[AnalysisField.KEY_CONFIDENCE],
                altTonic = a[AnalysisField.ALT_TONIC].toInt(),
                altMinor = a[AnalysisField.ALT_MINOR] > 0.5,
                tuningCents = a[AnalysisField.TUNING_CENTS],
                tuningConfidence = a[AnalysisField.TUNING_CONFIDENCE],
            )
        }
    }
}

/** Nomi delle tonalità. I nomi per esteso nella lingua dell'app arrivano dall'interfaccia (12 nomi, Do = 0). */
object MusicKeys {
    private val MAJOR = listOf("C", "D♭", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
    private val MINOR = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "G♯", "A", "B♭", "B")

    fun pc(tonic: Int, semitones: Int): Int = ((tonic + semitones) % 12 + 12) % 12

    /** Simbolo dell'accordo della tonica, uguale in tutte le lingue: «Am», «E♭», «F♯m». */
    fun symbol(tonic: Int, minor: Boolean): String = (if (minor) MINOR else MAJOR)[pc(tonic, 0)] + if (minor) "m" else ""

    /** La tonica trasposta di [semitones]. */
    fun transposed(tonic: Int, semitones: Int): Int = pc(tonic, semitones)

    /** Frequenza del La di riferimento del brano: 440 Hz spostato di [cents]. */
    fun referenceHz(cents: Double): Double = 440.0 * Math.pow(2.0, cents / 1200.0)
}

/**
 * Griglia dei battiti come la usa l'interfaccia: i battiti dell'analisi con le correzioni dell'utente (tempo doppio o
 * dimezzato, battute da 3 o 4, battere spostato). Tempi in secondi del brano; prima del primo e dopo l'ultimo battito la
 * griglia prosegue con il periodo medio.
 */
class BeatGrid(val beats: DoubleArray, val meter: Int, downbeat: Int) {
    /** Indice (0..meter-1) del primo battere fra i battiti. */
    val downbeat: Int = ((downbeat % meter) + meter) % meter
    /** Periodo medio (mediana degli intervalli), s. */
    val period: Double = medianInterval(beats)
    val bpm: Double get() = if (period > 0) 60.0 / period else 0.0
    val size: Int get() = beats.size

    /** Istante del battito i (anche fuori dall'elenco). */
    fun time(i: Int): Double = when {
        beats.isEmpty() -> 0.0
        i < 0 -> beats[0] + i * period
        i >= beats.size -> beats[beats.size - 1] + (i - beats.size + 1) * period
        else -> beats[i]
    }

    /** Indice del battito più vicino a t (anche fuori dall'elenco). */
    fun nearest(t: Double): Int {
        if (beats.isEmpty() || period <= 0) return 0
        if (t <= beats[0]) return -((beats[0] - t) / period).roundToInt()
        if (t >= beats[beats.size - 1]) return beats.size - 1 + ((t - beats[beats.size - 1]) / period).roundToInt()
        var lo = 0
        var hi = beats.size - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (beats[m] <= t) lo = m else hi = m }
        return if (t - beats[lo] <= beats[hi] - t) lo else hi
    }

    fun isDownbeat(i: Int): Boolean = Math.floorMod(i - downbeat, meter) == 0

    /** Numero della battuta (1 = quella del primo battere) che contiene il battito i. */
    fun bar(i: Int): Int = Math.floorDiv(i - downbeat, meter) + 1

    /** Indice del battere della battuta che contiene t (un quarto di battito prima di un battere conta già come suo). */
    fun barStart(t: Double): Int {
        val i = nearest(t)
        val j = if (time(i) <= t + period / 4) i else i - 1
        return j - Math.floorMod(j - downbeat, meter)
    }

    /** Durata di [beatsCount] battiti a partire da t (segue il tempo del brano). */
    fun spanFrom(t: Double, beatsCount: Int): Double {
        val i = nearest(t)
        return time(i + beatsCount) - time(i)
    }

    /** È sul battito i (entro 40 ms)? */
    fun onBeat(t: Double): Int? {
        val i = nearest(t)
        return if (abs(time(i) - t) <= 0.04) i else null
    }

    companion object {
        /**
         * Griglia dall'analisi con le correzioni salvate: [factor] 2 = tempo doppio (un battito in mezzo a ogni coppia),
         * 0,5 = metà (un battito sì e uno no, tenendo il battere); [meter] 3 o 4; [downbeatAt] istante di un battere
         * scelto dall'utente (null = quello trovato dall'analisi).
         */
        fun of(a: TrackAnalysis, factor: Double, meter: Int, downbeatAt: Double?): BeatGrid? {
            if (!a.hasTempo) return null
            val m = if (meter == 3) 3 else 4
            val src = a.beats
            val auto = if (m == 3) a.downbeat3 else a.downbeat4
            val beats: DoubleArray
            var first = auto
            when {
                factor > 1.5 -> {
                    beats = DoubleArray(src.size * 2 - 1) { k -> if (k % 2 == 0) src[k / 2] else 0.5 * (src[k / 2] + src[k / 2 + 1]) }
                    first = 2 * auto
                }
                factor < 0.75 -> {
                    val start = auto % 2 // si tengono i battiti allineati al battere
                    beats = DoubleArray((src.size - start + 1) / 2) { k -> src[start + 2 * k] }
                    first = (auto - start) / 2
                }
                else -> beats = src
            }
            if (beats.size < 4) return null
            val g = BeatGrid(beats, m, first)
            return if (downbeatAt != null) BeatGrid(beats, m, g.nearest(downbeatAt)) else g
        }

        fun medianInterval(b: DoubleArray): Double {
            if (b.size < 2) return 0.0
            val d = DoubleArray(b.size - 1) { b[it + 1] - b[it] }
            d.sort()
            return d[d.size / 2]
        }
    }
}

/** Operazioni sul loop A-B: sulla griglia se c'è (e A/B ci stanno sopra), altrimenti in secondi. */
object LoopMath {
    /** Loop di [bars] battute dalla battuta di [from]. */
    fun bars(grid: BeatGrid, from: Double, bars: Int): Pair<Double, Double> {
        val i = grid.barStart(from)
        return grid.time(i) to grid.time(i + bars * grid.meter)
    }

    /** Sposta il loop avanti (dir = 1) o indietro (-1) della sua lunghezza. */
    fun shift(grid: BeatGrid?, a: Double, b: Double, dir: Int): Pair<Double, Double> {
        val ia = grid?.onBeat(a)
        val ib = grid?.onBeat(b)
        if (grid != null && ia != null && ib != null && ib > ia) {
            val d = (ib - ia) * dir
            return grid.time(ia + d) to grid.time(ib + d)
        }
        val l = (b - a) * dir
        return a + l to b + l
    }

    /** Raddoppia (factor 2) o dimezza (0,5) il loop tenendo fermo A. */
    fun scale(grid: BeatGrid?, a: Double, b: Double, factor: Double): Pair<Double, Double> {
        val ia = grid?.onBeat(a)
        val ib = grid?.onBeat(b)
        if (grid != null && ia != null && ib != null && ib > ia) {
            val d = ib - ia
            val nd = if (factor > 1) d * 2 else d / 2
            if (nd >= 1 && (factor > 1 || d % 2 == 0)) return a to grid.time(ia + nd)
        }
        return a to a + (b - a) * factor
    }

    /** Il loop sta nel brano: niente prima di 0, niente dopo la fine, almeno 50 ms. */
    fun valid(a: Double, b: Double, total: Double): Boolean = a >= -1e-6 && b <= total + 1e-6 && b - a >= 0.05
}

/**
 * Snap alla griglia (DECISIONI §7z44): testina, A e B si fermano solo sulle linee della nota scelta, e − + saltano da una
 * linea all'altra. [div] 1 = la battuta intera (1/1), 2 = 1/2, 4 = 1/4 (il battito), 8 = 1/8, 16 = 1/16. Le linee ripartono
 * da ogni battere (in 3/4 la metà cade sul primo e sul terzo battito) e fra due battiti dividono lo spazio in parti uguali,
 * così seguono anche un tempo che si muove.
 */
object GridSnap {
    /** Le note che si scelgono, come denominatori (0 = snap spento). */
    val DIVISIONS = listOf(1, 2, 4, 8, 16)

    private const val EPS = 1e-4

    fun label(div: Int): String = "1/$div"

    /** Passo in battiti: 1/1 = la battuta di [meter] battiti, poi 4/div (il battito è la semiminima). */
    fun stepBeats(div: Int, meter: Int): Double = if (div <= 1) meter.toDouble() else 4.0 / div

    private fun usable(g: BeatGrid): Boolean = g.beats.isNotEmpty() && g.period > 0 && g.meter > 0

    /** Istante della posizione [beat] in battiti, anche fra due battiti. */
    fun timeAtBeat(g: BeatGrid, beat: Double): Double {
        val i = floor(beat).toInt()
        val f = beat - i
        val t0 = g.time(i)
        return if (f < 1e-9) t0 else t0 + f * (g.time(i + 1) - t0)
    }

    /** Le linee della battuta di [t], di quella prima e di quella dopo, più il battere che segue: in ordine. */
    private fun lines(g: BeatGrid, div: Int, t: Double): DoubleArray {
        var i = g.nearest(t)
        if (g.time(i) > t) i--
        val d = i - Math.floorMod(i - g.downbeat, g.meter)
        val s = stepBeats(div, g.meter)
        val per = kotlin.math.ceil(g.meter / s - 1e-9).toInt().coerceAtLeast(1) // linee in una battuta
        val out = DoubleArray(3 * per + 1)
        var n = 0
        for (bar in -1..1) {
            val d0 = d + bar * g.meter
            for (k in 0 until per) out[n++] = timeAtBeat(g, d0 + k * s)
        }
        out[n] = g.time(d + 2 * g.meter)
        return out
    }

    /** La linea più vicina a [t]. */
    fun nearest(g: BeatGrid, div: Int, t: Double): Double {
        if (!usable(g)) return t
        var best = t
        var bd = Double.MAX_VALUE
        for (x in lines(g, div, t)) { val d = abs(x - t); if (d < bd) { bd = d; best = x } }
        return best
    }

    /**
     * La prima linea dopo [t] (+). [tolerance]: mentre suona, una linea a meno di tanto si salta (ci arriverebbe da sola un
     * attimo dopo e il tasto sembrerebbe non fare niente).
     */
    fun next(g: BeatGrid, div: Int, t: Double, tolerance: Double = 0.0): Double {
        if (!usable(g)) return t
        for (x in lines(g, div, t)) if (x > t + tolerance + EPS) return x
        return t
    }

    /** L'ultima linea prima di [t] (−); con [tolerance], mentre suona, una linea appena passata non conta. */
    fun previous(g: BeatGrid, div: Int, t: Double, tolerance: Double = 0.0): Double {
        if (!usable(g)) return t
        val l = lines(g, div, t)
        for (k in l.indices.reversed()) if (l[k] < t - tolerance - EPS) return l[k]
        return t
    }

    /** Tolleranza di − e + mentre suona: un po' meno di metà passo, al massimo 0,15 s. */
    fun playingTolerance(g: BeatGrid, div: Int): Double = min(0.15, 0.4 * stepBeats(div, g.meter) * g.period)
}

/** Allenamento progressivo: la velocità parte da [startPct] e sale di [stepPct] ogni [every] giri del loop fino a [endPct]. */
class SpeedTrainer(val startPct: Int, val endPct: Int, val stepPct: Int, val every: Int) {
    var loops: Int = 0
        private set

    /** Velocità (%) al giro corrente. */
    val speedPct: Int get() = min(max(endPct, startPct), startPct + (loops / max(1, every)) * max(1, stepPct))
    val done: Boolean get() = speedPct >= max(endPct, startPct)

    /** Un giro in più del loop: restituisce la nuova velocità (%) se cambia, altrimenti null. */
    fun onLoop(): Int? {
        val before = speedPct
        loops++
        return speedPct.takeIf { it != before }
    }

    companion object {
        val STARTS = listOf(50, 60, 70, 75, 80, 90)
        val ENDS = listOf(80, 90, 100, 105, 110, 120)
        val STEPS = listOf(1, 2, 5, 10)
        val EVERY = listOf(1, 2, 3, 4)
    }
}

/** Un loop salvato con il suo nome (Strofa, Ritornello, Assolo…). */
class SavedLoop(val name: String, val a: Double, val b: Double)

/**
 * Impostazioni di un brano, ricordate fra un'apertura e l'altra: tonalità, intonazione e velocità, correzioni del tempo
 * (doppio/metà, battute da 3 o 4, battere), loop salvati.
 */
class SongPrefs(
    val semitones: Int = 0,
    val cents: Int = 0,
    val speed: Float = 1f,
    val bpmFactor: Double = 1.0,
    val meter: Int = 4,
    val downbeatAt: Double? = null,
    val loops: List<SavedLoop> = emptyList(),
) {
    fun copy(
        semitones: Int = this.semitones, cents: Int = this.cents, speed: Float = this.speed, bpmFactor: Double = this.bpmFactor,
        meter: Int = this.meter, downbeatAt: Double? = this.downbeatAt, loops: List<SavedLoop> = this.loops,
    ) = SongPrefs(semitones, cents, speed, bpmFactor, meter, downbeatAt, loops)

    val isDefault: Boolean
        get() = semitones == 0 && cents == 0 && speed == 1f && bpmFactor == 1.0 && meter == 4 && downbeatAt == null && loops.isEmpty()

    fun toJson(): String = MiniJson.write(
        linkedMapOf(
            "st" to semitones, "ct" to cents, "sp" to speed.toDouble(), "bf" to bpmFactor, "m" to meter,
            "db" to downbeatAt, "loops" to loops.map { linkedMapOf("n" to it.name, "a" to it.a, "b" to it.b) },
        )
    )

    companion object {
        const val MAX_LOOPS = 24

        @Suppress("UNCHECKED_CAST")
        fun fromJson(text: String?): SongPrefs {
            val m = text?.let { runCatching { MiniJson.parse(it) }.getOrNull() } as? Map<String, Any?> ?: return SongPrefs()
            val loops = m.list("loops").orEmpty().mapNotNull { e ->
                val o = e as? Map<String, Any?> ?: return@mapNotNull null
                val a = o.num("a") ?: return@mapNotNull null
                val b = o.num("b") ?: return@mapNotNull null
                if (b - a < 0.05) null else SavedLoop(o.str("n") ?: "", a, b)
            }.take(MAX_LOOPS)
            val bf = m.num("bf") ?: 1.0
            return SongPrefs(
                semitones = m.int("st", 0).coerceIn(-12, 12),
                cents = m.int("ct", 0).coerceIn(-50, 50),
                speed = (m.num("sp") ?: 1.0).toFloat().coerceIn(0.5f, 1.5f),
                bpmFactor = if (bf > 1.5) 2.0 else if (bf < 0.75) 0.5 else 1.0,
                meter = if (m.int("m", 4) == 3) 3 else 4,
                downbeatAt = m.num("db"),
                loops = loops,
            )
        }

        /**
         * Chiave delle impostazioni di un brano: nome e durata (al secondo) del file. Lo stesso brano aperto da un'altra
         * cartella o riscaricato si ritrova; due brani diversi con lo stesso nome quasi mai hanno la stessa durata.
         */
        fun key(name: String, seconds: Double): String {
            val sec = if (seconds > 0) seconds.roundToLong() else -1L
            val h = (name.trim().lowercase() + "|" + sec).hashCode().toLong() and 0xffffffffL
            return "pl_song_" + h.toString(16)
        }
    }
}

/** Durata di una battuta in secondi del brano ([meter] battiti a [bpm]): il pre-roll «1 battuta». */
fun barSeconds(bpm: Double, meter: Int): Double = if (bpm > 0) meter * 60.0 / bpm else 0.0

/** Arrotonda la velocità a 1/10000 (il passo dei BPM: 1 BPM su 131 = 0,76 %). */
fun roundSpeed(v: Float): Float = (v * 10000f).roundToInt() / 10000f

/** Fattore di velocità per avere [targetBpm] da un brano a [bpm], nei limiti del motore. */
fun speedForBpm(targetBpm: Double, bpm: Double): Float =
    if (bpm <= 0) 1f else roundSpeed((targetBpm / bpm).toFloat().coerceIn(0.5f, 1.5f))

/** Il passo dei pulsanti −/+ del tempo: 1 BPM, arrotondando al BPM intero più vicino nel verso scelto. */
fun stepBpm(current: Double, dir: Int): Double {
    val r = floor(current + 0.5)
    return if (abs(current - r) > 0.05) (if (dir > 0) kotlin.math.ceil(current) else floor(current)) else r + dir
}
