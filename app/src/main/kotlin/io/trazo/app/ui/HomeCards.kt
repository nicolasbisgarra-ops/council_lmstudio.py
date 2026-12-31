package io.trazo.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.trazo.app.data.NotebookSummary
import io.trazo.app.ink.PaperColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lo que se puede hacer con un cuaderno; la pantalla lo arma una vez y las tarjetas no se recomponen. */
internal class NotebookActions(
    val open: (NotebookSummary) -> Unit,
    val rename: (NotebookSummary) -> Unit,
    val move: (NotebookSummary) -> Unit,
    val cover: (NotebookSummary) -> Unit,
    val export: (NotebookSummary) -> Unit,
    val delete: (NotebookSummary) -> Unit,
    /** Subir (-1) o bajar (+1) en el orden manual. */
    val shift: (NotebookSummary, Int) -> Unit,
)

/** Sombra barata: la misma silueta un poco más abajo, sin desenfoque. */
internal fun Modifier.softShadow(color: Color, radius: Dp): Modifier = drawBehind {
    drawRoundRect(color, Offset(0f, 3.dp.toPx()), size, CornerRadius(radius.toPx()))
}

/** Tapa del cuaderno (la primera hoja o la portada elegida), su nombre y su menú. */
@Composable
internal fun NotebookCard(
    item: HomeItem,
    look: HomeLook,
    colors: PaperColors,
    actions: NotebookActions,
    /** En el orden manual sin búsqueda: se puede mover. */
    movable: Boolean,
    /** El asidero del arrastre, sobre la tapa. */
    handle: Modifier?,
    position: String?,
) {
    val nb = item.nb
    val style = LocalUiStyle.current
    val scheme = MaterialTheme.colorScheme
    val card = look.card
    val coverShape = RoundedCornerShape(if (card == CardStyle.BOXED) 8.dp else style.coverRadius)
    val frame = when (card) {
        CardStyle.BOXED -> Modifier.clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainer)
            .border(hairline(scheme), RoundedCornerShape(14.dp)).padding(10.dp)
        CardStyle.FLOATING -> Modifier.softShadow(scheme.onSurface.copy(alpha = 0.07f), 18.dp).clip(RoundedCornerShape(18.dp))
            .background(scheme.surfaceContainerLow).border(hairline(scheme), RoundedCornerShape(18.dp)).padding(8.dp)
        else -> Modifier
    }
    Column(frame.fillMaxWidth()) {
        val outline = when (card) {
            CardStyle.PLAIN, CardStyle.SPINE -> Modifier.softShadow(scheme.onSurface.copy(alpha = 0.08f), style.coverRadius)
            else -> Modifier
        }
        Box(Modifier.fillMaxWidth().aspectRatio(look.coverAspect).then(outline)) {
            val tint = if (card == CardStyle.TINTED) pastelFill(item.folder) else null
            Box(
                Modifier.fillMaxSize().clip(coverShape).background(tint ?: Color(colors.sheet)).clickable { actions.open(nb) }
                    .then(if (card == CardStyle.PLAIN || card == CardStyle.SPINE) Modifier.border(hairline(scheme), coverShape) else Modifier),
            ) {
                val image = coverBitmap(nb.coverFile)
                if (image != null) {
                    Image(image, "Portada de ${nb.name}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else if (tint != null) {
                    // La tinta de la primera hoja, debajo de la inicial y sin renglones, sobre el color de la carpeta.
                    val paper = remember(colors, tint) {
                        val argb = tint.toArgb()
                        colors.copy(sheet = argb, line = argb, margin = argb, dark = false)
                    }
                    HomeCover(nb, paper, Modifier.fillMaxSize().padding(top = 48.dp))
                } else {
                    HomeCover(nb, colors, Modifier.fillMaxSize())
                }
                if (card == CardStyle.SPINE) Box(Modifier.fillMaxHeight().width(6.dp).background(item.folder?.color ?: scheme.outline))
            }
            if (card == CardStyle.TINTED) {
                Box(
                    Modifier.padding(12.dp).size(36.dp).background(Color.White.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(item.initial, style = MaterialTheme.typography.titleMedium, color = pastelInk(item.folder))
                }
            }
            if (handle != null) DragHandle(nb.name, position, handle, Modifier.align(Alignment.TopEnd))
        }
        Row(Modifier.fillMaxWidth().padding(top = if (card == CardStyle.FLOATING) 4.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // El nombre también abre el cuaderno, no solo la tapa.
            Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickable { actions.open(nb) }.padding(start = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (card == CardStyle.FLOATING) {
                        Box(Modifier.padding(end = 6.dp).size(7.dp).clip(CircleShape).background(item.folder?.color ?: scheme.outline))
                    }
                    Text(nb.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    item.meta, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            NotebookMenu(nb, actions, movable)
        }
    }
}

@Composable
private fun DragHandle(name: String, position: String?, handle: Modifier, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.then(handle).size(48.dp).semantics { if (position != null) stateDescription = position }.padding(6.dp)
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.9f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(TrazoIcons.Drag, "Mover $name", Modifier.size(20.dp), tint = scheme.onSurfaceVariant)
    }
}

@Composable
private fun NotebookMenu(nb: NotebookSummary, actions: NotebookActions, movable: Boolean, horizontal: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, "Opciones de ${nb.name}", if (horizontal) Modifier.rotate(90f) else Modifier, MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = LocalUiStyle.current.menuShape) {
            fun item(action: (NotebookSummary) -> Unit): () -> Unit = { open = false; action(nb) }
            DropdownMenuItem(text = { Text("Renombrar") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = item(actions.rename))
            DropdownMenuItem(text = { Text("Mover a carpeta…") }, leadingIcon = { Icon(TrazoIcons.Notebook, null) }, onClick = item(actions.move))
            DropdownMenuItem(text = { Text("Portada…") }, leadingIcon = { Icon(TrazoIcons.Import, null) }, onClick = item(actions.cover))
            if (movable) {
                DropdownMenuItem(text = { Text("Subir") }, onClick = item { actions.shift(it, -1) })
                DropdownMenuItem(text = { Text("Bajar") }, onClick = item { actions.shift(it, 1) })
            }
            DropdownMenuItem(text = { Text("Exportar…") }, leadingIcon = { Icon(TrazoIcons.Export, null) }, onClick = item(actions.export))
            DropdownMenuItem(text = { Text("Eliminar…") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = item(actions.delete))
        }
    }
}

// Anchos relativos de las columnas de la tabla.
private const val NAME_WEIGHT = 2.6f
private const val FOLDER_WEIGHT = 1.4f
private const val PAGES_WEIGHT = 0.8f
private const val DATE_WEIGHT = 1.2f
private val THUMB_COLUMN = 72.dp
private val MENU_COLUMN = 40.dp

@Composable
internal fun NotebookTableHeader(margin: Dp, movable: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = margin).drawBehind {
            drawLine(scheme.outline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }.padding(vertical = 10.dp),
    ) {
        @Composable
        fun head(text: String, modifier: Modifier) =
            Text(text, modifier, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (movable) Box(Modifier.width(48.dp))
        head("HOJA", Modifier.width(THUMB_COLUMN))
        head("NOMBRE", Modifier.weight(NAME_WEIGHT))
        head("CARPETA", Modifier.weight(FOLDER_WEIGHT))
        head("HOJAS", Modifier.weight(PAGES_WEIGHT))
        head("MODIFICADO", Modifier.weight(DATE_WEIGHT))
        Box(Modifier.width(MENU_COLUMN))
    }
}

/** Fila de la tabla; sin [columns] (celular), los datos van debajo del nombre. */
@Composable
internal fun NotebookTableRow(
    item: HomeItem,
    columns: Boolean,
    margin: Dp,
    colors: PaperColors,
    actions: NotebookActions,
    movable: Boolean,
    handle: Modifier?,
    position: String?,
) {
    val nb = item.nb
    val scheme = MaterialTheme.colorScheme
    Row(
        // Fondo opaco: la fila que se arrastra pasa por encima de las otras.
        Modifier.fillMaxWidth().background(scheme.surface).clickable { actions.open(nb) }.padding(horizontal = margin)
            .drawBehind { drawLine(scheme.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .heightIn(min = 64.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (handle != null) {
            Box(handle.size(48.dp).semantics { if (position != null) stateDescription = position }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Menu, "Mover ${nb.name}", tint = scheme.onSurfaceVariant)
            }
        }
        Box(Modifier.width(if (columns) THUMB_COLUMN else 52.dp)) {
            Box(Modifier.width(40.dp).height(52.dp).border(1.dp, scheme.outline, RectangleShape).background(Color(colors.sheet))) {
                val image = coverBitmap(nb.coverFile)
                if (image != null) Image(image, "Portada de ${nb.name}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else HomeCover(nb, colors, Modifier.fillMaxSize().padding(1.dp))
                Box(Modifier.fillMaxHeight().width(4.dp).background(item.folder?.color ?: scheme.outlineVariant))
            }
        }
        val name: @Composable () -> Unit = {
            Text(nb.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = if (columns) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
        @Composable
        fun cell(text: String, weight: Float) = Text(
            text, Modifier.weight(weight).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (columns) {
            Box(Modifier.weight(NAME_WEIGHT).padding(end = 8.dp)) { name() }
            cell(item.folder?.name ?: "—", FOLDER_WEIGHT)
            cell("${nb.pageCount}", PAGES_WEIGHT)
            cell(item.date, DATE_WEIGHT)
        } else {
            Column(Modifier.weight(1f)) {
                name()
                Text(
                    listOfNotNull(item.folder?.name, item.meta).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        NotebookMenu(nb, actions, movable, horizontal = true)
    }
}

/** La imagen de portada, leída fuera del hilo principal; null mientras carga o si no hay. */
@Composable
private fun coverBitmap(file: File?): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(null, file) {
        value = file?.let { f ->
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() }.getOrNull()
            }
        }
    }
    return bmp
}
