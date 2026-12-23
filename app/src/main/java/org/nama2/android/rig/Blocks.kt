package org.nama2.android.rig

import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T

/**
 * Un blocco della pedalboard: nome, interruttore e parametri che gli appartengono
 * (quelli salvati nel suo preset di effetto e copiati nei preset di pedalboard).
 */
class BlockDef(
    val id: Int,
    /** Nome fisso; se [nameRes] non è 0 il nome viene dalle stringhe (tradotto). */
    val label: String,
    val onParam: Int,
    val params: List<Int>,
    /** Parametro "tipo" con valori ricordati per ogni tipo (saturazioni), altrimenti null. */
    val typeParam: Int? = null,
    val stereo: Boolean = false,
    /** Il blocco lascia il segnale com'è (mono resta mono, stereo resta stereo): l'IR libera. */
    val keepsStereo: Boolean = false,
    val nameRes: Int = 0,
    /** Aggiunto al nome: « 2» nei secondi esemplari. */
    val suffix: String = "",
) {
    val name: String get() = (if (nameRes != 0) T.s(nameRes) else label) + suffix
    val isNam: Boolean get() = Block.isNam(id)
}

object Blocks {
    private fun range(a: Int, b: Int) = (a..b).toList()

    /** I 12 valori grezzi dei controlli di un modello parametrico: 0 = NAM 1, 1 = NAM 2, 2 = pedale libero. */
    private fun pnamCtl(instance: Int) = (0 until Param.PNAM_MAX_CONTROLS).map { Param.pnamControl(instance, it) }

    val all: List<BlockDef> = listOf(
        BlockDef(Block.GATE, "Gate", Param.GATE_ON, listOf(Param.GATE_ON, Param.GATE_THRESHOLD_DB, Param.GATE_RELEASE_MS)),
        BlockDef(Block.COMP, "Comp", Param.COMP_ON, range(Param.COMP_ON, Param.COMP_SC_HPF_HZ)),
        BlockDef(Block.BOOST, "Boost", Param.BOOST_ON, range(Param.BOOST_ON, Param.BOOST_GAIN_DB), typeParam = Param.BOOST_TYPE),
        BlockDef(Block.DRIVE, "Drive", Param.DRIVE_ON, range(Param.DRIVE_ON, Param.DRIVE_MIX), typeParam = Param.DRIVE_TYPE),
        BlockDef(Block.NAM1, "NAM 1", Param.AMP1_ON, listOf(Param.AMP1_ON, Param.AMP1_IN_DB, Param.AMP1_OUT_DB, Param.AMP1_IR_ON, Param.AMP1_IR_DB, Param.AMP1_IR_LEN) + pnamCtl(0)),
        BlockDef(Block.NAM2, "NAM 2", Param.AMP2_ON, listOf(Param.AMP2_ON, Param.AMP2_IN_DB, Param.AMP2_OUT_DB, Param.AMP2_IR_ON, Param.AMP2_IR_DB, Param.AMP2_IR_LEN) + pnamCtl(1)),
        BlockDef(Block.EQ, "EQ", Param.EQ_ON, range(Param.EQ_ON, Param.EQ_TREBLE_DB) + range(Param.EQ_MODE, Param.EQ_LEVEL_DB)),
        BlockDef(Block.CHORUS, "Chorus", Param.CHORUS_ON, range(Param.CHORUS_ON, Param.CHORUS_MIX), stereo = true),
        BlockDef(Block.PHASER, "Phaser", Param.PHASER_ON, range(Param.PHASER_ON, Param.PHASER_MIX), stereo = true),
        BlockDef(
            Block.DELAY, "Delay", Param.DELAY_ON,
            range(Param.DELAY_ON, Param.DELAY_MIX) + range(Param.DELAY_MODEL, Param.DELAY_BPM) + Param.DELAY_BLEND +
                Param.DELAY_DUCK + Param.DELAY_DUCK_RELEASE,
            stereo = true,
        ),
        BlockDef(
            Block.REVERB, "Reverb", Param.REVERB_ON,
            range(Param.REVERB_ON, Param.REVERB_MIX) + range(Param.REVERB_TYPE, Param.REVERB_SHIMMER) + Param.REVERB_BLEND +
                range(Param.REVERB_SWELL_MS, Param.REVERB_MOD),
            stereo = true,
        ),
        BlockDef(Block.IR, "IR", Param.IR_FX_ON, listOf(Param.IR_FX_ON, Param.IR_FX_MIX, Param.IR_FX_LEVEL_DB, Param.IR_FX_LEN), keepsStereo = true),
        BlockDef(Block.PNAM, "NAM parametrico", Param.PNAM_FX_ON, listOf(Param.PNAM_FX_ON, Param.PNAM_FX_IN_DB, Param.PNAM_FX_OUT_DB) + pnamCtl(2), nameRes = R.string.block_pnam),
        // mono se non serve il secondo canale (Classic/Harmonic con L/R in fase), stereo con l'auto-pan: lascia com'è
        BlockDef(Block.TREMOLO, "Tremolo", Param.TREMOLO_ON, range(Param.TREMOLO_ON, Param.TREMOLO_STEREO), keepsStereo = true),
        BlockDef(Block.WAH, "Wah", Param.WAH_ON, range(Param.WAH_ON, Param.WAH_MIX) + Param.WAH_VOICE),
        BlockDef(Block.PITCH, "Pitch", Param.PITCH_ON, range(Param.PITCH_ON, Param.PITCH_SHIFT_MIX) + Param.PITCH_Q + Param.PITCH_DRY_FX),
        // un ingresso, due microfoni: acceso rende stereo (un segnale stereo davanti si somma)
        BlockDef(Block.ROTARY, "Rotary", Param.ROTARY_ON, range(Param.ROTARY_ON, Param.ROTARY_BALANCE) + Param.ROTARY_MIX, stereo = true),
        // freeze alla Deep Freeze: il pulito passa com'è (anche stereo), il congelato è mono uguale sui due canali
        BlockDef(Block.PAD, "Pad", Param.PAD_ON, range(Param.PAD_ON, Param.PAD_TONE) + Param.PAD_SOLO + Param.PAD_MUTE, keepsStereo = true),
    )

