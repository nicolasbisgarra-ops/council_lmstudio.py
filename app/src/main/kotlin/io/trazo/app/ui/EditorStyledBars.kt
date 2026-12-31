package io.trazo.app.ui

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
import kotlin.math.abs

/** Dónde van las herramientas: barra arriba, riel a la izquierda, tarjeta abajo o islas sueltas. */
internal enum class BarLayout { BAR, RAIL, CARD, ISLANDS }

/** Distribución del editor en tablet según el estilo; [pill] es dónde va «Hoja x / y · zoom». */
internal class EditorLook(val barLayout: BarLayout, val toolNames: Boolean = false, val pill: Alignment? = null)

private val ClassicLook = EditorLook(BarLayout.BAR)
private val PaperLook = EditorLook(BarLayout.BAR, pill = Alignment.BottomStart)
private val SwissLook = EditorLook(BarLayout.BAR, toolNames = true, pill = Alignment.BottomEnd)
private val GraphiteLook = EditorLook(BarLayout.RAIL)
private val PastelLook = EditorLook(BarLayout.CARD)
private val FloatingLook = EditorLook(BarLayout.ISLANDS, pill = Alignment.BottomCenter)

internal val UiStyle.editorLook: EditorLook
    get() = when (this) {
        UiStyle.CLASSIC -> ClassicLook
        UiStyle.PAPEL -> PaperLook
        UiStyle.SUIZO -> SwissLook
        UiStyle.GRAFITO -> GraphiteLook
        UiStyle.PASTEL -> PastelLook
        UiStyle.FLOTANTE -> FloatingLook
    }

/** Forma del botón elegido; recto en Suizo, redondo en el clásico. */
internal val UiStyle.toolShape: Shape
    get() = when (this) {
        UiStyle.CLASSIC -> CircleShape
        UiStyle.PAPEL -> RoundedCornerShape(10.dp)
        UiStyle.GRAFITO, UiStyle.FLOTANTE -> RoundedCornerShape(12.dp)
        UiStyle.PASTEL -> RoundedCornerShape(16.dp)
        UiStyle.SUIZO -> RectangleShape
    }

/** La barra pegada a un borde, con las esquinas del estilo del lado de la hoja. */
internal fun edgeBarShape(style: UiStyle, atTop: Boolean): Shape {
    val r = when (style) {
        UiStyle.CLASSIC, UiStyle.SUIZO -> return RectangleShape
        UiStyle.PAPEL, UiStyle.GRAFITO -> 12.dp
        UiStyle.PASTEL, UiStyle.FLOTANTE -> 22.dp
    }
    return if (atTop) RoundedCornerShape(bottomStart = r, bottomEnd = r) else RoundedCornerShape(topStart = r, topEnd = r)
}

/** Lo que necesitan las barras por estilo. */
internal class StyledBar(
    val vm: EditorViewModel,
    val settings: TrazoSettings,
    val update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    val actions: EditorActions,
    val title: String,
    val look: EditorLook,
    val handle: @Composable () -> Unit,
)

// ------------------------------------------------------------------ piezas

@Composable
private fun Back(bar: StyledBar) {
    ToolButton(Icons.AutoMirrored.Filled.ArrowBack, "Volver", onClick = bar.actions.onBack, size = 48.dp)
}

@Composable
private fun Title(bar: StyledBar, modifier: Modifier = Modifier) {
    Text(
        bar.title,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clickable(role = Role.Button, onClickLabel = "Renombrar", onClick = bar.actions.onRename)
            .padding(horizontal = 6.dp, vertical = 10.dp),
    )
}

@Composable
private fun History(bar: StyledBar) {
    UndoButton(bar.vm, 48.dp)
    RedoButton(bar.vm, 48.dp)
}

/** Botón con texto (Modo IA, Páginas, zoom); [description] es el nombre que leen las pruebas y el lector. */
@Composable
private fun Chip(
    text: String,
    description: String,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: Color = MaterialTheme.colorScheme.onSurface,
    selected: Boolean = false,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary else color,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else content,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.padding(horizontal = 3.dp),
    ) {
        Box(
            Modifier
                .heightIn(min = 40.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description; this.selected = selected }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
    }
}

