package org.nama2.android.playalong

/**
 * Il loop A-B visto dalla scheda Loop (DECISIONI §7z38): lo stesso pannello comanda il loop del brano nel Player e quello
 * della sessione registrata. Tempi in secondi (del brano o della sessione).
 */
interface LoopControl {
    /** C'è qualcosa da mettere in loop (un brano aperto, una sessione con tracce). */
    val hasContent: Boolean
    val grid: BeatGrid?
    val loopA: Double?
    val loopB: Double?
    val loopOn: Boolean
    /** Snap alla griglia (§7z44): 0 = spento, altrimenti 1, 2, 4, 8, 16 (1/1 = la battuta). */
    val snapDiv: Int
    val preroll: Int
    val savedLoops: List<SavedLoop>
    val maxSavedLoops: Int get() = SongPrefs.MAX_LOOPS

    fun markA()
    fun markB()
    fun clearLoop()
    fun toggleLoop()
    fun loopBars(bars: Int)
    fun shiftLoop(dir: Int)
    fun nudgeA(dt: Double)
    fun nudgeB(dt: Double)
    fun goToA()
    fun chooseSnapDiv(div: Int)
    fun choosePreroll(s: Int)
    fun defaultLoopName(): String
    fun saveLoop(name: String)
    fun recallLoop(i: Int)
    fun renameLoop(i: Int, name: String)
    fun overwriteLoop(i: Int)
    fun deleteLoop(i: Int)
}

/** Il loop del brano nel Player. */
class PlayerLoop(private val pc: PlayerController) : LoopControl {
    override val hasContent: Boolean get() = pc.fileName != null
    override val grid: BeatGrid? get() = pc.grid
    override val loopA: Double? get() = pc.loopA
    override val loopB: Double? get() = pc.loopB
    override val loopOn: Boolean get() = pc.loopOn
    override val snapDiv: Int get() = pc.snapDiv
    override val preroll: Int get() = pc.preroll
    override val savedLoops: List<SavedLoop> get() = pc.song.loops
    override fun markA() = pc.markA()
    override fun markB() = pc.markB()
    override fun clearLoop() = pc.clearLoop()
    override fun toggleLoop() = pc.toggleLoop()
    override fun loopBars(bars: Int) = pc.loopBars(bars)
    override fun shiftLoop(dir: Int) = pc.shiftLoop(dir)
    override fun nudgeA(dt: Double) = pc.nudgeA(dt)
    override fun nudgeB(dt: Double) = pc.nudgeB(dt)
    override fun goToA() = pc.goToA()
    override fun chooseSnapDiv(div: Int) = pc.chooseSnapDiv(div)
    override fun choosePreroll(s: Int) = pc.choosePreroll(s)
    override fun defaultLoopName(): String = pc.defaultLoopName()
    override fun saveLoop(name: String) = pc.saveLoop(name)
    override fun recallLoop(i: Int) = pc.recallLoop(i)
    override fun renameLoop(i: Int, name: String) = pc.renameLoop(i, name)
    override fun overwriteLoop(i: Int) = pc.overwriteLoop(i)
    override fun deleteLoop(i: Int) = pc.deleteLoop(i)
}