    init {
        check(all.map { it.id } == (0 until Block.COUNT).toList()) { "Blocks.all deve seguire gli indici di Block" }
        check(Block.isValid(Block.DEFAULT_ORDER)) { "Block.DEFAULT_ORDER deve contenere ogni blocco una volta" }
    }

    /**
     * Secondi esemplari degli effetti (split, 7z31): blocchi [Block.B2_BASE]…, nell'ordine di [Block.FX_KINDS], con i parametri
     * del secondo esemplare ([Param.fx2]) e il nome del primo seguito da «2».
     */
    val second: List<BlockDef> = Block.FX_KINDS.mapIndexed { i, k ->
        val d = all[k]
        BlockDef(
            id = Block.B2_BASE + i, label = d.label, nameRes = d.nameRes, suffix = " 2", onParam = Param.fx2(d.onParam), params = d.params.map { Param.fx2(it) },
            typeParam = d.typeParam?.let { Param.fx2(it) }, stereo = d.stereo, keepsStereo = d.keepsStereo,
        )
    }

    /** Secondi esemplari che l'interfaccia offre: tutti (blocchi [Block.B2_BASE] until [Block.ALL]). */
    val SECOND_READY: List<Int> = Block.FX_KINDS.map { Block.secondOf(it) }

    /**
     * Lettera con cui un effetto si presenta (7z33): con lo split acceso, quello che sta in un ramo porta la lettera del ramo
     * (« L», « R»); fuori dai rami il secondo esemplare resta « 2» e il primo senza niente. I NAM e il resto non cambiano.
     */
    fun suffix(b: Int, t: Topology): String {
        if (Block.kindOf(b) !in Block.FX_KINDS) return ""
        if (t.split) when (t.sectionOf(b)) {
            Topology.LEFT -> return " L"
            Topology.RIGHT -> return " R"
        }
        return if (Block.instOf(b) == 1) " 2" else ""
    }