@Composable
private fun AiChip(bar: StyledBar) {
    val scheme = MaterialTheme.colorScheme
    if (bar.settings.uiStyle == UiStyle.SUIZO) Chip("IA", "Modo IA", bar.actions.onAi, scheme.secondary, scheme.onSecondary)
    else Chip("✦ Modo IA", "Modo IA", bar.actions.onAi, scheme.primaryContainer, scheme.onPrimaryContainer)
}

@Composable
private fun PagesChip(bar: StyledBar) {
    Chip("Páginas", "Páginas", bar.actions.onPages, selected = bar.actions.pagesOpen)
}

@Composable
private fun Menu(bar: StyledBar) {
    EditorMenu(bar.vm, bar.actions, 48.dp)
}

@Composable
private fun Tools(bar: StyledBar, button: ToolItemButton? = null) {
    var panel by remember { mutableStateOf<BarPanel?>(null) }
    toolItems(bar.vm, bar.settings, bar.update, bar.actions, panel, { panel = it }, button).forEach { it() }
}

@Composable
private fun Colors(bar: StyledBar, max: Int = Int.MAX_VALUE) {
    ColorStrip(bar.vm, bar.settings, bar.actions, max, square = bar.settings.uiStyle == UiStyle.SUIZO)
}

/** Muestra cuadrada del estilo suizo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SquareSwatch(color: Int, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(width = 32.dp, height = 40.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
            .semantics { contentDescription = "Color ${hexOf(color)}"; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .border(if (selected) 2.dp else 0.dp, if (selected) ink else Color.Transparent)
                .padding(4.dp)
                .background(Color(color)),
        )
    }
}

private val PenWidths = listOf(2f, 3f, 5f)
private val HighlighterWidths = listOf(10f, 14f, 22f)
private val WidthNames = listOf("Grosor fino", "Grosor medio", "Grosor grueso")

/** Tres grosores a un toque, como muestras de línea (del resaltador si está elegido). */
@Composable
internal fun QuickWidths(vm: EditorViewModel, settings: TrazoSettings, update: ((TrazoSettings) -> TrazoSettings) -> Unit) {
    val highlighter = vm.editorTool == EditorTool.HIGHLIGHTER
    val widths = if (highlighter) HighlighterWidths else PenWidths
    val current = if (highlighter) settings.highlighterWidth else settings.penWidth
    val nearest = widths.minBy { abs(it - current) }
    val scheme = MaterialTheme.colorScheme
    widths.forEachIndexed { i, w ->
        val on = w == nearest
        Box(
            Modifier
                .size(width = 36.dp, height = 40.dp)
                .clip(MaterialTheme.shapes.small)
                .background(if (on) scheme.primaryContainer else Color.Transparent)
                .clickable(role = Role.Button) {
                    update { if (highlighter) it.copy(highlighterWidth = w) else it.copy(penWidth = w) }
                    val tool = vm.editorTool
                    if (!highlighter && tool != EditorTool.PEN && tool != EditorTool.SHAPE) vm.selectTool(EditorTool.PEN)
                }
                .semantics { contentDescription = WidthNames[i]; selected = on },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(width = 20.dp, height = (2 + i * 2).dp)
                    .background(if (on) scheme.onPrimaryContainer else scheme.onSurface, MaterialTheme.shapes.extraSmall),
            )
        }
    }
}

/** Gestos, alineado, renglones e insertar patrón, detrás de un solo botón. */
@Composable
private fun Extras(bar: StyledBar) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton(TrazoIcons.Patterns, "Ayudas e insertar", onClick = { open = true }, selected = open, size = 48.dp)
        PanelMenu(open, { open = false }) {
            ToolPanel("Ayudas e insertar") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ModeButtons(bar.settings, bar.update) { open = false; bar.actions.onInsert() }
                }
                Text(
                    "Gestos, auto-alineado, renglones e insertar patrón.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Cambiar de página, zoom y fondo de la hoja. */
@Composable
private fun SheetMenu(bar: StyledBar, expanded: Boolean, onDismiss: () -> Unit) {
    PanelMenu(expanded, onDismiss) {
        Column(Modifier.width(300.dp)) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PageButtons(bar.vm, 48.dp)
                Spacer(Modifier.weight(1f))
                ZoomGroup(bar.vm, bar.actions)
            }
            PaperPanel(bar.vm, bar.settings, bar.update)
        }
    }
}

