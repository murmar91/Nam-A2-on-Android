package org.nama2.android.rig

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.Block

/**
 * Modalità Live: i pedali grandi della pagina Rig e lo stato delle pagine. Si salva da sola a ogni modifica
 * ([save] riceve il JSON, [load] lo rilegge all'avvio). Le scene non sono più qui: dal 2/12 stanno nel preset
 * ([SceneSet]); le scene globali di prima (solo pedali accesi/spenti) non si leggono più.
 */
class LiveSetup(load: () -> String?, private val save: (String) -> Unit) {
    /** Blocchi mostrati come pedali grandi nella pagina Rig (sullo schermo stanno nell'ordine della catena). */
    val pedals = mutableStateListOf<Int>()
    /**
     * La pagina Scene è aperta: un Program Change non assegnato sceglie la scena del preset. I tasti appresi su una scena la
     * scelgono da qualunque pagina.
     */
    var scenePage by mutableStateOf(false)
    /** Schermo intero: la freccetta nasconde menu Editor/MIDI learn e barra in alto (Rig e Scene). */
    var fullScreen by mutableStateOf(false)
    /** MIDI learn acceso (Rig e Scene): lo legge anche la barra in alto, per assegnare un tasto all'accordatore. */
    var learn by mutableStateOf(false)
    /** MIDI learn: il prossimo tocco su pedale, scena o accordatore impara la pressione lunga del tasto (non salvato). */
    var learnHold by mutableStateOf(false)

    init { restore(load()) }

    private fun restore(text: String?) {
        pedals.clear()
        @Suppress("UNCHECKED_CAST")
        val m = text?.let { runCatching { MiniJson.parse(it) }.getOrNull() } as? Map<String, Any?>
        m?.list("pedals")?.mapNotNull { (it as? Number)?.toInt() }
            ?.filter { it in 0 until Block.COUNT && !Block.isNam(it) }?.distinct()?.let { pedals.addAll(it) }
        if (m == null) pedals.addAll(DEFAULT_PEDALS)
    }

    private fun persist() {
        save(MiniJson.write(mapOf("pedals" to pedals.toList())))
    }

    // ---- pedali (spostarli cambia l'ordine della catena, non questo elenco) ----
    fun removePedal(block: Int) { if (pedals.remove(block)) persist() }

    fun addPedal(block: Int) {
        if (block in pedals || Block.isNam(block)) return // i NAM stanno nelle tab degli ampli, non tra i pedali
        pedals.add(block); persist()
    }

    companion object {
        /** Pedali grandi di partenza: Overdrive, Delay e Reverb. */
        val DEFAULT_PEDALS = listOf(Block.DRIVE, Block.DELAY, Block.REVERB)

        /**
         * Blocchi nella catena dell'app appena installata (2/12, l'impostazione di partenza scelta dall'autore): Gate, Boost,
         * Comp, Drive, NAM 1, EQ, Chorus, Delay, Riverbero. Gli altri partono tolti e si rimettono dalla vista Setup.
         */
        val DEFAULT_PRESENT = setOf(
            Block.GATE, Block.BOOST, Block.COMP, Block.DRIVE, Block.NAM1, Block.EQ, Block.CHORUS, Block.DELAY, Block.REVERB,
        )
    }
}
