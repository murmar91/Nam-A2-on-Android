package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.rig.Scene
import org.nama2.android.rig.SceneSet

/** Colori delle scene (uno diverso per ognuna, poi si ricomincia): pagina Scene, striscia delle scene, dialogo. */
internal val sceneColors = listOf(
    Color(0xFFE5484D), Color(0xFFF08C3A), Color(0xFFE8C547), Color(0xFF4CAF6E),
    Color(0xFF3BB3B0), Color(0xFF4C7DE0), Color(0xFF9068D8), Color(0xFFD85A9A),
)

internal fun sceneColor(s: Scene): Color = sceneColors[s.color % sceneColors.size]

/** Inchiostro leggibile sul colore di una scena. */
internal fun sceneInk(c: Color): Color = if (c.luminance() > 0.35f) Color(0xFF15110A) else Color.White

/** Il nome della scena, altrimenti «Scena N». */
internal fun sceneTitle(s: Scene, index: Int): String = s.name ?: T.s(R.string.scene_0, index + 1)

/**
 * Striscia delle scene del preset (modalità Live: pagina Rig; modalità Setup: sotto i preset globali). Mostra la scena che
 * si sente e la cambia con un tocco. Tocco sulla scena già attiva: nome, colore, elimina. «+»: copia della scena attuale.
 * «Tutte le scene»: le modifiche fatte sullo schermo valgono per tutte (i tasti MIDI restano sulla scena che si sente).
 */
@Composable
fun SceneStrip(host: PlayerHost, modifier: Modifier = Modifier) {
    host.scenesVersion // ricompone quando cambiano le scene
    val set = host.scenes
    val t = LocalNeu.current
    var naming by remember { mutableStateOf<Scene?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            set.scenes.forEachIndexed { i, s ->
                SceneChip(s, i, i == set.active) { if (i == set.active) { naming = s } else host.selectScene(i) }
            }
            if (set.size < SceneSet.MAX) StripButton("+", T.s(R.string.add_scene)) { host.addScene() }
            // con una scena sola non serve
            if (set.size > 1) NeuChip(T.s(R.string.scenes_edit_all), set.editAll, { host.setSceneEditAll(!set.editAll) })
        }
        if (set.editAll && set.size > 1) {
            NeuText(T.s(R.string.scenes_edit_all_on), Modifier.padding(horizontal = 6.dp), size = 12, weight = FontWeight.SemiBold, color = t.primary, maxLines = 2)
        }
    }
    naming?.let { s ->
        val i = set.scenes.indexOf(s)
        if (i >= 0) SceneDialog(host, s, i) { naming = null }
    }
}

/**
 * Una scena nella striscia: piena del suo colore se è quella che si sente (col pallino nel colore della scritta),
 * altrimenti un pallino colorato. Il pallino c'è sempre: cambiando scena, anche col MIDI, i chip restano larghi uguali e la
 * striscia non si sposta.
 */
@Composable
private fun SceneChip(s: Scene, index: Int, active: Boolean, onClick: () -> Unit) {
    val t = LocalNeu.current
    val color = sceneColor(s)
    val shape = RoundedCornerShape(18.dp)
    val label = s.name?.let { "${index + 1} · $it" } ?: "${index + 1}"
    Row(
        Modifier
            .height(36.dp)
            .widthIn(min = 44.dp)
            .then(
                if (active) Modifier.background(color, shape).border(2.dp, t.ink, shape)
                else Modifier.neuSurface(18.dp, small = true, pad = true, border = true)
            )
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = sceneTitle(s, index)
                stateDescription = if (active) T.s(R.string.active) else ""
            }
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(if (active) sceneInk(color) else color, CircleShape))
        NeuText(label, size = 13, weight = FontWeight.Bold, color = if (active) sceneInk(color) else t.ink, maxLines = 1)
    }
}

/** Pulsante piccolo della striscia (il «+»). */
@Composable
private fun StripButton(text: String, description: String, onClick: () -> Unit) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .height(36.dp)
            .widthIn(min = 44.dp)
            .neuSurface(18.dp, small = true, pad = true, border = true)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        NeuText(text, size = 16, weight = FontWeight.Bold, color = t.primary, maxLines = 1)
    }
}

/** Nome, colore ed eliminazione di una scena (striscia delle scene e Editor della pagina Scene). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SceneDialog(host: PlayerHost, scene: Scene, index: Int, onDismiss: () -> Unit) {
    val t = LocalNeu.current
    var name by remember(scene) { mutableStateOf(scene.name ?: "") }
    var color by remember(scene) { mutableIntStateOf(scene.color) }
    var confirmDelete by remember(scene) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.scene_0, index + 1)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(SceneSet.NAME_MAX) }, singleLine = true,
                    label = { Text(T.s(R.string.scene_name)) },
                    placeholder = { Text(T.s(R.string.scene_0, index + 1)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                NeuSubTitle(T.s(R.string.scene_color))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    sceneColors.forEachIndexed { c, col ->
                        Box(
                            Modifier
                                .size(36.dp)
                                .background(col, CircleShape)
                                .then(if (c == color) Modifier.border(3.dp, t.ink, CircleShape) else Modifier)
                                .clip(CircleShape)
                                .clickable(role = Role.RadioButton) { color = c }
                                .semantics {
                                    contentDescription = T.s(R.string.scene_color_0, c + 1)
                                    stateDescription = if (c == color) T.s(R.string.active) else ""
                                },
                        )
                    }
                }
                NeuText(T.s(R.string.scene_dialog_hint), size = 12, alpha = 0.75f, maxLines = 4)
                if (host.scenes.size > 1) {
                    TextButton(onClick = {
                        if (confirmDelete) { host.removeScene(index); onDismiss() } else confirmDelete = true
                    }) {
                        Text(if (confirmDelete) T.s(R.string.tap_again_delete_scene) else T.s(R.string.delete_scene), color = Color(0xFFE5484D))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { host.editScene(index, name, color); onDismiss() }) { Text(T.s(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}
