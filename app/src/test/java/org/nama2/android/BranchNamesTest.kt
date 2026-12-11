package org.nama2.android

import org.nama2.android.rig.Blocks
import org.nama2.android.rig.Topology
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Nomi dei pedali con la lettera del ramo e pedali da aggiungere (7z33). */
class BranchNamesTest {
    private val split = Topology.DEFAULT.withSplit(true)
    private fun only(vararg present: Int): (Int) -> Boolean = { it in present }

    @Test fun lettereDelRamo() {
        val t = split.toSectionEnd(Block.REVERB, Topology.LEFT)!!.toSectionEnd(Block.secondOf(Block.PAD), Topology.RIGHT)!!
        assertEquals("Reverb L", Blocks.shownName(Block.REVERB, t))
        assertEquals("Pad R", Blocks.shownName(Block.secondOf(Block.PAD), t))
        assertEquals("Delay", Blocks.shownName(Block.DELAY, t)) // nel comune, primo esemplare: niente
        assertEquals("Delay 2", Blocks.shownName(Block.secondOf(Block.DELAY), t)) // nel comune, secondo: «2»
        assertEquals("Reverb", Blocks.shownName(Block.REVERB, t.withSplit(false))) // split spento: niente lettere
        assertEquals("NAM 1", Blocks.shownName(Block.NAM1, t))
    }

    @Test fun controparteNelRamoOpposto() {
        val l = split.toSectionEnd(Block.REVERB, Topology.LEFT)!!
        val a = Blocks.counterparts(l, only(Block.REVERB)).single { Block.kindOf(it.block) == Block.REVERB }
        assertEquals(Block.secondOf(Block.REVERB), a.block)
        assertEquals(Topology.RIGHT, a.section)
        val r = split.toSectionEnd(Block.secondOf(Block.PAD), Topology.RIGHT)!!
        val b = Blocks.counterparts(r, only(Block.secondOf(Block.PAD))).single { Block.kindOf(it.block) == Block.PAD }
        assertEquals(Block.PAD, b.block)
        assertEquals(Topology.LEFT, b.section)
    }

    @Test fun fuoriDaiRamiESenzaNessuno() {
        val c = Blocks.counterparts(split, only(Block.PAD)).single { Block.kindOf(it.block) == Block.PAD }
        assertEquals(Block.secondOf(Block.PAD), c.block) // il primo è nel comune: il secondo a destra
        assertEquals(Topology.RIGHT, c.section)
        val n = Blocks.counterparts(split, only()).single { Block.kindOf(it.block) == Block.PAD }
        assertEquals(Block.secondOf(Block.PAD), n.block)
        assertEquals(Topology.RIGHT, n.section)
    }

    @Test fun conEntrambiNienteESplitSpentoSoloSecondi() {
        val t = split.toSectionEnd(Block.REVERB, Topology.LEFT)!!
        assertNull(Blocks.counterparts(t, only(Block.REVERB, Block.secondOf(Block.REVERB))).firstOrNull { Block.kindOf(it.block) == Block.REVERB })
        val off = Blocks.counterparts(split.withSplit(false), only(Block.secondOf(Block.PAD)))
        assertEquals(null, off.firstOrNull { Block.kindOf(it.block) == Block.PAD })
        assertEquals(true, off.all { it.block >= Block.B2_BASE })
    }
}
