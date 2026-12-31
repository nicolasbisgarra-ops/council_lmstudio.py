@file:OptIn(ExperimentalMaterial3Api::class)

package io.trazo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.trazo.core.Folder
import io.trazo.core.FolderCatalog

internal class FolderActions(
    val select: (String) -> Unit,
    val add: () -> Unit,
    val subfolder: (Folder) -> Unit,
    val rename: (Folder) -> Unit,
    val recolor: (Folder) -> Unit,
    val move: (Folder) -> Unit,
    val delete: (Folder) -> Unit,
)

internal val Folder.color: Color get() = Color(colorArgb.toInt())

internal fun folderLabel(folders: FolderCatalog, folder: Folder): String {
    val depth = (folders.path(folder.id).size - 1).coerceAtLeast(0)
    return if (depth == 0) folder.name else "${"  ".repeat(depth - 1)}↳ ${folder.name}"
}

/** Fila de carpetas: Todos, Sin carpeta, cada carpeta y «+ Carpeta»; la elegida tiene su menú y su ruta. */
@Composable
internal fun FolderRow(
    look: HomeLook,
    margin: androidx.compose.ui.unit.Dp,
    folders: FolderCatalog,
    tree: List<Folder>,
    counts: Map<String, Int>,
    filter: String,
    actions: FolderActions,
    trailing: @Composable () -> Unit = {},
) {
    val current = folders[filter]
    val scheme = MaterialTheme.colorScheme
    val tabs = look.chips == ChipStyle.TAB
    Column(
        if (!tabs) Modifier else Modifier.drawBehind {
            drawLine(scheme.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = margin, end = 8.dp, top = 4.dp, bottom = if (tabs) 0.dp else 4.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tabs) 24.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FolderChip(look.chips, "Todos", null, counts[FILTER_ALL], filter == FILTER_ALL, dark = true) { actions.select(FILTER_ALL) }
                FolderChip(look.chips, "Sin carpeta", null, counts[FILTER_NONE], filter == FILTER_NONE) { actions.select(FILTER_NONE) }
                tree.forEach { f ->
                    FolderChip(look.chips, folderLabel(folders, f), f, counts[f.id], filter == f.id) { actions.select(f.id) }
                }
                if (look.chips == ChipStyle.MATERIAL) {
                    FilterChip(selected = false, onClick = actions.add, label = { Text("Carpeta") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) })
                } else {
                    Row(
                        Modifier.clip(CircleShape).clickable(onClick = actions.add).heightIn(min = 40.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                        Text("Carpeta", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                    }
                }
            }
            if (current != null) FolderMenu(current, actions, Modifier.padding(end = 4.dp))
            Box(Modifier.padding(end = if (tabs) margin else 0.dp)) { trailing() }
        }
        if (current?.parentId != null) FolderPath(folders, current, Modifier.padding(horizontal = margin, vertical = 2.dp))
    }
}