    /** Nome del blocco [b] com'è mostrato con la fila [t]: «Reverb L», «Delay R»… */
    fun shownName(b: Int, t: Topology): String = def(Block.kindOf(b)).name + suffix(b, t)

    /** Un effetto da offrire nell'elenco dei pedali da aggiungere: [block] da mettere in fondo al ramo [section]. */
    class Counterpart(val block: Int, val section: Int)

    /**
     * Pedali da aggiungere (7z33): per ogni effetto già presente in un solo esemplare, l'altro, nel ramo opposto: c'è il
     * Riverbero nel ramo L → «Reverb R»; c'è il Pad nel ramo R → «Pad L». Se quello presente non sta in un ramo, il secondo
     * esemplare va a destra e il primo a sinistra. Se nessuno dei due è presente si offre il secondo, a destra. A split spento
     * solo i secondi esemplari mancanti (vanno dopo il primo).
     */
    fun counterparts(t: Topology, present: (Int) -> Boolean): List<Counterpart> = Block.FX_KINDS.mapNotNull { k ->
        val a = k
        val b = Block.secondOf(k)
        val pa = present(a)
        val pb = present(b)
        when {
            pa && pb -> null
            !t.split -> if (pb) null else Counterpart(b, Topology.RIGHT)
            pa -> Counterpart(b, if (t.sectionOf(a) == Topology.LEFT) Topology.RIGHT else if (t.sectionOf(a) == Topology.RIGHT) Topology.LEFT else Topology.RIGHT)
            pb -> Counterpart(a, if (t.sectionOf(b) == Topology.RIGHT) Topology.LEFT else if (t.sectionOf(b) == Topology.LEFT) Topology.RIGHT else Topology.LEFT)
            else -> Counterpart(b, Topology.RIGHT)
        }
    }

    /** Definizione del blocco [id]: primo esemplare (0 until [Block.COUNT]) o secondo ([Block.B2_BASE] until [Block.ALL]). */
    fun def(id: Int): BlockDef = if (id < Block.COUNT) all[id] else second[id - Block.B2_BASE]

    /** Parametri della pedalboard che non appartengono a un singolo blocco: collegamento dei due NAM. */
    val BOARD_EXTRA = listOf(Param.AMP_ROUTING, Param.AMP_PARALLEL_BLEND)

    /** Solo nei preset globali: ingresso, uscita, normalizzazione dei modelli. */
    val GLOBAL_ONLY = listOf(Param.INPUT_GAIN_DB, Param.MASTER_DB, Param.AMP_NORMALIZE)

    /** Split (7z31): mixer dei due lati e secondi esemplari degli effetti. Stanno nei preset come gli altri parametri: quelli
     *  salvati prima non li hanno e li riportano ai default (secondi esemplari spenti, suono invariato). */
    val SPLIT_PARAMS: List<Int> = (Param.SPLIT_LEVEL_L..Param.SPLIT_PAN_R).toList() + (Param.FX2_BASE until Param.FX2_END).toList() +
        Param.FX_EXTRA.map { Param.fx2(it) }

    /** Tutti i parametri di una pedalboard (blocchi + collegamento NAM + split). */
    val BOARD_PARAMS: List<Int> = all.flatMap { it.params } + BOARD_EXTRA + SPLIT_PARAMS

    /** Due NAM affiancati nell'ordine (serie/parallelo disponibili)? */
    fun namAdjacent(order: List<Int>): Boolean {
        val a = order.indexOf(Block.NAM1)
        val b = order.indexOf(Block.NAM2)
        return a >= 0 && b >= 0 && kotlin.math.abs(a - b) == 1
    }

    /** Il NAM che riceve per primo il segnale (quello più a sinistra nella catena). */
    fun firstNam(order: List<Int>): Int =
        if (order.indexOf(Block.NAM1) <= order.indexOf(Block.NAM2)) Block.NAM1 else Block.NAM2

    /** I blocchi della catena divisi nelle tre schede della Board: prima, dentro e dopo i due NAM. */
    class Sections(val pre: List<Int>, val amp: List<Int>, val post: List<Int>)

