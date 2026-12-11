package org.nama2.android.ui

import org.nama2.android.Block
import org.nama2.android.IR_FX2_SLOT
import org.nama2.android.IR_FX_SLOT
import org.nama2.android.PNAM_FX2_SLOT
import org.nama2.android.PNAM_FX_SLOT
import org.nama2.android.Param
import org.nama2.android.SlotState
import org.nama2.android.Stat
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind

/**
 * Split (DECISIONI 7z31): l'host visto dal secondo esemplare di un effetto. Le pagine e i riquadri degli effetti leggono e
 * scrivono i parametri del primo esemplare (Param.DELAY_TIME_MS…): qui diventano quelli del secondo ([Param.fx2]). Tap, preset
 * e acceso/spento vanno all'esemplare giusto; tutto il resto passa all'host vero.
 */
class InstanceHost(val base: PlayerHost, val inst: Int) : PlayerHost by base {
    private fun map(id: Int): Int = if (inst != 0) Param.fx2(id).let { if (it >= 0) it else id } else id

    override val params: List<Float>
        get() {
            val p = base.params // letto qui: la composizione si aggiorna quando cambia
            return object : AbstractList<Float>() {
                override val size: Int get() = p.size
                override fun get(index: Int): Float = p[map(index)]
            }
        }

    override fun setParam(id: Int, value: Float) = base.setParam(map(id), value)

    override fun toggleBlock(block: Int) = base.toggleBlock(blockOf(block))

    override fun tapTempo() = base.tapTempoAt(inst)

    override fun applyTempo() = base.applyTempoAt(inst)

    override fun savePreset(kind: PresetKind, name: String, block: Int, replaceId: String?) =
        base.savePresetAt(inst, kind, name, block, replaceId)

    override fun loadPreset(p: Preset) = base.loadPresetAt(inst, p)

    // IR libera e pedale NAM: le pagine usano gli slot del primo esemplare, qui diventano quelli del secondo
    private fun irSlot(slot: Int) = if (inst != 0 && slot == IR_FX_SLOT) IR_FX2_SLOT else slot
    private fun modelSlot(slot: Int) = if (inst != 0 && slot == PNAM_FX_SLOT) PNAM_FX2_SLOT else slot

    override val irFx: SlotState get() = if (inst != 0) base.irFx2 else base.irFx
    override val pnamFx: SlotState get() = if (inst != 0) base.pnamFx2 else base.pnamFx
    override fun pickIr(slot: Int) = base.pickIr(irSlot(slot))
    override fun clearIr(slot: Int) = base.clearIr(irSlot(slot))
    override fun pickModel(slot: Int) = base.pickModel(modelSlot(slot))
    override fun clearSlot(slot: Int) = base.clearSlot(modelSlot(slot))
    override fun setSlotSize(slot: Int, full: Boolean) = base.setSlotSize(modelSlot(slot), full)
    override fun loadFromLibrary(slot: Int, ir: Boolean, item: org.nama2.android.tone.LibItem) =
        base.loadFromLibrary(if (ir) irSlot(slot) else modelSlot(slot), ir, item)
    override fun importModel(slot: Int, fileName: String, bytes: ByteArray, categories: Set<org.nama2.android.tone.LibCategory>, image: ByteArray?) =
        base.importModel(modelSlot(slot), fileName, bytes, categories, image)
    override fun importIr(slot: Int, fileName: String, bytes: ByteArray, categories: Set<org.nama2.android.tone.LibCategory>, image: ByteArray?) =
        base.importIr(irSlot(slot), fileName, bytes, categories, image)
    // FREEZE del Pad e hold del Delay: quelli di questo esemplare, con il loro stato nelle statistiche
    override fun padPress() = base.padPressAt(inst)
    override fun padRelease() = base.padReleaseAt(inst)
    override fun padClear() = base.padClearAt(inst)
    override fun padUndo() = base.padUndoAt(inst)
    override val delayHold: Boolean get() = if (inst != 0) base.delayHold2 else base.delayHold
    override val delayHoldPending: Boolean get() = if (inst != 0) false else base.delayHoldPending
    override fun delayHoldPress() = base.delayHoldPressAt(inst)
    override fun delayHoldRelease() = base.delayHoldReleaseAt(inst)
    override val stats: FloatArray
        get() {
            val s = base.stats
            if (inst == 0 || s.size < Stat.COUNT) return s
            return s.copyOf().also { c ->
                c[Stat.PAD_LAYERS] = s[Stat.PAD_LAYERS2]
                c[Stat.PAD_FLAGS] = s[Stat.PAD_FLAGS2]
                c[Stat.DELAY_HOLD] = s[Stat.DELAY_HOLD2]
            }
        }

    override var tone3000Slot: Int
        get() = base.tone3000Slot
        set(v) { base.tone3000Slot = modelSlot(v) }

    /** Il blocco di questo esemplare per l'effetto [kind] (blocco del primo esemplare). */
    fun blockOf(kind: Int): Int = if (inst != 0) Block.secondOf(kind).takeIf { it >= 0 } ?: kind else kind
}

/** Esemplare a cui l'host dà voce: 1 per il secondo esemplare di un effetto ([InstanceHost]), altrimenti 0. */
val PlayerHost.inst: Int get() = (this as? InstanceHost)?.inst ?: 0
