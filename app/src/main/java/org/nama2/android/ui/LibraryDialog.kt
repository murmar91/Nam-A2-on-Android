package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.tone.LibCategory
import org.nama2.android.tone.LibItem
import org.nama2.android.tone.LibNames

/** Una riga dell'elenco: cartella (con i suoi file) o file. */
internal sealed class LibRow {
    abstract val key: String
    class Folder(val name: String, val title: String, val members: List<LibItem>, val open: Boolean, val legacy: Boolean) : LibRow() {
        override val key get() = "d:$name:$legacy"
    }
    class File(val item: LibItem, val label: String, val indent: Boolean) : LibRow() {
        override val key get() = "f:" + item.file.path
    }
}

/** Il file in uso nello slot. I pedali IR e NAM parametrico hanno slot loro, con numeri che si ripetono: decide [ir]. */
internal fun libraryInUse(host: PlayerHost, slot: Int, ir: Boolean): String? = if (ir) when (slot) {
    org.nama2.android.IR_FX_SLOT -> host.irFx.irName
    org.nama2.android.IR_FX2_SLOT -> host.irFx2.irName
    else -> host.slots[slot].irName
} else when (slot) {
    org.nama2.android.PNAM_FX_SLOT -> host.pnamFx.fileName
    org.nama2.android.PNAM_FX2_SLOT -> host.pnamFx2.fileName
    else -> host.slots[slot].fileName
}

/** false = una IR che non si può caricare: va subito dopo un modello, e nello slot non c'è. */
internal fun libraryReady(host: PlayerHost, slot: Int, ir: Boolean): Boolean =
    !ir || slot !in 0..1 || host.slots[slot].fileName != null

/** Su che cosa si carica il file toccato: NAM 1, NAM 2 o il pedale IR. */
internal fun libraryHint(slot: Int, ir: Boolean): String = when {
    slot in 0..1 -> T.s(R.string.library_tap_to_load, slot + 1)
    ir -> T.s(R.string.library_tap_to_load_pedal)
    else -> ""
}

/** I filtri per strumento, nell'ordine dei chip: null = tutti, [NO_CATEGORY] = senza indicazione. */
internal fun libraryFilters(): List<Pair<Any?, String>> = listOf(
    null to T.s(R.string.cat_all), LibCategory.GUITAR to T.s(R.string.cat_guitar), LibCategory.BASS to T.s(R.string.cat_bass),
    LibCategory.OTHER to T.s(R.string.cat_other), LibCategory.PEDAL to T.s(R.string.cat_pedal), LibCategory.MATTFIG to T.s(R.string.cat_mattfig),
    NO_CATEGORY to T.s(R.string.cat_none),
)

/** Righe da mostrare: cartelle (aperte se si cerca o se scelte) e file sciolti, nell'ordine di recente uso. */
internal fun libraryRows(items: List<LibItem>, filter: Any?, query: String, expanded: Set<String>): List<LibRow> {
    val searching = query.isNotBlank()
    fun matchesCat(cats: Set<LibCategory>) = when (filter) {
        null -> true
        NO_CATEGORY -> cats.isEmpty()
        else -> filter in cats
    }
    val out = ArrayList<LibRow>()
    val seen = HashSet<String>()
    for (item in items) {
        val g = item.group
        if (g == null) {
            if (matchesCat(item.categories) && LibNames.matches(query, LibNames.clean(item.name), item.name))
                out += LibRow.File(item, LibNames.clean(item.name), indent = false)
        } else if (seen.add("$g:${item.legacy}")) {
            val members = items.filter { it.group == g && it.legacy == item.legacy }
            val title = LibNames.folderTitle(g)
            val short = LibNames.shortNames(members.map { it.name })
            val folderHit = LibNames.matches(query, title, g)
            val fileHits = members.indices.filter { LibNames.matches(query, short[it], members[it].name) }
            val catOk = matchesCat(members.flatMap { it.categories }.toSet())
            if (!catOk || !(folderHit || fileHits.isNotEmpty())) continue
            val open = searching || g in expanded
            out += LibRow.Folder(g, title, members, open, item.legacy)
            if (open) {
                val shown = if (folderHit) members.indices.toList() else fileHits
                for (i in shown) out += LibRow.File(members[i], short[i], indent = true)
            }
        }
    }
    return out
}