/** «Hoja 2 / 8 · 100 %»: al tocarla, página, zoom y fondo. */
@Composable
internal fun SheetPill(bar: StyledBar, modifier: Modifier = Modifier) {
    Probe("pill")
    var open by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val dark = bar.settings.uiStyle != UiStyle.PAPEL
    val text = "Hoja ${bar.vm.pageIndex + 1} / ${bar.vm.pageCount} · ${bar.vm.zoomPercent} %"
    Box(modifier) {
        Surface(
            color = if (dark) scheme.inverseSurface.copy(alpha = 0.86f) else scheme.surface,
            contentColor = if (dark) scheme.inverseOnSurface else scheme.onSurfaceVariant,
            shape = bar.settings.uiStyle.menuShape,
            border = if (dark) null else BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Box(
                Modifier
                    .heightIn(min = 40.dp)
                    // Con el lápiz escribiendo (o recién levantado) el toque es de la palma.
                    .clickable(role = Role.Button, onClickLabel = "Hoja y zoom") {
                        if (!bar.vm.isDrawing && SystemClock.uptimeMillis() - bar.vm.lastInkAt > PALM_QUIET_MS) open = true
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
        }
        SheetMenu(bar, open) { open = false }
    }
}

private const val PALM_QUIET_MS = 600L

/** Un texto que abre el mismo panel que la píldora (cabecera y riel). */
@Composable
private fun SheetChip(bar: StyledBar, text: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        Chip(text, "Hoja y zoom: $text", { open = true })
        SheetMenu(bar, open) { open = false }
    }
}

@Composable
private fun PageChip(bar: StyledBar) {
    SheetChip(bar, "hoja ${bar.vm.pageIndex + 1} / ${bar.vm.pageCount}")
}

@Composable
private fun ZoomChip(bar: StyledBar) {
    SheetChip(bar, "${bar.vm.zoomPercent} %")
}

@Composable
private fun Island(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = LocalUiStyle.current.barShape ?: RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

// ------------------------------------------------------------------ distribuciones

/** La parte de arriba de cada distribución. */
@Composable
internal fun StyledTopBar(bar: StyledBar, statusBar: Boolean) {
    Probe("bar")
    val inset = if (statusBar) Modifier.statusBarsPadding() else Modifier
    when (bar.look.barLayout) {
        BarLayout.BAR -> LineBar(bar, inset)
        BarLayout.RAIL -> RailHeader(bar, inset)
        BarLayout.CARD -> CardHeader(bar, inset)
        BarLayout.ISLANDS -> IslandsHeader(bar, inset)
    }
}

/** Barra de una línea (Papel y Suizo); si no entra entera, las herramientas bajan a una segunda fila. */
@Composable
private fun LineBar(bar: StyledBar, inset: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val swiss = bar.settings.uiStyle == UiStyle.SUIZO
    Surface(color = scheme.surface) {
        BoxWithConstraints(inset) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val size = bar.settings.toolbarButtonSize.dp
            val wide = maxWidth.value >= maxOf(ToolbarPreferences.SINGLE_ROW_MIN_WIDTH_DP * scale, 800f + 6 * size)
            // Con nombres: desde el ancho de la Tab S11 apaisada; con letra grande, íconos.
            val names = bar.look.toolNames && maxWidth.value >= (if (wide) 1180f else 760f) * scale
            val tools: @Composable () -> Unit = {
                if (names) Tools(bar) { _, label, selected, onClick, onLongClick -> NamedTool(label, selected, onClick, onLongClick) }
                else if (swiss) Tools(bar)
                else Surface(color = scheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.padding(2.dp)) { Tools(bar) }
                }
            }
            val middle: @Composable () -> Unit = {
                tools()
                BarDivider()
                Colors(bar, max = if (names) 4 else Int.MAX_VALUE)
                BarDivider()
                QuickWidths(bar.vm, bar.settings, bar.update)
                Extras(bar)
            }
            val end: @Composable () -> Unit = {
                History(bar)
                AiChip(bar)
                ToolButton(TrazoIcons.Pages, "Páginas", onClick = bar.actions.onPages, selected = bar.actions.pagesOpen, size = 48.dp)
                Menu(bar)
            }
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    bar.handle()
                    Back(bar)
                    // El título se achica para que lo demás entre.
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Title(bar, Modifier.weight(1f, fill = false))
                    }
                    if (wide) middle()
                    end()
                }
                if (!wide) Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { middle() }
                HorizontalDivider(thickness = if (swiss) 2.dp else 1.dp, color = if (swiss) scheme.onSurface else scheme.outlineVariant)
            }
        }
    }
}

