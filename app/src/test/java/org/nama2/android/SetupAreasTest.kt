package org.nama2.android

import org.nama2.android.rig.Blocks
import org.nama2.android.rig.SetupAreas
import org.nama2.android.rig.Topology
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pagina Setup (7z31): zone a rami con lo split acceso, Pre/Amp/Post con lo split spento, spostamenti fra le zone. */
class SetupAreasTest {
    /** Come la pagina: i pedali del primo esemplare sempre, i secondi solo se sono sulla Board (qui il Riverbero 2). */
    private val rev2 = Block.secondOf(Block.REVERB)
    private val shown: (Int) -> Boolean = { it < Block.COUNT || it == rev2 }
    private val on = Topology.DEFAULT.switchedOn { it == rev2 }

    @Test fun splitAccesoZoneEScritte() {
        val s = SetupAreas(on, shown)
        assertEquals(listOf(SetupAreas.Kind.BEFORE_SPLIT, SetupAreas.Kind.LEFT, SetupAreas.Kind.RIGHT, SetupAreas.Kind.AFTER_MIX), s.areas.map { it.kind })
        assertEquals(on.section(Topology.PRE).filter(shown), s.areas[0].blocks)
        assertEquals(listOf(Block.NAM2), s.areas[2].blocks) // i secondi esemplari non usati non si vedono
        assertTrue(s.isBranch(1) && s.isBranch(2) && !s.isBranch(0) && !s.isBranch(3))
        // nei rami L e R, prima dello split i numeri
        assertEquals("L", s.label(Block.NAM1))
        assertEquals("R", s.label(Block.NAM2))
        s.areas[0].blocks.forEachIndexed { i, b -> assertEquals("${i + 1}", s.label(b)) }
        assertTrue(s.silent.isEmpty())
    }

    @Test fun spostamentiFraLeZone() {
        val s = SetupAreas(on, shown)
        // il Delay dal ramo L in testa al ramo R
        val t = s.move(Block.DELAY, 2, 0)!!
        assertEquals(Topology.RIGHT, t.sectionOf(Block.DELAY))
        assertEquals(listOf(Block.DELAY, Block.NAM2), t.section(Topology.RIGHT).filter(shown))
        // in fondo al ramo R
        assertEquals(Block.DELAY, s.move(Block.DELAY, 2, 1)!!.section(Topology.RIGHT).filter(shown).last())
        // nella zona vuota dopo il MIX
        val p = s.move(Block.REVERB, 3, 0)!!
        assertEquals(listOf(Block.REVERB), p.section(Topology.POST).filter(shown))
        // dall'ultimo al primo posto, con un gesto
        val last = SetupAreas(p, shown)
        val f = last.move(Block.REVERB, 0, 0)!!
        assertEquals(Block.REVERB, f.items.first())
        // lo stesso posto: niente
        val left = s.areas[1].blocks
        assertNull(s.move(left[0], 1, 0))
        assertNull(s.move(left[0], 1, 1))
        // dentro lo stesso ramo: il primo in fondo, gli altri pedali restano in ordine
        val e = s.move(left[0], 1, left.size)!!
        assertEquals(left.drop(1) + left[0], e.section(Topology.LEFT).filter(shown))
        // i segnaposti non si muovono
        assertNull(s.move(Block.MARK_SPLIT, 1, 0))
        assertEquals(on.items.indexOf(Block.MARK_MIX), e.items.indexOf(Block.MARK_MIX))
    }

    @Test fun splitSpentoPreAmpPost() {
        val off = Topology.DEFAULT
        val s = SetupAreas(off, shown)
        val sec = Blocks.sections(off.chain().filter(shown))
        assertEquals(listOf(SetupAreas.Kind.PRE, SetupAreas.Kind.AMP, SetupAreas.Kind.POST), s.areas.map { it.kind })
        assertEquals(sec.pre, s.areas[0].blocks)
        assertEquals(sec.amp, s.areas[1].blocks)
        assertEquals(sec.post, s.areas[2].blocks)
        // numeri di seguito, come la catena
        assertEquals((1..Block.COUNT).map { "$it" }, off.order18.map { s.label(it) })
        // l'ultimo pedale (qui il Riverbero 2) al primo posto
        val lastBlock = s.areas[2].blocks.last()
        assertEquals(rev2, lastBlock)
        assertEquals(lastBlock, s.move(lastBlock, 0, 0)!!.blocks.first())
        // un pedale fra i due NAM
        val t = s.move(Block.GATE, 1, 1)!!
        assertEquals(Block.NAM1, t.order18[t.order18.indexOf(Block.GATE) - 1])
        assertNull(s.move(Block.GATE, 0, 0))
    }

    @Test fun splitSpentoLatoDestroAParte() {
        val off = on.withSplit(false)
        val s = SetupAreas(off, shown)
        assertEquals(listOf(Block.NAM2), s.silent)
        assertTrue(s.areas.none { Block.NAM2 in it.blocks })
        assertEquals("", s.label(Block.NAM2))
    }
}
