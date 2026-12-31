package io.trazo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.trazo.app.data.UiStyle
import io.trazo.core.NoteSearch

/** «Nuevo cuaderno» flotante, con la forma de cada estilo; en Pastel es solo el signo más. */
@Composable
internal fun NewNotebookButton(modifier: Modifier, onClick: () -> Unit) {
    val style = LocalUiStyle.current
    val scheme = MaterialTheme.colorScheme
    val shape = style.fabShape
    when {
        style == UiStyle.PASTEL -> FloatingActionButton(
            onClick, modifier.size(64.dp), shape = RoundedCornerShape(22.dp),
            containerColor = scheme.primary, contentColor = scheme.onPrimary,
        ) { Icon(Icons.Filled.Add, "Nuevo cuaderno", Modifier.size(30.dp)) }
        shape == null -> ExtendedFloatingActionButton(
            onClick = onClick, modifier = modifier, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Nuevo cuaderno") },
        )
        // Los estilos usan el color de acento lleno, como en sus diseños.
        else -> ExtendedFloatingActionButton(
            onClick = onClick, modifier = modifier, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Nuevo cuaderno") },
            shape = shape, containerColor = scheme.primary, contentColor = scheme.onPrimary,
        )
    }
}

@Composable
internal fun EmptyState() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(TrazoIcons.Notebook, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            "Creá un cuaderno y escribí con el lápiz.",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            "Dibujá una integral y sostené la punta quieta 1 s: se reemplaza por tu propia tinta.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Renglones escritos a mano que contienen la búsqueda; tocar uno abre esa hoja. */
@Composable
internal fun NoteHits(hits: List<NoteSearch.Entry>, indexing: Boolean, fill: Boolean, margin: Dp, onOpen: (NoteSearch.Entry) -> Unit) {
    if (!indexing && hits.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 8.dp)) {
        Text(
            if (indexing) "Leyendo los apuntes…" else "En los apuntes (${hits.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        if (hits.isNotEmpty()) LazyColumn(
            if (fill) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().heightIn(max = 220.dp),
        ) {
            items(hits.size) { i ->
                val e = hits[i]
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onOpen(e) }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                    Text(e.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${e.notebookName} · hoja ${e.pageIndex + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 4.dp))
    }
}
