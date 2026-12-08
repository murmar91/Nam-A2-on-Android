package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.nama2.android.R
import org.nama2.android.T

/** Cosa contiene ciascun tipo di preset (testo d'aiuto nel dialogo). */
private fun presetHelp(kind: PresetKind, block: Int): String = when (kind) {
    PresetKind.GLOBAL -> T.s(R.string.everything_pedalboard_order_loaded_nam) +
        T.s(R.string.number_midi_program_change_pc)
    PresetKind.EFFECT -> T.s(R.string.only_settings_0_doesnt_turn, Blocks.def(block).name)
}

/**
 * Gestione preset: elenco (tocco = carica), rinomina, elimina, ordine (globali), salva nuovo o
 * sovrascrivi. Stesso dialogo per preset globali e del singolo effetto.
 */
@Composable
fun PresetDialog(host: PlayerHost, kind: PresetKind, block: Int = -1, onDismiss: () -> Unit) {
    val t = LocalNeu.current
    val list = host.presets(kind, block)
    val activeId = when (kind) { PresetKind.GLOBAL -> host.activeGlobalId; else -> null }
    var name by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Preset?>(null) }
    var confirmDelete by remember { mutableStateOf<Preset?>(null) }

    val title = when (kind) {
        PresetKind.EFFECT -> T.s(R.string.presets_0, Blocks.def(block).name)
        else -> kind.label
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // «tocca di nuovo per eliminare» prende il posto della spiegazione (il preset da eliminare diventa rosso): le
                // righe non crescono e la ✕ da toccare la seconda volta resta dov'era
                val help = presetHelp(kind, block)
                NeuText(
                    if (confirmDelete != null) T.s(R.string.tap_again_delete) else help, size = 12,
                    alpha = if (confirmDelete != null) 1f else 0.7f, color = if (confirmDelete != null) ClipRed else t.ink,
                    reserve = listOf(help, T.s(R.string.tap_again_delete)), reserveAlign = Alignment.TopStart,
                )
                if (list.isEmpty()) NeuText(T.s(R.string.no_presets_saved), size = 14, alpha = 0.8f)
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    list.forEachIndexed { i, p ->
                        val active = p.id == activeId
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(if (active) t.primarySoft else t.surfaceVar, RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (kind == PresetKind.GLOBAL) NeuText("${i + 1}", Modifier.width(22.dp), size = 13, alpha = 0.6f, maxLines = 1)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable(role = Role.Button, onClickLabel = T.s(R.string.load)) { host.loadPreset(p); if (kind == PresetKind.EFFECT) onDismiss() }
                                    .padding(vertical = 8.dp),
                            ) {
                                NeuText(
                                    p.name, size = 14, weight = if (active) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                                    color = if (confirmDelete == p) ClipRed else if (active) t.primary else t.ink,
                                )
                            }
                            if (kind == PresetKind.GLOBAL) {
                                SmallButton("↑", T.s(R.string.move_up), enabled = i > 0, size = 32.dp) { host.movePreset(p, -1) }
                                SmallButton("↓", T.s(R.string.move_down), enabled = i < list.lastIndex, size = 32.dp) { host.movePreset(p, 1) }
                            }
                            SmallButton("✎", T.s(R.string.rename), size = 32.dp) { renaming = p; name = p.name }
                            SmallButton("✕", T.s(R.string.delete), size = 32.dp) {
                                if (confirmDelete == p) { host.deletePreset(p); confirmDelete = null } else confirmDelete = p
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text(if (renaming != null) T.s(R.string.new_name) else T.s(R.string.new_preset_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val r = renaming
                    if (r != null) {
                        NeuButton(T.s(R.string.rename), { host.renamePreset(r, name); renaming = null; name = "" }, enabled = name.isNotBlank(), primary = true)
                        NeuButton(T.s(R.string.cancel), { renaming = null; name = "" })
                    } else {
                        NeuButton(T.s(R.string.save_new), { host.savePreset(kind, name, block); name = "" }, enabled = name.isNotBlank(), primary = true)
                        val active = list.firstOrNull { it.id == activeId }
                        if (active != null) NeuButton(T.s(R.string.update_active), { host.savePreset(kind, active.name, block, replaceId = active.id) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.close)) } },
    )
}