/**
 * Libreria dei modelli ([ir] = false) o delle IR salvati nella memoria dell'app, a tutto schermo: ricerca, filtro per
 * strumento, cartelle (profili con più file) con i nomi ripuliti. Tocco = carica sullo [slot]; ✕ (due tocchi) = elimina.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryDialog(host: PlayerHost, slot: Int, ir: Boolean, onDismiss: () -> Unit) {
    if (LocalWide.current != null) {
        // in orizzontale: la stessa pagina dell'Amp, a tutto schermo (§7z56)
        WideLibraryDialog(host, slot, ir, onDismiss)
        return
    }
    val t = LocalNeu.current
    var items by remember { mutableStateOf(host.libraryItems(ir)) }
    var confirmDelete by remember { mutableStateOf<LibItem?>(null) }
    var confirmDeleteFolder by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    // filtro per strumento: null = tutti; NO_CATEGORY = senza indicazione
    var filter by remember { mutableStateOf<Any?>(null) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<List<LibItem>?>(null) }
    var renaming by remember { mutableStateOf<LibRow.Folder?>(null) }
    // (l'host di un secondo esemplare dello split riceve gli stessi slot del primo e li gira al suo esemplare)
    val hasModel = libraryReady(host, slot, ir)
    val inUse = libraryInUse(host, slot, ir)
    val rows = remember(items, filter, query, expanded) { libraryRows(items, filter, query, expanded) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(t.bg).systemBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    NeuPageTitle(if (ir) T.s(R.string.library_irs_title) else T.s(R.string.library_models_title), size = 34)
                    val hint = libraryHint(slot, ir)
                    if (hint.isNotEmpty()) NeuText(hint, size = 12, alpha = 0.7f, maxLines = 2)
                }
                SmallButton("✕", T.s(R.string.close)) { onDismiss() }
            }
            if (items.isEmpty()) NeuText(T.s(R.string.library_empty), size = 14, alpha = 0.8f)
            else {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(60) }, singleLine = true,
                    placeholder = { Text(T.s(R.string.library_search)) }, modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    libraryFilters().forEach { (key, label) -> NeuChip(label, filter == key, { filter = key }) }
                }
                if (rows.isEmpty()) NeuText(T.s(R.string.library_no_results), size = 13, alpha = 0.7f)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                lazyItems(rows, key = { it.key }) { row ->
                    when (row) {
                        is LibRow.File -> ItemRow(
                            host, slot, ir, hasModel, row.item, row.label, row.indent, confirmDelete == row.item,
                            inUse != null && row.item.name == inUse, { confirmDelete = it }, { items = host.libraryItems(ir) }, onDismiss,
                        ) { editing = listOf(row.item) }
                        is LibRow.Folder -> {
                            val g = row.name
                            Row(
                                Modifier.fillMaxWidth().background(t.surfaceVar, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LibThumb(row.members.firstNotNullOfOrNull { it.image })
                                Column(
                                    Modifier.weight(1f)
                                        .clickable(role = Role.Button) { expanded = if (g in expanded) expanded - g else expanded + g }
                                        .padding(vertical = 8.dp),
                                ) {
                                    NeuText((if (row.open) "▾ " else "▸ ") + row.title, size = 15, weight = FontWeight.SemiBold, maxLines = 3)
                                    // la riga sotto il nome ha sempre lo spazio della sua versione più lunga («in uso» e «tocca di
                                    // nuovo per eliminare» compresi): caricando un file o toccando la ✕ l'elenco non si sposta
                                    val count = T.s(R.string.library_count_0, row.members.size) + categoryText(row.members.flatMap { it.categories }.toSet())
                                    val inUseHere = inUse != null && row.members.any { it.name == inUse }
                                    val confirming = confirmDeleteFolder == g
                                    NeuText(
                                        if (confirming) T.s(R.string.library_tap_again_delete_folder)
                                        else count + if (inUseHere) " · " + T.s(R.string.library_in_use) else "",
                                        size = 12, alpha = if (confirming) 1f else 0.65f, color = if (confirming) ClipRed else t.ink, maxLines = 2,
                                        reserve = listOf(count + " · " + T.s(R.string.library_in_use), T.s(R.string.library_tap_again_delete_folder)),
                                        reserveAlign = Alignment.TopStart,
                                    )
                                }
                                if (!row.legacy) SmallButton("✎", T.s(R.string.library_rename), size = 34.dp) { renaming = row }
                                SmallButton("🏷", T.s(R.string.category), size = 34.dp) { editing = row.members }
                                SmallButton("✕", T.s(R.string.delete), size = 34.dp) {
                                    if (confirmDeleteFolder == g) {
                                        host.deleteGroupFromLibrary(row.members); items = host.libraryItems(ir); confirmDeleteFolder = null
                                    } else confirmDeleteFolder = g
                                }
                            }
                        }
                    }
                }
            }
            if (ir && !hasModel) NeuText(T.s(R.string.ir_goes_right_after_model), size = 12, alpha = 0.65f)
        }
    }
    editing?.let { list ->
        CategoryEditor(
            list,
            onSave = { cats -> host.setLibraryCategories(list, cats); items = host.libraryItems(ir); editing = null },
            onCancel = { editing = null },
        )
    }
    renaming?.let { f ->
        var text by remember(f) { mutableStateOf(f.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { DialogTitle(T.s(R.string.library_rename_title)) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    if (host.renameLibraryGroup(ir, f.name, text.trim())) { items = host.libraryItems(ir); expanded = emptySet() }
                    else host.message = T.s(R.string.library_rename_failed)
                    renaming = null
                }) { Text(T.s(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(T.s(R.string.cancel)) } },
        )
    }
}

/** Una riga della libreria: tocco = carica sullo slot, ✕ (due tocchi) = elimina. [indent] per i file dentro una cartella. */
@Composable
private fun ItemRow(
    host: PlayerHost, slot: Int, ir: Boolean, hasModel: Boolean, item: LibItem, label: String, indent: Boolean, confirming: Boolean,
    current: Boolean, setConfirm: (LibItem?) -> Unit, refresh: () -> Unit, onDismiss: () -> Unit, onCategory: () -> Unit,
) {
    val t = LocalNeu.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 18.dp else 0.dp)
            .background(t.surfaceVar, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // nei profili con più file l'immagine sta sulla cartella: qui solo quella del file sciolto
        if (item.group == null) LibThumb(item.image)
        Column(
            Modifier
                .weight(1f)
                .clickable(enabled = !ir || hasModel, role = Role.Button, onClickLabel = T.s(R.string.load)) {
                    host.loadFromLibrary(slot, ir, item) // la Libreria resta aperta: si sfogliano i suoni; si esce con Indietro
                }
                .padding(vertical = 8.dp),
        ) {
            val dim = if (!ir || hasModel) 1f else 0.5f
            // il pallino del file in uso ha sempre il suo posto: caricando un file il nome non si sposta e non va a capo
            Row(verticalAlignment = Alignment.Top) {
                NeuText("●", Modifier.clearAndSetSemantics { }, size = 14, weight = FontWeight.Medium, maxLines = 1, alpha = if (current) dim else 0f)
                NeuText(label, Modifier.padding(start = 4.dp), size = 14, weight = FontWeight.Medium, maxLines = 3, alpha = dim)
            }
            fun sub(inUse: Boolean) = listOfNotNull(
                if (inUse) T.s(R.string.library_in_use) else null,
                categoryText(item.categories).removePrefix(" · ").ifEmpty { null },
                if (item.legacy) T.s(R.string.library_from_older_version) else null,
            ).joinToString(" · ")
            // riga sotto il nome sempre presente, con lo spazio della sua versione più lunga: «in uso» e «tocca di nuovo per
            // eliminare» (che prende il suo posto) non allungano la riga e la ✕ da toccare la seconda volta resta dov'era
            NeuText(
                if (confirming) T.s(R.string.library_tap_again_delete) else sub(current),
                size = 11, alpha = if (confirming) 1f else 0.6f, color = if (confirming) ClipRed else t.ink, maxLines = 2,
                reserve = listOf(sub(true), T.s(R.string.library_tap_again_delete)), reserveAlign = Alignment.TopStart,
            )
        }
        SmallButton("🏷", T.s(R.string.category), size = 34.dp) { onCategory() }
        SmallButton("✕", T.s(R.string.delete), size = 34.dp) {
            if (confirming) { host.deleteFromLibrary(item); refresh(); setConfirm(null) } else setConfirm(item)
        }
    }
}

