@file:OptIn(ExperimentalMaterial3Api::class)

package io.trazo.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.trazo.app.data.UiStyle

internal class SearchControls(
    val query: String,
    val open: Boolean,
    val onQuery: (String) -> Unit,
    val onOpen: () -> Unit,
    val onClose: () -> Unit,
)

internal class MoreActions(
    val importNotebook: () -> Unit,
    val importPdf: () -> Unit,
    /** Null cuando ya están a la vista en la barra lateral. */
    val patterns: (() -> Unit)?,
    val settings: (() -> Unit)?,
)

/**
 * Título, búsqueda, orden y «Más opciones». En tablet van en una fila; en celular, la búsqueda abajo.
 * [onNew] no es null solo en los estilos que ponen «Nuevo cuaderno» acá.
 */
@Composable
internal fun HomeHeader(
    look: HomeLook,
    wide: Boolean,
    /** Ancho de sobra para que también entre «Nuevo cuaderno» en la misma fila. */
    roomy: Boolean,
    short: Boolean,
    title: String,
    count: Int,
    search: SearchControls,
    sort: NotebookSort,
    onSort: (NotebookSort) -> Unit,
    more: MoreActions,
    onNew: (() -> Unit)?,
) {
    val style = LocalUiStyle.current
    val scheme = MaterialTheme.colorScheme
    val margin = if (wide) look.margin else 16.dp
    val vertical = if (short) 6.dp else if (wide) 20.dp else 10.dp
    val oneRow = wide && (onNew == null || roomy)
    val titles: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            if (look.greeting != null && !short) {
                Text(look.greeting, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            }
            val size = if (short) 24 else if (wide) look.titleSize else minOf(look.titleSize, if (look.table) 34 else 28)
            Text(
                if (!look.table) buildAnnotatedString { append(title) } else buildAnnotatedString {
                    append(title)
                    withStyle(SpanStyle(color = scheme.secondary)) { append(".") }
                },
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = size.sp, lineHeight = (size * 1.2f).sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (style == UiStyle.CLASSIC && !short) {
                Text(
                    if (count == 1) "1 cuaderno" else "$count cuadernos",
                    style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                )
            }
        }
    }
    val field: @Composable (Modifier) -> Unit = { SearchBox(look, search, it) }
    val sortAndMore: @Composable () -> Unit = {
        // Con la tabla a lo ancho, el orden va junto a las pestañas de carpetas. En Pastel es siempre un ícono.
        if (!(look.table && roomy)) SortButton(sort, onSort, labelled = roomy && !short && style != UiStyle.PASTEL)
        MoreButton(more)
    }
    val content: @Composable () -> Unit = {
        if (oneRow) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                titles(Modifier.weight(1f))
                field(Modifier.width(if (roomy) 270.dp else 230.dp))
                sortAndMore()
                if (onNew != null) NewButtonInHeader(onNew, roomy)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    titles(Modifier.weight(1f))
                    if (onNew == null) sortAndMore() else MoreButton(more)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    field(Modifier.weight(1f))
                    if (onNew != null) {
                        if (!look.table) SortButton(sort, onSort, labelled = false)
                        NewButtonInHeader(onNew, stretched = false)
                    }
                }
            }
        }
    }
    when (style) {
        UiStyle.FLOTANTE -> Surface(
            shape = RoundedCornerShape(20.dp), color = scheme.surfaceContainerLow,
            modifier = Modifier.padding(horizontal = if (wide) margin else 10.dp, vertical = if (short) 4.dp else 12.dp)
                .softShadow(scheme.onSurface.copy(alpha = 0.06f), 20.dp),
        ) {
            Box(Modifier.padding(start = if (wide) 24.dp else 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)) { content() }
        }
        UiStyle.CLASSIC -> Box(Modifier.fillMaxWidth().background(scheme.surfaceContainer).padding(horizontal = margin, vertical = minOf(vertical, 10.dp))) {
            content()
        }
        else -> Box(Modifier.fillMaxWidth().padding(start = margin, end = margin, top = vertical, bottom = if (look.table) vertical else 4.dp)) {
            content()
        }
    }
    if (style == UiStyle.SUIZO) HorizontalDivider(thickness = 2.dp, color = scheme.outline)
}

