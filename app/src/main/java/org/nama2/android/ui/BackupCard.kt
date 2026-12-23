package org.nama2.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T

/** Backup completo: esporta un file zip (impostazioni, preset, modelli e IR) o lo ripristina. */
@Composable
fun BackupCard(host: PlayerHost) {
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuCardTitle(T.s(R.string.backup_title))
            NeuText(T.s(R.string.backup_hint), size = 12, alpha = 0.7f)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuButton(T.s(R.string.backup_export), { host.exportBackup() }, enabled = !host.backupBusy)
                NeuButton(T.s(R.string.backup_restore), { host.importBackup() }, enabled = !host.backupBusy)
            }
        }
    }
    BackupDialogs(host)
}

/** Le domande del ripristino: unire o sostituire, e alla fine riaprire l'app. */
@Composable
internal fun BackupDialogs(host: PlayerHost) {
    if (host.backupAsk) {
        AlertDialog(
            onDismissRequest = { host.backupAsk = false },
            title = { DialogTitle(T.s(R.string.backup_ask_title)) },
            text = { Text(T.s(R.string.backup_ask_text)) },
            confirmButton = { TextButton(onClick = { host.restoreBackup(replace = false) }) { Text(T.s(R.string.backup_merge)) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { host.backupAsk = false }) { Text(T.s(R.string.cancel)) }
                    TextButton(onClick = { host.restoreBackup(replace = true) }) { Text(T.s(R.string.backup_replace)) }
                }
            },
        )
    }
    if (host.backupDone) {
        // niente «annulla»: i dati sono già sul disco e l'app in memoria è vecchia, va chiusa
        AlertDialog(
            onDismissRequest = { host.closeAfterBackup() },
            title = { DialogTitle(T.s(R.string.backup_done_title)) },
            text = { Text(T.s(R.string.backup_done_text)) },
            confirmButton = { TextButton(onClick = { host.closeAfterBackup() }) { Text(T.s(R.string.backup_close)) } },
        )
    }
}
