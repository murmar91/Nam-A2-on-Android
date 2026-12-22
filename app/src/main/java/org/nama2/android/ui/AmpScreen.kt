package org.nama2.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.nama2.android.Param
import org.nama2.android.tone.ModelDownload
import org.nama2.android.Specs
import org.nama2.android.R
import org.nama2.android.T

/** Pagina Modello NAM: scelta slot, file, Lite/Full, manopole Drive e Volume. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AmpScreen(
    host: PlayerHost,
    slot: Int,
    onSlot: (Int) -> Unit,
    landscape: Boolean,
    modifier: Modifier = Modifier,
) {
    val t = LocalNeu.current
    val s = host.slots[slot]
    val onId = if (slot == 0) Param.AMP1_ON else Param.AMP2_ON
    val on = host.params[onId] > 0.5f

    val slotChips: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuChip("NAM 1", slot == 0, { onSlot(0) })
            NeuChip("NAM 2", slot == 1, { onSlot(1) })
        }
    }

    var libraryFor by remember { mutableStateOf<Boolean?>(null) } // null = chiusa, false = modelli, true = IR
    libraryFor?.let { ir -> LibraryDialog(host, slot, ir) { libraryFor = null } }

    val modelCard: @Composable () -> Unit = {
        NeuPanel(Modifier.fillMaxWidth(), radius = 22.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavIcon(NavKind.AMP, color = t.primary)
                    NeuCardTitle(T.s(R.string.nam_model_0, slot + 1), Modifier.weight(1f), maxLines = 1)
                    NeuLabel(
                        if (on) T.s(R.string.on) else T.s(R.string.off), alpha = 0.7f, textAlign = TextAlign.End,
                        reserve = listOf(T.s(R.string.on), T.s(R.string.off)),
                    )
                    NeuSwitch(on, { host.setParam(onId, if (it) 1f else 0f) })
                }
                NeuText(s.fileName ?: T.s(R.string.no_model_loaded), size = 16, weight = FontWeight.SemiBold, maxLines = 2)
                if (s.info.isNotEmpty()) NeuText(s.info, size = 12, alpha = 0.65f)
                // riga 1: carica e TONE3000; riga 2: libreria e rimuovi
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeuButton(
                        if (s.loading) T.s(R.string.loading) else T.s(R.string.load_nam), { host.pickModel(slot) }, enabled = !s.loading, primary = true,
                        reserve = listOf(T.s(R.string.loading), T.s(R.string.load_nam)),
                    )
                    NeuButton("TONE3000", { host.tone3000Url = ModelDownload.NAM_URL; host.tone3000Slot = slot }, enabled = !s.loading)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeuButton(T.s(R.string.library), { libraryFor = false }, enabled = !s.loading)
                    if (s.fileName != null) NeuButton(T.s(R.string.remove), { host.clearSlot(slot) })
                }
                irSection(host, slot, s) { libraryFor = true }
                if (s.slimmable) {
                    NeuSubTitle(if (s.pnam != null) T.s(R.string.pnam_size) else T.s(R.string.a2_size))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeuChip("A2-Lite", !s.full, { host.setSlotSize(slot, false) })
                        NeuChip("A2-Full", s.full, { host.setSlotSize(slot, true) })
                    }
                    NeuText(
                        if (s.full) T.s(R.string.maximum_fidelity_more_cpu) else T.s(R.string.low_cpu_latency), size = 12, alpha = 0.65f,
                        reserve = listOf(T.s(R.string.maximum_fidelity_more_cpu), T.s(R.string.low_cpu_latency)), reserveAlign = Alignment.TopStart,
                    )
                }
            }
        }
    }

    val knobs: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // NAM parametrico: le manopole della cattura (tutte insieme), poi ingresso e uscita
            s.pnam?.let { PnamControls(host, it, slot, on, landscape) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ParamKnob(host, Specs.ampIn(slot), size = 104.dp, enabled = on)
                ParamKnob(host, Specs.ampOut(slot), size = 104.dp, enabled = on)
            }
        }
    }

    val normalize: @Composable () -> Unit = {
        NeuSwitchRow(
            T.s(R.string.normalize_model_volume),
            host.params[Param.AMP_NORMALIZE] > 0.5f,
            { host.setParam(Param.AMP_NORMALIZE, if (it) 1f else 0f) },
            Modifier.padding(horizontal = 6.dp),
            caption = T.s(R.string.aligns_loudness_nam_files_18),
        )
    }

    if (landscape) {
        Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { slotChips(); modelCard(); normalize(); if (!host.topology.split) NamLinkPanel(host) }
            Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) { knobs() }
        }
    } else {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            slotChips(); modelCard(); knobs(); normalize(); if (!host.topology.split) NamLinkPanel(host)
        }
    }
}

/** IR (cabinet o altro) subito dopo il modello: file .wav mono o stereo (stereo → mono), qualsiasi frequenza. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun irSection(host: PlayerHost, slot: Int, s: org.nama2.android.SlotState, openLibrary: () -> Unit) {
    val irOnId = if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON
    val irOn = host.params[irOnId] > 0.5f
    val ctx = LocalContext.current
    // la IR filtra l'uscita del modello: senza modello lo slot non suona e la IR non fa nulla
    val hasModel = s.fileName != null
    NeuSubTitle(T.s(R.string.ir_cabinet))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NeuButton(
            if (s.irLoading) T.s(R.string.loading) else T.s(R.string.load_ir_wav), { host.pickIr(slot) }, enabled = !s.irLoading && hasModel,
            reserve = listOf(T.s(R.string.loading), T.s(R.string.load_ir_wav)),
        )
        NeuButton("TONE3000", { host.tone3000Url = ModelDownload.IR_URL; host.tone3000Slot = slot }, enabled = !s.irLoading && hasModel)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NeuButton(T.s(R.string.ir_library), openLibrary, enabled = !s.irLoading)
        if (s.irName != null) NeuButton(T.s(R.string.remove_ir), { host.clearIr(slot) })
    }
    if (!hasModel) {
        NeuText(T.s(R.string.ir_goes_right_after_model), size = 12, alpha = 0.65f)
    }
    if (s.irName != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuText(s.irName ?: "", size = 14, weight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.weight(1f))
            NeuLabel(
                if (irOn) T.s(R.string.on_2) else T.s(R.string.off_2), alpha = 0.7f, textAlign = TextAlign.End,
                reserve = listOf(T.s(R.string.on_2), T.s(R.string.off_2)),
            )
            NeuSwitch(irOn, {
                host.setParam(irOnId, if (it) 1f else 0f)
                if (it && s.hasCab) android.widget.Toast.makeText(ctx, T.s(R.string.cab_included_ir_on), android.widget.Toast.LENGTH_SHORT).show()
            })
        }
        if (s.irInfo.isNotEmpty()) NeuText(s.irInfo, size = 12, alpha = 0.65f)
        IrLengthChoice(host, slot)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ParamKnob(host, Specs.irLevel(slot), size = 88.dp, enabled = irOn) }
    }
}

/** Lunghezza della IR [irSlot] (0, 1 = dopo i modelli; IR_FX_SLOT = pedale IR): Nat. · 8192 · 4096 · 2048 · 1024. */
@Composable
fun IrLengthChoice(host: PlayerHost, irSlot: Int) {
    val id = Param.irLen(irSlot)
    val options = listOf(T.s(R.string.ir_len_natural)) + Param.IR_LEN_SAMPLES.map { it.toString() }
    NeuMiniChoice(options, Math.round(host.params[id]).coerceIn(0, options.size - 1), { host.setParam(id, it.toFloat()) })
}