@Composable
internal fun FolderPath(folders: FolderCatalog, current: Folder, modifier: Modifier) {
    val path = remember(folders, current) { folders.path(current.id).joinToString(" › ") { it.name } }
    Text(
        path, modifier, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun FolderChip(
    style: ChipStyle,
    label: String,
    folder: Folder?,
    count: Int?,
    selected: Boolean,
    /** «Todos» no tiene punto de color. */
    dark: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val text: @Composable (Color) -> Unit = {
        Text(label, style = MaterialTheme.typography.labelLarge, color = it, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    when (style) {
        ChipStyle.MATERIAL -> FilterChip(
            selected = selected, onClick = onClick,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = if (folder == null) null else { { Dot(folder.color) } },
        )
        ChipStyle.TAB -> Column(
            Modifier.selectable(selected, role = Role.Tab, onClick = onClick).heightIn(min = 48.dp)
                .drawBehind {
                    if (selected) {
                        val y = size.height - 8.dp.toPx()
                        drawLine(scheme.secondary, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                    }
                }
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row {
                text(if (selected) scheme.onSurface else scheme.onSurfaceVariant)
                Text("${count ?: 0}", Modifier.padding(start = 3.dp), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
        }
        else -> {
            val pill = style == ChipStyle.DOT || style == ChipStyle.TINTED
            val rest = when {
                style != ChipStyle.TINTED -> scheme.surfaceContainerLowest to scheme.onSurface
                folder == null -> scheme.surfaceBright to scheme.onSurface
                else -> pastelFill(folder) to pastelInk(folder)
            }
            val grafito = LocalUiStyle.current.isDark
            val (fill, ink) = if (selected) scheme.secondaryContainer to scheme.onSecondaryContainer
            else if (grafito) scheme.surfaceContainer to scheme.onSurface else rest
            Surface(
                selected = selected,
                onClick = onClick,
                shape = if (pill) CircleShape else RoundedCornerShape(10.dp),
                color = fill,
                border = if (style == ChipStyle.TINTED || selected) null else hairline(scheme),
            ) {
                Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (style == ChipStyle.DOT && !dark) {
                        Box(Modifier.padding(end = 8.dp).size(9.dp).clip(RoundedCornerShape(if (grafito) 5.dp else 2.dp)).background(folder?.color ?: scheme.outline))
                    }
                    text(ink)
                }
            }
        }
    }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(10.dp).clip(CircleShape).background(color))

@Composable
private fun FolderMenu(folder: Folder, actions: FolderActions, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.MoreVert, "Opciones de la carpeta ${folder.name}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = LocalUiStyle.current.menuShape) {
            fun item(action: (Folder) -> Unit): () -> Unit = { open = false; action(folder) }
            DropdownMenuItem(text = { Text("Nueva subcarpeta") }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = item(actions.subfolder))
            DropdownMenuItem(text = { Text("Mover a…") }, onClick = item(actions.move))
            DropdownMenuItem(text = { Text("Renombrar") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = item(actions.rename))
            DropdownMenuItem(text = { Text("Color") }, onClick = item(actions.recolor))
            DropdownMenuItem(text = { Text("Eliminar") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = item(actions.delete))
        }
    }
}

/** Barra lateral de tablet: marca, carpetas con su cantidad y, al pie, patrones y Preferencias. */
@Composable
internal fun FolderSidebar(
    folders: FolderCatalog,
    tree: List<Folder>,
    counts: Map<String, Int>,
    filter: String,
    actions: FolderActions,
    onPatterns: () -> Unit,
    onSettings: () -> Unit,
    short: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxHeight().background(scheme.surfaceDim).padding(horizontal = 14.dp, vertical = 16.dp)) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(scheme.primary))
            Text("Trazo", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleLarge)
        }
        Text("CARPETAS", Modifier.padding(start = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = FILTER_ALL) { SidebarRow("Todos", scheme.primary, counts[FILTER_ALL], filter == FILTER_ALL) { actions.select(FILTER_ALL) } }
            item(key = FILTER_NONE) { SidebarRow("Sin carpeta", scheme.outline, counts[FILTER_NONE], filter == FILTER_NONE) { actions.select(FILTER_NONE) } }
            items(tree, key = { it.id }) { f ->
                SidebarRow(folderLabel(folders, f), f.color, counts[f.id], filter == f.id, menu = if (filter == f.id) { { FolderMenu(f, actions) } } else null) {
                    actions.select(f.id)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = actions.add).heightIn(min = 44.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                    Text("Carpeta", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SidebarButton("Biblioteca de patrones", TrazoIcons.Patterns, short, onPatterns)
        SidebarButton("Preferencias", Icons.Filled.Settings, short, onSettings)
    }
}

@Composable
private fun SidebarRow(
    label: String,
    color: Color,
    count: Int?,
    selected: Boolean,
    menu: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 44.dp).padding(start = 12.dp, end = if (menu == null) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(
            label, Modifier.weight(1f).padding(horizontal = 10.dp), style = MaterialTheme.typography.bodyMedium,
            color = if (selected) scheme.onSurface else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text("${count ?: 0}", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        menu?.invoke()
    }
}

@Composable
private fun SidebarButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, short: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        border = hairline(MaterialTheme.colorScheme),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = if (short) 40.dp else 44.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, Modifier.weight(1f).padding(start = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
