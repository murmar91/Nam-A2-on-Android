package org.nama2.android.rec

import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.playalong.BeatGrid
import org.nama2.android.playalong.GridSnap
import org.nama2.android.playalong.LoopControl
import org.nama2.android.playalong.LoopMath
import org.nama2.android.playalong.PREROLL_BAR
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.SavedLoop
import org.nama2.android.playalong.barSeconds
import kotlin.math.max
import kotlin.math.min

/**
 * Il loop A-B della sessione registrata (DECISIONI §7z38): stessi comandi del loop del Player (scheda Loop), ma su base e
 * take registrate. Aggancio ai battiti e pre-roll sono le stesse scelte del Player; i loop salvati stanno nella sessione.
 * Mentre si registra un giro il loop non si tocca.
 */
class SessionLoop(private val rc: RecordingController, private val pc: PlayerController) : LoopControl {
    private val ses: Session? get() = rc.session
    private val rate: Double get() = (ses?.rate ?: 48000).toDouble()
    private val total: Double get() = ses?.lengthSeconds ?: 0.0
    private val locked: Boolean get() = rc.recording

    override val hasContent: Boolean get() = ses?.isEmpty == false
    override val grid: BeatGrid? get() = rc.sessionGrid
    override val loopA: Double? get() = ses?.loopA?.takeIf { it >= 0 }?.let { it / rate }
    override val loopB: Double? get() = ses?.loopB?.takeIf { it >= 0 }?.let { it / rate }
    override val loopOn: Boolean get() = ses?.let { it.loopOn && it.hasLoop } ?: false
    override val snapDiv: Int get() = pc.snapDiv
    override val preroll: Int get() = pc.preroll
    override val savedLoops: List<SavedLoop> get() = ses?.loops ?: emptyList()

    /** [t] sulla linea più vicina della griglia della sessione, se lo snap è acceso (§7z44). */
    fun snapped(t: Double): Double {
        val g = grid
        return if (snapDiv > 0 && g != null) GridSnap.nearest(g, snapDiv, t) else t
    }

    /** La testina portata col dito sulle tracce: con lo snap si ferma sulle linee. */
    fun seekSnapped(t: Double) = rc.seek(snapped(t))

    /** − e + sulla sessione: con lo snap di linea in linea, altrimenti dei secondi scelti per il Player. */
    fun skip(direction: Int) {
        val g = grid
        if (snapDiv > 0 && g != null) {
            val tol = if (rc.playing) GridSnap.playingTolerance(g, snapDiv) else 0.0
            val p = rc.position
            rc.seek(if (direction < 0) GridSnap.previous(g, snapDiv, p, tol) else GridSnap.next(g, snapDiv, p, tol))
        } else rc.skip(direction * pc.skipStep.toDouble())
    }

    /**
     * A e B in ordine, dentro la sessione; acceso solo se il loop è valido. [follow] = se la testina è fuori dal loop (o
     * [jump]) torna ad A col pre-roll; [live] = mentre si trascina un marker (salvataggio rimandato).
     */
    private fun set(a: Double?, b: Double?, on: Boolean, jump: Boolean = false, follow: Boolean = false, live: Boolean = false) {
        if (locked) return
        var na = a?.coerceIn(0.0, total)
        var nb = b?.coerceIn(0.0, total)
        if (na != null && nb != null && nb < na) { val t = na; na = nb; nb = t }
        val valid = na != null && nb != null && LoopMath.valid(na, nb, total)
        rc.applySessionLoop(na, nb, on && valid, live)
        if (on && valid && (jump || (follow && (rc.position < na!! - prerollSeconds() - 0.05 || rc.position >= nb!!)))) goToA()
    }

    override fun markA() = set(snapped(rc.position), loopB, loopOn)
    override fun markB() = set(loopA, snapped(rc.position), loopA != null)

    /** Marker trascinati sulla timeline delle tracce. */
    fun setA(t: Double) = set(snapped(t), loopB, loopOn, live = true)
    fun setB(t: Double) = set(loopA, snapped(t), loopOn || loopA != null, live = true)
    override fun clearLoop() { if (!locked) rc.applySessionLoop(null, null, false) }

    override fun toggleLoop() {
        val a = loopA ?: return
        val b = loopB ?: return
        set(a, b, !loopOn, follow = true)
    }

    override fun loopBars(bars: Int) {
        val g = grid ?: return
        val (a, b) = LoopMath.bars(g, loopA ?: rc.position, bars)
        set(a.coerceAtLeast(0.0), b.coerceAtMost(total), true, follow = true)
    }

    override fun shiftLoop(dir: Int) {
        val a = loopA ?: return
        val b = loopB ?: return
        val (na, nb) = LoopMath.shift(grid, a, b, dir)
        if (LoopMath.valid(na, nb, total)) set(na, nb, loopOn, jump = true)
    }

    override fun nudgeA(dt: Double) { loopA?.let { set(it + dt, loopB, loopOn) } }
    override fun nudgeB(dt: Double) { loopB?.let { set(loopA, it + dt, loopOn) } }

    /** Secondi di pre-roll: quelli scelti, oppure una battuta al tempo della base (2 s se il tempo non c'è). */
    fun prerollSeconds(): Double =
        if (preroll == PREROLL_BAR) grid?.let { barSeconds(it.bpm, it.meter) }?.takeIf { it > 0 } ?: 2.0 else preroll.toDouble()

    override fun goToA() { loopA?.let { rc.seek(max(0.0, it - prerollSeconds())) } }
    override fun chooseSnapDiv(div: Int) = pc.chooseSnapDiv(div)
    override fun choosePreroll(s: Int) = pc.choosePreroll(s)

    override fun defaultLoopName(): String {
        val g = grid
        val a = loopA
        val b = loopB
        if (g != null && a != null && b != null) {
            val ia = g.onBeat(a)
            val ib = g.onBeat(b)
            if (ia != null && ib != null && g.isDownbeat(ia) && g.isDownbeat(ib)) return T.s(R.string.loop_bars_name, g.bar(ia), g.bar(ib) - 1)
        }
        return T.s(R.string.loop_n_name, savedLoops.size + 1)
    }

    override fun saveLoop(name: String) {
        val a = loopA ?: return
        val b = loopB ?: return
        if (savedLoops.size >= maxSavedLoops) return
        rc.setSessionLoops(savedLoops + SavedLoop(name.trim().ifEmpty { defaultLoopName() }, min(a, b), max(a, b)))
    }

    override fun recallLoop(i: Int) {
        val l = savedLoops.getOrNull(i) ?: return
        set(l.a, min(l.b, total), true, jump = true)
    }

    override fun renameLoop(i: Int, name: String) {
        val l = savedLoops.getOrNull(i) ?: return
        val n = name.trim().ifEmpty { return }
        rc.setSessionLoops(savedLoops.toMutableList().also { it[i] = SavedLoop(n, l.a, l.b) })
    }

    override fun overwriteLoop(i: Int) {
        val l = savedLoops.getOrNull(i) ?: return
        val a = loopA ?: return
        val b = loopB ?: return
        rc.setSessionLoops(savedLoops.toMutableList().also { it[i] = SavedLoop(l.name, min(a, b), max(a, b)) })
    }

    override fun deleteLoop(i: Int) {
        if (i !in savedLoops.indices) return
        rc.setSessionLoops(savedLoops.toMutableList().also { it.removeAt(i) })
    }
}
