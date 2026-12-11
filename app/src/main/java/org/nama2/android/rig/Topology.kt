package org.nama2.android.rig

import org.nama2.android.Block

/**
 * Split (DECISIONI 7z31): la fila della catena come la usa il motore, cioè i [Block.ALL] blocchi dei due esemplari e i
 * segnaposti [Block.MARK_SPLIT], [Block.MARK_RIGHT], [Block.MARK_MIX] (sempre in quest'ordine), più l'interruttore dello split.
 * Sezioni: [PRE] comune prima dello split, [LEFT] lato sinistro, [RIGHT] lato destro, [POST] comune dopo il mixer.
 * A split spento suona tutto tranne il lato destro, in fila: è la catena di prima dello split.
 */
class Topology private constructor(val items: List<Int>, val split: Boolean) {

    /** Blocchi nell'ordine della fila, senza segnaposti. */
    val blocks: List<Int> get() = items.filter { !isMark(it) }

    /** Ordine dei 18 blocchi del primo esemplare (preset salvati prima dello split, schermate che conoscono solo quelli). */
    val order18: List<Int> get() = items.filter { it in 0 until Block.COUNT }

    /** Sezione della voce di indice [i]: i segnaposti stanno nella sezione che aprono. */
    fun sectionOfIndex(i: Int): Int {
        var s = 0
        for (k in 0..i.coerceAtMost(items.lastIndex)) if (isMark(items[k])) s++
        return s
    }

    /** Sezione del blocco [block] (−1 se non c'è). */
    fun sectionOf(block: Int): Int = items.indexOf(block).let { if (it < 0) -1 else sectionOfIndex(it) }

    /** I blocchi della sezione [s], in ordine. */
    fun section(s: Int): List<Int> {
        val out = ArrayList<Int>()
        var cur = PRE
        for (x in items) if (isMark(x)) cur++ else if (cur == s) out.add(x)
        return out
    }

    /** I blocchi che suonano in fila a split spento (tutto tranne il lato destro): le schede Pre/Amp/Post della Board. */
    fun chain(): List<Int> = section(PRE) + section(LEFT) + section(POST)

    /** Lo stesso, con l'interruttore [on]. */
    fun withSplit(on: Boolean): Topology = Topology(items, on)

    /**
     * Le posizioni della fila occupate dalle voci di [seq] (le stesse, in un altro ordine) prendono l'ordine di [seq]; il resto non
     * si muove. null se [seq] non è un riordino di voci della fila, se non cambia niente o se i segnaposti finirebbero fuori ordine.
     */
    fun reorder(seq: List<Int>): Topology? {
        val set = seq.toSet()
        if (set.size != seq.size || !items.containsAll(set)) return null
        val next = seq.iterator()
        val n = items.map { x -> if (x in set) next.next() else x }
        return if (n == items) null else of(n, split)
    }

    /** Sposta la voce [x] (blocco o segnaposto) nella posizione [to] della fila. null se non cambia o se non è valido. */
    fun moveTo(x: Int, to: Int): Topology? {
        val i = items.indexOf(x)
        if (i < 0) return null
        val m = items.toMutableList()
        m.removeAt(i)
        m.add(to.coerceIn(0, m.size), x)
        return if (m == items) null else of(m, split)
    }

    /**
     * Trascinamento fra i pedali mostrati [shown] (tutti della stessa sezione, in ordine di fila): [block] finisce nella posizione
     * [to] dell'elenco riordinato; i blocchi non mostrati restano dove sono. null se non cambia niente.
     */
    fun moveAmong(shown: List<Int>, block: Int, to: Int): Topology? {
        if (block !in shown) return null
        val rest = shown - block
        val seq = rest.toMutableList().apply { add(to.coerceIn(0, rest.size), block) }
        return if (seq == shown) null else reorder(seq)
    }

    /** [block] in fondo alla sezione [s], subito prima del segnaposto che la chiude (in fondo alla fila per [POST]). */
    fun toSectionEnd(block: Int, s: Int): Topology? {
        if (isMark(block) || block !in items) return null
        val m = items.toMutableList()
        m.remove(block)
        val end = when (s) {
            PRE -> m.indexOf(Block.MARK_SPLIT)
            LEFT -> m.indexOf(Block.MARK_RIGHT)
            RIGHT -> m.indexOf(Block.MARK_MIX)
            else -> m.size
        }
        m.add(end, block)
        return if (m == items) null else of(m, split)
    }