/** El campo recién existe al tocarlo: hasta entonces es un botón con la misma forma. */
@Composable
private fun SearchBox(look: HomeLook, search: SearchControls, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(look.searchRadius)
    val border = if (look.searchBorder) BorderStroke(1.dp, scheme.outlineVariant) else null
    val underline = if (look.table) Modifier.drawBehind {
        drawLine(scheme.outline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    } else Modifier
    val body: @Composable () -> Unit = {
        Row(
            Modifier.heightIn(min = 48.dp).then(underline).padding(start = if (look.table) 0.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, "Buscar", Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)) {
                if (search.query.isEmpty()) {
                    Text(look.searchHint, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (search.open) {
                    val focus = remember { FocusRequester() }
                    BasicTextField(
                        search.query, search.onQuery, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                        cursorBrush = SolidColor(scheme.primary),
                    )
                    // Al volver de un cuaderno con una búsqueda puesta no se abre el teclado.
                    LaunchedEffect(Unit) { if (search.query.isEmpty()) focus.requestFocus() }
                }
            }
            if (search.open) IconButton(onClick = search.onClose) { Icon(Icons.Filled.Close, "Cerrar búsqueda") }
        }
    }
    val fill = look.searchFill(scheme)
    if (search.open) Surface(modifier = modifier, shape = shape, color = fill, border = border, content = body)
    else Surface(onClick = search.onOpen, modifier = modifier, shape = shape, color = fill, border = border, content = body)
}

@Composable
internal fun SortButton(sort: NotebookSort, onSort: (NotebookSort) -> Unit, labelled: Boolean) {
    var open by remember { mutableStateOf(false) }
    val style = LocalUiStyle.current
    val scheme = MaterialTheme.colorScheme
    Box {
        if (!labelled) HeaderIcon(TrazoIcons.Sort, "Ordenar: ${sort.short}") { open = true }
        else {
            val flat = style == UiStyle.SUIZO
            Surface(
                onClick = { open = true },
                shape = when (style) {
                    UiStyle.GRAFITO -> RoundedCornerShape(10.dp)
                    UiStyle.FLOTANTE -> RoundedCornerShape(14.dp)
                    UiStyle.SUIZO -> RectangleShape
                    else -> CircleShape
                },
                color = when (style) {
                    UiStyle.GRAFITO -> scheme.surfaceContainer
                    UiStyle.FLOTANTE -> scheme.surfaceContainerHighest
                    UiStyle.SUIZO -> scheme.surface
                    else -> scheme.surfaceBright
                },
                border = if (flat || style == UiStyle.FLOTANTE || style == UiStyle.PASTEL) null else hairline(scheme),
            ) {
                Box(Modifier.heightIn(min = if (flat) 40.dp else 44.dp).padding(horizontal = if (flat) 4.dp else 18.dp), contentAlignment = Alignment.Center) {
                    Text(
                        when (style) {
                            UiStyle.GRAFITO, UiStyle.FLOTANTE -> "${sort.short} ▾"
                            UiStyle.SUIZO -> "Ordenar: ${sort.short} ↓"
                            else -> "Ordenar: ${sort.short}"
                        },
                        style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    )
                }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = style.menuShape) {
            NotebookSort.entries.forEach { o ->
                DropdownMenuItem(
                    text = { Text("Ordenar: ${o.label}") },
                    trailingIcon = if (sort == o) { { Icon(Icons.Filled.Check, "Elegido") } } else null,
                    onClick = { open = false; onSort(o) },
                )
            }
        }
    }
}

/** Botón de ícono del encabezado; en Pastel va en un círculo blanco, en Flotante en un cuadro gris. */
@Composable
private fun HeaderIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (shape, fill) = when (LocalUiStyle.current) {
        UiStyle.PASTEL -> CircleShape to scheme.surfaceBright
        UiStyle.FLOTANTE -> RoundedCornerShape(14.dp) to scheme.surfaceContainerHighest
        else -> CircleShape to Color.Transparent
    }
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).background(fill, shape)) { Icon(icon, description) }
}

@Composable
private fun MoreButton(more: MoreActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderIcon(Icons.Filled.MoreVert, "Más opciones") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = LocalUiStyle.current.menuShape) {
            fun item(action: () -> Unit): () -> Unit = { open = false; action() }
            DropdownMenuItem(text = { Text("Importar cuaderno…") }, leadingIcon = { Icon(TrazoIcons.Import, null) }, onClick = item(more.importNotebook))
            DropdownMenuItem(text = { Text("Importar PDF para anotar…") }, leadingIcon = { Icon(TrazoIcons.Import, null) }, onClick = item(more.importPdf))
            if (more.patterns != null && more.settings != null) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Biblioteca de patrones") }, leadingIcon = { Icon(TrazoIcons.Patterns, null) }, onClick = item(more.patterns))
                DropdownMenuItem(text = { Text("Preferencias") }, leadingIcon = { Icon(Icons.Filled.Settings, null) }, onClick = item(more.settings))
            }
        }
    }
}

@Composable
private fun NewButtonInHeader(onNew: () -> Unit, stretched: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val table = LocalUiStyle.current == UiStyle.SUIZO
    Surface(onClick = onNew, shape = if (table) RectangleShape else RoundedCornerShape(10.dp), color = scheme.primary, contentColor = scheme.onPrimary) {
        // En Suizo es un bloque ancho con el nombre a la izquierda y el signo a la derecha.
        Row(
            Modifier.heightIn(min = 48.dp).then(if (table && stretched) Modifier.widthIn(min = 240.dp) else Modifier).padding(horizontal = 16.dp),
            horizontalArrangement = if (table) Arrangement.SpaceBetween else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!table) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text("Nuevo cuaderno", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            if (table) Icon(Icons.Filled.Add, null, Modifier.padding(start = 12.dp).size(20.dp))
        }
    }
}