/** Herramienta escrita con su nombre (Suizo); la descripción es la misma que con ícono. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NamedTool(label: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .height(48.dp)
            .background(if (selected) scheme.primary else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
            .semantics(mergeDescendants = true) { contentDescription = label; this.selected = selected }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.substringBefore(':'),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) scheme.onPrimary else scheme.onSurface,
            maxLines = 1,
        )
    }
}

/** Barra fina de Grafito: título y hoja; deshacer, Modo IA, Páginas, zoom y menú. */
@Composable
private fun RailHeader(bar: StyledBar, inset: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surface) {
        Column(inset) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Title(bar, Modifier.weight(1f, fill = false))
                    PageText(bar)
                }
                History(bar)
                AiChip(bar)
                PagesChip(bar)
                ZoomChip(bar)
                Menu(bar)
            }
            HorizontalDivider(color = scheme.outlineVariant)
        }
    }
}

@Composable
private fun PageText(bar: StyledBar) {
    Text(
        "· página ${bar.vm.pageIndex + 1} de ${bar.vm.pageCount}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

/** Riel de Grafito: volver, herramientas, colores y grosores. */
@Composable
internal fun EditorRail(bar: StyledBar) {
    Probe("rail")
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surface, modifier = Modifier.width(72.dp).fillMaxHeight()) {
        Column(
            Modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            bar.handle()
            Back(bar)
            Tools(bar)
            Extras(bar)
            HorizontalDivider(Modifier.width(40.dp).padding(vertical = 4.dp), color = scheme.outlineVariant)
            Colors(bar, max = 4)
            QuickWidths(bar.vm, bar.settings, bar.update)
        }
    }
}

/** Cabecera liviana de Pastel, sobre el escritorio. */
@Composable
private fun CardHeader(bar: StyledBar, inset: Modifier) {
    Row(
        inset.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(18.dp)) { Back(bar) }
        Row(Modifier.weight(1f).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Title(bar, Modifier.weight(1f, fill = false))
            PageChip(bar)
        }
        AiChip(bar)
        PagesChip(bar)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(18.dp)) { Menu(bar) }
    }
}

/** Tarjeta de herramientas de Pastel, abajo y al centro; en ventana angosta usa dos renglones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorCard(bar: StyledBar) {
    Probe("card")
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 8.dp,
        ) {
            FlowRow(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
                val group: @Composable (@Composable () -> Unit) -> Unit = { content ->
                    Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) { content() }
                }
                group { bar.handle(); Tools(bar); BarDivider() }
                group { Colors(bar); BarDivider() }
                group { QuickWidths(bar.vm, bar.settings, bar.update); Extras(bar); BarDivider(); History(bar) }
            }
        }
    }
}

/** Islas de arriba de Flotante: volver y título, herramientas, acciones. */
@Composable
private fun IslandsHeader(bar: StyledBar, inset: Modifier) {
    BoxWithConstraints(inset.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val wide = maxWidth.value >= 1040f * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val nav: @Composable (Modifier) -> Unit = { m ->
            Island(m) {
                Back(bar)
                Title(bar, Modifier.widthIn(max = 180.dp))
            }
        }
        val tools: @Composable (Modifier) -> Unit = { m ->
            Island(m) {
                bar.handle()
                Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())) { Tools(bar) }
                BarDivider()
                History(bar)
            }
        }
        val actions: @Composable (Modifier) -> Unit = { m ->
            Island(m) {
                AiChip(bar)
                PagesChip(bar)
                Menu(bar)
            }
        }
        if (wide) Box(Modifier.fillMaxWidth()) {
            nav(Modifier.align(Alignment.CenterStart))
            tools(Modifier.align(Alignment.Center))
            actions(Modifier.align(Alignment.CenterEnd))
        } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { nav(Modifier) }
                actions(Modifier)
            }
            tools(Modifier)
        }
    }
}

/** Isla vertical de Flotante: colores, grosores y ayudas, a la izquierda de la hoja. */
@Composable
internal fun EditorSideIsland(bar: StyledBar) {
    Probe("island")
    Box(Modifier.fillMaxHeight().padding(start = 12.dp, end = 4.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 6.dp,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).width(52.dp).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Colors(bar)
                HorizontalDivider(Modifier.width(28.dp).padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                QuickWidths(bar.vm, bar.settings, bar.update)
                Extras(bar)
            }
        }
    }
}
