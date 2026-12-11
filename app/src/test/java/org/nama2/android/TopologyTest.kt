package org.nama2.android

import org.nama2.android.rig.Blocks
import org.nama2.android.rig.Topology
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Split (7z31): la fila con i secondi esemplari e i segnaposti, come la vuole il motore (validTopology in C++). */
class TopologyTest {
    private val d = Topology.DEFAULT

    @Test fun predefinitaComePrima() {
        assertTrue(Topology.isValid(d.items))
        assertFalse(d.split)
        assertEquals(Block.DEFAULT_ORDER, d.order18)
        assertEquals(Block.DEFAULT_ORDER + (Block.B2_BASE until Block.ALL), d.chain())
        assertTrue(d.pristine())
        assertEquals(d, Topology.parse(d.format(), false))
        assertNull(Topology.parse("1,2,3", false))
        assertEquals(Block.DEFAULT_ORDER.reversed(), Topology.fromOrder(Block.DEFAULT_ORDER.reversed()).order18)
    }

    @Test fun segnapostiInOrdineEBlocchiUnaVolta() {
        val swapped = d.items.toMutableList().apply {
            val a = indexOf(Block.MARK_SPLIT)
            val b = indexOf(Block.MARK_MIX)
            this[a] = Block.MARK_MIX
            this[b] = Block.MARK_SPLIT
        }
        assertFalse(Topology.isValid(swapped))
        assertFalse(Topology.isValid(d.items.dropLast(1)))
        assertFalse(Topology.isValid(d.items.toMutableList().apply { this[0] = this[1] }))
        assertNull(d.moveTo(Block.MARK_MIX, 0)) // il mixer davanti allo split
    }

    @Test fun primaAccensione() {
        val on = d.switchedOn { false }
        assertTrue(on.split)
        // prima del primo NAM: comune; dal primo NAM: sinistra; l'altro NAM e i secondi esemplari non usati: destra
        val k = Block.DEFAULT_ORDER.indexOf(Block.NAM1)
        assertEquals(Block.DEFAULT_ORDER.subList(0, k), on.section(Topology.PRE))
        assertEquals(Block.DEFAULT_ORDER.subList(k, Block.COUNT) - Block.NAM2, on.section(Topology.LEFT))
        assertEquals(listOf(Block.NAM2) + (Block.B2_BASE until Block.ALL), on.section(Topology.RIGHT))
        assertTrue(on.section(Topology.POST).isEmpty())
        assertFalse(on.pristine())
        // spento e riacceso: i lati restano come sono
        assertEquals(on.items, on.withSplit(false).switchedOn { false }.items)
        // un secondo esemplare già usato resta dov'era
        val rev2 = Block.secondOf(Block.REVERB)
        assertEquals(Topology.LEFT, d.switchedOn { it == rev2 }.sectionOf(rev2))
    }

    @Test fun spostamenti() {
        val on = d.switchedOn { false }
        val left = on.section(Topology.LEFT)
        // dentro un lato: gli altri blocchi non si muovono
        val moved = on.moveAmong(left, left.last(), 0)!!
        assertEquals(listOf(left.last()) + left.dropLast(1), moved.section(Topology.LEFT))
        assertEquals(on.section(Topology.RIGHT), moved.section(Topology.RIGHT))
        assertNull(on.moveAmong(left, left[0], 0))
        // in fondo al lato destro; subito dopo un altro blocco
        assertEquals(Block.CHORUS, on.toSectionEnd(Block.CHORUS, Topology.RIGHT)!!.section(Topology.RIGHT).last())
        val del2 = Block.secondOf(Block.DELAY)
        val after = on.placeAfter(del2, Block.DELAY)!!
        assertEquals(after.items.indexOf(Block.DELAY) + 1, after.items.indexOf(del2))
        // l'ordine a 18 blocchi si riordina negli stessi posti: segnaposti e secondi esemplari fermi
        val o = on.order18.reversed()
        val r = on.reorder(o)!!
        assertEquals(o, r.order18)
        assertEquals(on.items.indexOf(Block.MARK_SPLIT), r.items.indexOf(Block.MARK_SPLIT))
        assertEquals(on.items.indexOf(del2), r.items.indexOf(del2))
        // un segnaposto si sposta come un pedale
        val mix = on.moveTo(Block.MARK_MIX, on.items.indexOf(Block.MARK_RIGHT) + 2)!!
        assertEquals(1, mix.section(Topology.RIGHT).size)
    }

    @Test fun stereo() {
        val on = d.switchedOn { false }
        val i = on.items
        val fx: (Int) -> Boolean? = { b -> if (b == Block.CHORUS) true else null }
        val fl = on.stereoFlags(fx)
        assertTrue(fl[i.indexOf(Block.CHORUS)])          // dopo il chorus, a sinistra
        assertFalse(fl[i.indexOf(Block.NAM2)])           // a destra si riparte dallo split: mono
        assertTrue(fl[i.indexOf(Block.MARK_MIX)])        // il mixer esce stereo
        // split spento: dopo il mixer si continua dal lato sinistro
        val off = on.withSplit(false).stereoFlags(fx)
        assertEquals(off[i.indexOf(Block.MARK_RIGHT) - 1], off[i.indexOf(Block.MARK_MIX)])
    }

    @Test fun secondiEsemplari() {
        for ((n, k) in Block.FX_KINDS.withIndex()) {
            val b = Block.B2_BASE + n
            val d1 = Blocks.def(k)
            val d2 = Blocks.def(b)
            assertEquals(b, d2.id)
            assertEquals(d1.name + " 2", d2.name)
            assertEquals(d1.params.map { Param.fx2(it) }, d2.params)
            assertTrue(d2.params.all { it >= Param.FX2_BASE })
            assertEquals(Param.fx2(d1.onParam), d2.onParam)
            assertEquals(b, Block.secondOf(k))
            assertEquals(k, Block.kindOf(b))
        }
    }
}