    /** [block] subito dopo [after] nella fila. */
    fun placeAfter(block: Int, after: Int): Topology? {
        if (block == after || isMark(block) || block !in items) return null
        val m = items.toMutableList()
        m.remove(block)
        val j = m.indexOf(after)
        if (j < 0) return null
        m.add(j + 1, block)
        return if (m == items) null else of(m, split)
    }

    /** I segnaposti non sono mai stati disposti: tutti e tre in fondo alla fila, uno dopo l'altro. */
    fun pristine(): Boolean = items.takeLast(3) == MARKS

    /**
     * Accensione dello split. La prima volta (segnaposti mai disposti) prepara i lati: lo split va subito prima del primo NAM,
     * l'altro NAM passa al lato destro insieme ai secondi esemplari non usati ([isActive] = acceso o sulla Board); tutto il resto
     * resta com'era (prima del NAM = comune, dopo = lato sinistro). Le volte dopo cambia solo l'interruttore.
     */
    fun switchedOn(isActive: (Int) -> Boolean): Topology {
        if (!pristine()) return Topology(items, true)
        val all = blocks
        val first = all.firstOrNull { Block.isNam(it) } ?: return Topology(items, true)
        val other = if (first == Block.NAM1) Block.NAM2 else Block.NAM1
        val parked = all.filter { it >= Block.B2_BASE && !isActive(it) }
        val main = all.filter { it != other && it !in parked }
        val k = main.indexOf(first)
        val n = main.subList(0, k) + Block.MARK_SPLIT + main.subList(k, main.size) + Block.MARK_RIGHT + other + parked + Block.MARK_MIX
        return of(n, true) ?: Topology(items, true)
    }

    /**
     * Segnale stereo all'uscita di ogni voce della fila, come nel motore: [effect] dice cosa fa il blocco al segnale (true lo rende
     * stereo, false mono, null lo lascia com'è: spento, o l'IR libera). I due lati partono da com'è il segnale allo split; dopo il
     * mixer è stereo. A split spento il lato destro non suona (lo si mostra come se partisse dallo split) e dopo il mixer si
     * continua dal lato sinistro.
     */
    fun stereoFlags(effect: (Int) -> Boolean?): List<Boolean> {
        var st = false
        var atSplit = false
        var leftEnd = false
        return items.map { x ->
            when (x) {
                Block.MARK_SPLIT -> atSplit = st
                Block.MARK_RIGHT -> { leftEnd = st; st = atSplit }
                Block.MARK_MIX -> st = if (split) true else leftEnd
                else -> effect(x)?.let { st = it }
            }
            st
        }
    }

    /** Fila per le impostazioni salvate. */
    fun format(): String = items.joinToString(",")

    override fun equals(other: Any?): Boolean = other is Topology && other.items == items && other.split == split
    override fun hashCode(): Int = items.hashCode() * 31 + split.hashCode()
    override fun toString(): String = "Topology(${format()}, split=$split)"

    companion object {
        const val PRE = 0
        const val LEFT = 1
        const val RIGHT = 2
        const val POST = 3

        private val MARKS = listOf(Block.MARK_SPLIT, Block.MARK_RIGHT, Block.MARK_MIX)

        fun isMark(x: Int): Boolean = x == Block.MARK_SPLIT || x == Block.MARK_RIGHT || x == Block.MARK_MIX

        /** Ogni blocco dei due esemplari una volta, i tre segnaposti una volta ciascuno e in ordine (come validTopology in C++). */
        fun isValid(items: List<Int>): Boolean {
            if (items.size != Block.TOPO_SIZE) return false
            val seen = BooleanArray(Block.ALL)
            var marks = 0
            for (x in items) {
                if (isMark(x)) {
                    if (marks > 2 || x != MARKS[marks]) return false
                    marks++
                } else {
                    if (x !in 0 until Block.ALL || seen[x]) return false
                    seen[x] = true
                }
            }
            return marks == 3
        }

        fun of(items: List<Int>, split: Boolean): Topology? = if (isValid(items)) Topology(items.toList(), split) else null

        /** Dall'ordine dei 18 blocchi di prima: i secondi esemplari in fondo, poi i segnaposti, split spento (come in C++). */
        fun fromOrder(order: List<Int>): Topology {
            val o = if (Block.isValid(order)) order else Block.DEFAULT_ORDER
            return Topology(o + (Block.B2_BASE until Block.ALL) + MARKS, false)
        }

        val DEFAULT: Topology = fromOrder(Block.DEFAULT_ORDER)

        fun parse(text: String?, split: Boolean): Topology? =
            text?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.let { of(it, split) }
    }
}