/** Miniatura del profilo (scaricata da TONE3000 insieme al modello); [empty] (di norma niente) se il file non ne ha. */
@Composable
internal fun LibThumb(file: java.io.File?, size: Dp = 46.dp, empty: @Composable () -> Unit = {}) {
    if (file == null) {
        empty()
        return
    }
    val bmp by produceState<android.graphics.Bitmap?>(null, file.path, file.lastModified()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { android.graphics.BitmapFactory.decodeFile(file.path) }.getOrNull()
        }
    }
    bmp?.let {
        Image(it.asImageBitmap(), null, Modifier.size(size).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
    } ?: empty()
}

internal val NO_CATEGORY = Any()

private fun categoryName(c: LibCategory): String = when (c) {
    LibCategory.GUITAR -> T.s(R.string.cat_guitar)
    LibCategory.BASS -> T.s(R.string.cat_bass)
    LibCategory.OTHER -> T.s(R.string.cat_other)
    LibCategory.PEDAL -> T.s(R.string.cat_pedal)
    LibCategory.MATTFIG -> T.s(R.string.cat_mattfig)
}

internal fun categoryText(cats: Set<LibCategory>): String =
    if (cats.isEmpty()) "" else " · " + LibCategory.entries.filter { it in cats }.joinToString(" / ") { categoryName(it) }

/** Scelta manuale delle categorie (per correggere o aggiungere dove il sito non indica nulla). Nessuna spunta = senza categoria. */
@Composable
internal fun CategoryEditor(items: List<LibItem>, onSave: (Set<LibCategory>) -> Unit, onCancel: () -> Unit) {
    // partenza: le categorie comuni a tutti i file scelti
    var chosen by remember(items) { mutableStateOf(items.map { it.categories }.reduceOrNull { a, b -> a intersect b } ?: emptySet()) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { DialogTitle(T.s(R.string.category_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LibCategory.entries.forEach { c ->
                    val on = c in chosen
                    NeuButton((if (on) "☑ " else "☐ ") + categoryName(c), { chosen = if (on) chosen - c else chosen + c })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(chosen) }) { Text(T.s(R.string.save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(T.s(R.string.cancel)) } },
    )
}