    /**
     * Pre = tutto ciò che sta prima del primo NAM; Amp = dal primo all'ultimo NAM (di solito i due
     * NAM, più eventuali pedali messi in mezzo); Post = tutto ciò che sta dopo l'ultimo NAM.
     * L'ordine dentro ogni scheda è quello della catena.
     */
    fun sections(order: List<Int>): Sections {
        val nam = order.indices.filter { Block.isNam(order[it]) }
        if (nam.isEmpty()) return Sections(order, emptyList(), emptyList())
        val a = nam.first()
        val b = nam.last()
        return Sections(order.subList(0, a), order.subList(a, b + 1), order.subList(b + 1, order.size))
    }

    /** Sposta il blocco [block] di [delta] posizioni (negativo = verso l'ingresso). */
    fun move(order: List<Int>, block: Int, delta: Int): List<Int> {
        val i = order.indexOf(block)
        if (i < 0) return order
        val j = (i + delta).coerceIn(0, order.lastIndex)
        if (i == j) return order
        val m = order.toMutableList()
        m.removeAt(i)
        m.add(j, block)
        return m
    }

    /** Sposta il blocco nella posizione [to] (trascinamento). */
    fun moveTo(order: List<Int>, block: Int, to: Int): List<Int> = move(order, block, to - order.indexOf(block))

    /** Indice della scheda (0 Pre, 1 Amp, 2 Post) di [block] fra i blocchi [visible], in ordine di catena; -1 se non c'è. */
    fun sectionIndex(visible: List<Int>, block: Int): Int {
        val s = sections(visible)
        return when (block) {
            in s.pre -> 0
            in s.amp -> 1
            in s.post -> 2
            else -> -1
        }
    }

    /**
     * Trascinamento di un pedale nella Board o fra i pedali grandi della modalità Live: [block] va fra i blocchi mostrati
     * [shown] (in ordine di catena, tutti della stessa scheda) e finisce nella posizione [to] dell'elenco (indice finale,
     * come in un elenco riordinato). I blocchi non mostrati (tolti dalla catena, o non fra i pedali grandi) restano dove
     * sono: [block] si mette subito davanti al pedale mostrato che ora lo segue, o subito dopo quello che lo precede se
     * finisce in fondo. [visible] = i blocchi che contano per le schede Pre / Amp / Post.
     * null se non cambia niente o se lo spostamento farebbe cambiare scheda a qualche blocco (un pedale fra i due NAM
     * spinto davanti al primo, per esempio): un pedale si sposta solo dentro la sua scheda.
     */
    fun moveWithinSection(order: List<Int>, visible: Set<Int>, shown: List<Int>, block: Int, to: Int): List<Int>? {
        if (block !in shown || shown.any { it !in order }) return null
        val rest = shown - block
        val at = to.coerceIn(0, rest.size)
        if (rest.toMutableList().apply { add(at, block) } == shown) return null
        val m = order.toMutableList()
        m.remove(block)
        m.add(if (at < rest.size) m.indexOf(rest[at]) else m.indexOf(rest[at - 1]) + 1, block)
        fun groups(o: List<Int>) = sections(o.filter { it in visible }).let { listOf(it.pre.toSet(), it.amp.toSet(), it.post.toSet()) }
        return if (groups(m) == groups(order)) m else null
    }

    /** Segnale stereo all'uscita di ogni posizione (solo blocchi stereo accesi rendono stereo). */
    fun stereoAfter(order: List<Int>, isOn: (Int) -> Boolean): List<Boolean> {
        var st = false
        return order.map { b ->
            val d = def(b)
            if (d.keepsStereo) { /* invariato */ }
            else if (d.stereo && isOn(b)) st = true
            else if (!d.stereo && isOn(b)) st = false
            st
        }
    }

    fun parseOrder(text: String?): List<Int>? {
        val o = text?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return null
        return Block.upgrade(o)
    }

    fun formatOrder(order: List<Int>): String = order.joinToString(",")
}
