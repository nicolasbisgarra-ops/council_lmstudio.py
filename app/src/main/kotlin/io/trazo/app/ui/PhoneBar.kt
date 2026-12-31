package io.trazo.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.trazo.app.data.ToolbarButtonSize
import io.trazo.app.data.TrazoSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Barra del teléfono, en dos filas: arriba volver, título, historial, Modo IA, páginas y menú; abajo
 * una sola fila deslizable con todo lo de dibujar. Cuando el ancho no alcanza, anterior y siguiente
 * quedan fijos al final de la fila de abajo, siempre a la vista.
 */
@Composable
internal fun PhoneBar(
    vm: EditorViewModel,
    title: String,
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    actions: EditorActions,
    handle: (@Composable () -> Unit)?,
    atTop: Boolean,
) {
    Probe("bar")
    val scheme = MaterialTheme.colorScheme
    val low = LocalConfiguration.current.screenHeightDp < 480
    val rowHeight = if (low) 46.dp else 50.dp
    // Las herramientas nunca más grandes que la fila.
    val toolSize = if (low) ToolbarButtonSize.SMALL
    else minOf(settings.toolbarButtonSize, ToolbarButtonSize.MEDIUM, compareBy { it.dp })
    Surface(color = scheme.surfaceContainer, shadowElevation = 3.dp, shape = edgeBarShape(LocalUiStyle.current, atTop)) {
        BoxWithConstraints(if (atTop) Modifier.statusBarsPadding() else Modifier.navigationBarsPadding()) {
            val pagesUp = maxWidth >= 480.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column {
                Row(Modifier.fillMaxWidth().height(rowHeight).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ToolButton(Icons.AutoMirrored.Filled.ArrowBack, "Volver", onClick = actions.onBack)
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable(role = Role.Button, onClickLabel = "Renombrar", onClick = actions.onRename)
                            .padding(horizontal = 2.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Página ${vm.pageIndex + 1} de ${vm.pageCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (pagesUp) PageButtons(vm, 40.dp)
                    UndoButton(vm)
                    RedoButton(vm)
                    ToolButton(AiStarsIcon, "Modo IA", onClick = actions.onAi, tint = Color.Unspecified)
                    ToolButton(TrazoIcons.Pages, "Páginas", onClick = actions.onPages, selected = actions.pagesOpen)
                    EditorMenu(vm, actions)
                }
                Row(Modifier.fillMaxWidth().height(rowHeight + 2.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    handle?.invoke()
                    PhoneStrip(vm, settings.copy(toolbarButtonSize = toolSize), update, actions, Modifier.weight(1f))
                    if (!pagesUp) PageButtons(vm, 40.dp)
                }
            }
        }
    }
}

/** Herramientas, colores, grosores, ayudas, zoom y hoja, en una fila que se desliza. */
@Composable
private fun PhoneStrip(
    vm: EditorViewModel,
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    actions: EditorActions,
    modifier: Modifier,
) {
    var panel by remember { mutableStateOf<BarPanel?>(null) }
    val scroll = rememberScrollState()
    val toolPx = with(LocalDensity.current) { settings.toolbarButtonSize.dp.dp.roundToPx() }
    val fadePx = with(LocalDensity.current) { FadeWidth.roundToPx() }
    // La herramienta elegida queda a la vista (las herramientas van primeras en la fila).
    suspend fun showTool() {
        val i = settings.toolbarTools.indexOf(vm.editorTool)
        if (i < 0) return
        val width = snapshotFlow { scroll.viewportSize }.first { it > 0 }
        val start = i * toolPx
        // Fuera de la zona difuminada, no solo dentro de la fila.
        val from = (start - fadePx).coerceAtLeast(0)
        val to = start + toolPx + fadePx - width
        if (from < scroll.value) scroll.scrollTo(from)
        else if (to > scroll.value) scroll.scrollTo(to)
    }
    LaunchedEffect(vm.editorTool) { showTool() }
    val scope = rememberCoroutineScope()
    Row(
        modifier.fadingEdges(scroll, MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        toolItems(vm, settings, update, actions, panel, { panel = it }).forEach { it() }
        BarDivider()
        // Tras elegir un color libre la fila vuelve a las herramientas.
        ColorStrip(vm, settings, actions, onPickColor = { scope.launch { showTool() }; actions.onPickColor(it) })
        BarDivider()
        QuickWidths(vm, settings, update)
        BarDivider()
        ModeButtons(settings, update, actions.onInsert)
        BarDivider()
        ZoomGroup(vm, actions)
        Box {
            ToolButton(TrazoIcons.Paper, "Hoja", onClick = { panel = BarPanel.PAPER }, selected = panel == BarPanel.PAPER)
            PanelMenu(panel == BarPanel.PAPER, { panel = null }) { PaperPanel(vm, settings, update) }
        }
    }
}

private val FadeWidth = 24.dp

/** Difumina el borde por el que la fila sigue. */
private fun Modifier.fadingEdges(scroll: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    val w = FadeWidth.toPx()
    if (scroll.value > 0) {
        drawRect(Brush.horizontalGradient(listOf(color, Color.Transparent), 0f, w), size = Size(w, size.height))
    }
    if (scroll.value < scroll.maxValue) {
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, color), size.width - w, size.width),
            topLeft = Offset(size.width - w, 0f), size = Size(w, size.height),
        )
    }
}
