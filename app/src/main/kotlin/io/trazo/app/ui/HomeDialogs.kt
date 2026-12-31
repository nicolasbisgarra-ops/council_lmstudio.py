package io.trazo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.trazo.app.data.NotebookSummary
import io.trazo.core.Folder
import io.trazo.core.FolderCatalog
import io.trazo.core.Paper

/** Colores para las carpetas. */
private val FOLDER_COLORS = listOf(
    0xFF607D8BL, 0xFFE53935L, 0xFFFB8C00L, 0xFFFDD835L, 0xFF43A047L, 0xFF00ACC1L, 0xFF1E88E5L, 0xFF8E24AAL, 0xFFD81B60L,
)

/** El diálogo abierto en el inicio. */
internal sealed interface HomeDialog {
    data object NewNotebook : HomeDialog
    data object NewFolder : HomeDialog
    class Subfolder(val parent: Folder) : HomeDialog
    class RenameFolder(val folder: Folder) : HomeDialog
    class RecolorFolder(val folder: Folder) : HomeDialog
    class MoveFolder(val folder: Folder) : HomeDialog
    class Rename(val notebook: NotebookSummary) : HomeDialog
    class Move(val notebook: NotebookSummary) : HomeDialog
    class Cover(val notebook: NotebookSummary) : HomeDialog
    class Delete(val notebook: NotebookSummary) : HomeDialog
}

/** «Cuaderno nuevo», con nombre y papel. */
@Composable
internal fun NewNotebookDialog(defaultPaper: Paper, onResult: (String?, Paper) -> Unit) {
    var name by remember { mutableStateOf("Cálculo") }
    var paper by remember { mutableStateOf(defaultPaper) }
    AlertDialog(
        onDismissRequest = { onResult(null, paper) },
        title = { Text("Nuevo cuaderno") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Nombre") })
                SectionLabel("Papel")
                ChoiceRow(Paper.entries, paper, ::paperName, { paper = it })
            }
        },
        confirmButton = { TextButton(onClick = { onResult(name.trim(), paper) }, enabled = name.isNotBlank()) { Text("Crear") } },
        dismissButton = { TextButton(onClick = { onResult(null, paper) }) { Text("Cancelar") } },
    )
}

@Composable
fun NameDialog(title: String, initial: String, onResult: (String?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onResult(null) },
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Nombre") }) },
        confirmButton = { TextButton(onClick = { onResult(text.trim()) }, enabled = text.isNotBlank()) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = { onResult(null) }) { Text("Cancelar") } },
    )
}

@Composable
internal fun FolderColorDialog(folder: Folder, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Color de «${folder.name}»") },
        text = {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FOLDER_COLORS.forEach { c ->
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Color(c.toInt()))
                            .border(if (c == folder.colorArgb) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { onPick(c) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/**
 * Elegir carpeta de destino. [options] con null es la raíz (o «Sin carpeta»), según [rootLabel].
 */
@Composable
internal fun PickFolderDialog(
    title: String,
    folders: FolderCatalog,
    options: List<Folder?>,
    current: String?,
    rootLabel: String,
    onPick: (Folder?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(f) }.heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == f?.id, onClick = null)
                        if (f != null) Box(Modifier.padding(start = 8.dp).size(12.dp).clip(CircleShape).background(f.color))
                        Text(if (f == null) rootLabel else folderLabel(folders, f), Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
internal fun CoverDialog(nb: NotebookSummary, onFirstPage: () -> Unit, onImage: () -> Unit, onRemoveImage: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Portada de «${nb.name}»") },
        text = {
            Column {
                DropdownMenuItem(text = { Text("Usar primera hoja") }, leadingIcon = { Icon(TrazoIcons.Notebook, null) }, onClick = onFirstPage)
                DropdownMenuItem(text = { Text("Elegir imagen…") }, leadingIcon = { Icon(TrazoIcons.Import, null) }, onClick = onImage)
                if (nb.coverFile != null) {
                    DropdownMenuItem(text = { Text("Quitar imagen") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = onRemoveImage)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
internal fun DeleteNotebookDialog(nb: NotebookSummary, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Eliminar «${nb.name}»?") },
        text = { Text("Se borran sus páginas y trazos de este dispositivo.") },
        confirmButton = { TextButton(onClick = onDelete) { Text("Eliminar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
