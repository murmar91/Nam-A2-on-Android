package org.nama2.android.rig

import org.nama2.android.Block

/**
 * Pagina Setup (DECISIONI 7z31): le zone in cui la pagina mostra i pedali e lo spostamento di un pedale in una zona.
 *
 * Split acceso: [Kind.BEFORE_SPLIT], [Kind.LEFT], [Kind.RIGHT], [Kind.AFTER_MIX], cioè le sezioni della fila; i due rami (L, R)
 * scendono affiancati fra SPLIT e MIX, che restano fermi: il punto di divisione si sposta spostando i pedali fra la parte
 * comune e i rami. Split spento: [Kind.PRE], [Kind.AMP], [Kind.POST] della catena che suona, divise dai NAM come le schede
 * della Board; il lato destro, che non suona, è elencato a parte ([silent]).
 *
 * [shown]: i pedali che la pagina mostra (i secondi esemplari solo se sono sulla Board). Gli altri restano dove sono.
 */
class SetupAreas(val topo: Topology, private val shown: (Int) -> Boolean) {
    enum class Kind { BEFORE_SPLIT, LEFT, RIGHT, AFTER_MIX, PRE, AMP, POST }

    class Area(val kind: Kind, val blocks: List<Int>)

    /** La catena che suona a split spento (tutto tranne il lato destro), solo i pedali mostrati. */
    private val chain: List<Int> = topo.chain().filter(shown)

    /** Le zone, nell'ordine della pagina. */
    val areas: List<Area> = if (topo.split) {
        listOf(
            Area(Kind.BEFORE_SPLIT, topo.section(Topology.PRE).filter(shown)),
            Area(Kind.LEFT, topo.section(Topology.LEFT).filter(shown)),
            Area(Kind.RIGHT, topo.section(Topology.RIGHT).filter(shown)),
            Area(Kind.AFTER_MIX, topo.section(Topology.POST).filter(shown)),
        )
    } else {
        Blocks.sections(chain).let { listOf(Area(Kind.PRE, it.pre), Area(Kind.AMP, it.amp), Area(Kind.POST, it.post)) }
    }

    /** A split spento, i pedali mostrati del lato destro: non suonano e la pagina li elenca a parte. */
    val silent: List<Int> = if (topo.split) emptyList() else topo.section(Topology.RIGHT).filter(shown)

    /** true per i due rami dello split, in cui i pedali stanno in colonna (negli altri casi in griglia). */
    fun isBranch(area: Int): Boolean = areas.getOrNull(area)?.kind.let { it == Kind.LEFT || it == Kind.RIGHT }

    private val labels: Map<Int, String> = buildMap {
        var n = 0
        for (a in areas) when (a.kind) {
            Kind.LEFT -> a.blocks.forEach { put(it, "L") }
            Kind.RIGHT -> a.blocks.forEach { put(it, "R") }
            else -> a.blocks.forEach { put(it, (++n).toString()) }
        }
    }

    /** Scritta in cima al pedale: L o R nei rami, altrimenti il suo numero (prima dello split e dopo il MIX di seguito). */
    fun label(block: Int): String = labels[block] ?: ""

    /**
     * [block] nella zona [area], alla posizione [index] fra i pedali che la zona mostra ora (0 = in testa, la loro quantità =
     * in fondo; se il pedale è già nella zona conta anche lui, come la barra d'inserimento). null se non cambia niente.
     */
    fun move(block: Int, area: Int, index: Int): Topology? {
        val target = areas.getOrNull(area) ?: return null
        if (Topology.isMark(block) || block !in topo.items) return null
        val list = target.blocks
        val j = list.indexOf(block)
        if (j >= 0 && (index == j || index == j + 1)) return null
        if (!topo.split) {
            // a split spento le zone sono pezzi della catena che suona: il pedale si sposta nella catena
            val g = chain.indexOf(block)
            if (g < 0) return null
            val global = areas.take(area).sumOf { it.blocks.size } + index.coerceIn(0, list.size)
            if (global == g || global == g + 1) return null
            return topo.reorder(Blocks.moveTo(chain, block, if (global > g) global - 1 else global))
        }
        val rest = list - block
        val k = (if (j >= 0 && index > j) index - 1 else index).coerceIn(0, rest.size)
        val m = topo.items.toMutableList()
        m.remove(block)
        val at = when {
            k < rest.size -> m.indexOf(rest[k])
            rest.isNotEmpty() -> m.indexOf(rest.last()) + 1
            // zona vuota: in testa alla sua sezione
            else -> when (target.kind) {
                Kind.BEFORE_SPLIT -> 0
                Kind.LEFT -> m.indexOf(Block.MARK_SPLIT) + 1
                Kind.RIGHT -> m.indexOf(Block.MARK_RIGHT) + 1
                else -> m.indexOf(Block.MARK_MIX) + 1
            }
        }
        m.add(at, block)
        return Topology.of(m, true)?.takeIf { it != topo }
    }
}
