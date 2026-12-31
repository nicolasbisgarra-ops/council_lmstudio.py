package io.trazo.app.ui

import android.widget.Toast
import androidx.compose.foundation.verticalScroll
import io.trazo.core.GeoKind
import io.trazo.core.ParametricGeometry
import io.trazo.core.ParametricShape
import kotlin.math.roundToInt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.trazo.app.data.BarDock
import io.trazo.app.data.EraserMode
import io.trazo.app.data.PaperTone
import io.trazo.app.data.SideButtonAction
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.highlighterInk
import io.trazo.core.Paper
import io.trazo.core.ShapeKind
import io.trazo.core.Brush as InkBrush

/** A qué color se aplica el selector libre. */
sealed interface ColorTarget {
    data object Pen : ColorTarget
    data object Highlighter : ColorTarget
    /** Recolorea los trazos elegidos con el lazo. */
    data object Selection : ColorTarget
    /** Reemplaza un color rápido de la barra (toque largo sobre él). */
    data class Quick(val slot: Int) : ColorTarget
}

/** Paneles de la barra: uno por herramienta con ajustes, más el de la hoja. */
internal enum class BarPanel { PEN, HIGHLIGHTER, ERASER, LASSO, SHAPE, PAPER }

private fun EditorTool.panel(): BarPanel? = when (this) {
    EditorTool.PEN -> BarPanel.PEN
    EditorTool.HIGHLIGHTER -> BarPanel.HIGHLIGHTER
    EditorTool.ERASER -> BarPanel.ERASER
    EditorTool.LASSO -> BarPanel.LASSO
    EditorTool.SHAPE -> BarPanel.SHAPE
    EditorTool.PAN -> null
}

/** Acciones del editor que la barra dispara; el estado vive en [EditorViewModel] y en los ajustes. */
class EditorActions(
    val onBack: () -> Unit,
    val onRename: () -> Unit,
    val onInsert: () -> Unit,
    val onZoom: (Float) -> Unit,
    val onPickColor: (ColorTarget) -> Unit,
    val onQuickColor: (Int) -> Unit,
    val onClearPage: () -> Unit,
    val onDeletePage: () -> Unit,
    val onPdf: () -> Unit,
    val onPng: () -> Unit,
    val onPatterns: () -> Unit,
    val onSettings: () -> Unit,
    /** Abre o cierra el panel de páginas. */
    val onPages: () -> Unit = {},
    val pagesOpen: Boolean = false,
    /** Abre el menú del Modo IA. */
    val onAi: () -> Unit = {},
    val onPractice: () -> Unit = {},
    val onExam: () -> Unit = {},
    val onErrors: () -> Unit = {},
    /** Abre el modo gráfica. */
    val onGraph: () -> Unit = {},
)

/**
 * Barra superior del editor, al estilo de las apps de notas: volver, título y páginas, deshacer y
 * rehacer siempre a mano, herramientas con ícono, colores rápidos, gestos, patrones y zoom.
 * En una sola fila necesita unos 1100 dp (tablet apaisada); por debajo va en dos filas, con las
 * herramientas centradas debajo, en tantos renglones como hagan falta (teléfono).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorTopBar(
    vm: EditorViewModel,
    title: String,
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    actions: EditorActions,
    /** Agarradera para soltar la barra o llevarla a otro borde. */
    handle: (@Composable () -> Unit)? = null,
    /** Pegada arriba (deja lugar a la barra de estado) o abajo (a la de navegación). */
    atTop: Boolean = true,
) {
    var panel by remember { mutableStateOf<BarPanel?>(null) }
    val scheme = MaterialTheme.colorScheme
    Probe("bar")
    Surface(color = scheme.surfaceContainer, shadowElevation = 3.dp, shape = edgeBarShape(LocalUiStyle.current, atTop)) {
        BoxWithConstraints(if (atTop) Modifier.statusBarsPadding() else Modifier.navigationBarsPadding()) {
            val layout = ToolbarPreferences.layoutForWidth(maxWidth.value, androidx.compose.ui.platform.LocalDensity.current.fontScale)
            val compact = layout != ToolbarLayoutMode.WIDE_SINGLE_ROW
            val tablet = layout == ToolbarLayoutMode.TABLET_COMPACT
            val chromeButtonSize = ToolbarPreferences.chromeButtonSizeDp(layout).dp
            val nav: @Composable () -> Unit = {
                NavGroup(vm, title, actions, Modifier.widthIn(max = if (compact) 400.dp else 240.dp), chromeButtonSize)
            }
            val history: @Composable () -> Unit = {
                UndoButton(vm, chromeButtonSize)
                RedoButton(vm, chromeButtonSize)
                ToolButton(AiStarsIcon, "Modo IA", onClick = actions.onAi, tint = Color.Unspecified, size = chromeButtonSize)
            }
            // Mantener los grupos completos deja el rail inferior desplazable sin cortar acciones.
            val drawGroup: @Composable () -> Unit = {
                ToolsGroup(vm, settings, update, actions, panel) { panel = it }
            }
            // Grupo aparte: en teléfono baja de renglón entero y no empuja «Insertar patrón» fuera del borde.
            val modeGroup: @Composable () -> Unit = { ModeButtons(settings, update, actions.onInsert) }
            val colorGroup: @Composable () -> Unit = { ColorStrip(vm, settings, actions) }
            val viewGroup: @Composable () -> Unit = {
                ZoomGroup(vm, actions)
                Box {
                    ToolButton(TrazoIcons.Paper, "Hoja", onClick = { panel = BarPanel.PAPER }, selected = panel == BarPanel.PAPER)
                    PanelMenu(panel == BarPanel.PAPER, { panel = null }) { PaperPanel(vm, settings, update) }
                }
            }
            val groups = listOf(drawGroup, modeGroup, colorGroup, viewGroup)
            if (compact) {
                Column {
                    Row(Modifier.fillMaxWidth().heightIn(min = if (tablet) 56.dp else 52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        handle?.invoke()
                        Box(Modifier.weight(1f)) { nav() }
                        // En teléfono los tres controles de historial pasan al rail desplazable:
                        // así las cuatro acciones de navegación no estrangulan el título.
                        if (tablet) history()
                        EditorMenu(vm, actions, chromeButtonSize)
                    }
                    // Tableta: una fila deslizable. Teléfono: cada grupo baja de renglón entero, así
                    // ninguna acción (la paleta, insertar patrón) queda escondida fuera de la pantalla.
                    val railModifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 4.dp)
                    val rail: @Composable () -> Unit = {
                        if (!tablet) {
                            Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) { history() }
                        }
                        groups.forEach { group ->
                            Row(Modifier.heightIn(min = if (tablet) 52.dp else 44.dp), verticalAlignment = Alignment.CenterVertically) { group() }
                        }
                    }
                    // En pantallas bajas (teléfono acostado) la barra no crece: la hoja necesita el alto.
                    val wrap = !tablet && androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 600
                    if (!wrap) Row(
                        railModifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(if (tablet) 16.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { rail() } else FlowRow(
                        railModifier,
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) { rail() }
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    handle?.invoke()
                    nav()
                    history()
                    BarDivider()
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        groups.forEachIndexed { i, group ->
                            if (i > 0) BarDivider()
                            group()
                        }
                    }
                    EditorMenu(vm, actions, chromeButtonSize)
                }
            }
        }
    }
}

// Deshacer y rehacer leen el historial cada trazo: solo ellos se recomponen, y solo si cambia.
@Composable
internal fun UndoButton(vm: EditorViewModel, size: Dp = 40.dp) {
    val enabled by remember(vm) { derivedStateOf { vm.canUndo } }
    ToolButton(TrazoIcons.Undo, "Deshacer", onClick = vm::undo, enabled = enabled, size = size)
}

@Composable
internal fun RedoButton(vm: EditorViewModel, size: Dp = 40.dp) {
    val enabled by remember(vm) { derivedStateOf { vm.canRedo } }
    ToolButton(TrazoIcons.Redo, "Rehacer", onClick = vm::redo, enabled = enabled, size = size)
}

@Composable
private fun NavGroup(vm: EditorViewModel, title: String, actions: EditorActions, modifier: Modifier = Modifier, buttonSize: Dp = 40.dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ToolButton(Icons.AutoMirrored.Filled.ArrowBack, "Volver", onClick = actions.onBack, size = buttonSize)
        ToolButton(TrazoIcons.Pages, "Páginas", onClick = actions.onPages, selected = actions.pagesOpen, size = buttonSize)
        Column(
            Modifier
                .weight(1f, fill = false)
                .padding(horizontal = 6.dp)
                .clickable(role = Role.Button, onClickLabel = "Renombrar", onClick = actions.onRename),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "Página ${vm.pageIndex + 1} de ${vm.pageCount}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        PageButtons(vm, buttonSize)
    }
}

/** Página anterior y siguiente (o nueva, si es la última). */
@Composable
internal fun PageButtons(vm: EditorViewModel, size: Dp) {
    ToolButton(
        Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Página anterior",
        onClick = { vm.goToPage(vm.pageIndex - 1) }, enabled = vm.pageIndex > 0, size = size,
    )
    if (vm.pageIndex < vm.pageCount - 1) {
        ToolButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Página siguiente", onClick = { vm.goToPage(vm.pageIndex + 1) }, size = size)
    } else {
        ToolButton(Icons.Filled.Add, "Nueva página", onClick = { vm.addPage() }, size = size)
    }
}

/** Gestos, auto-alineado, renglones e insertar patrón. */
@Composable
internal fun ModeButtons(settings: TrazoSettings, update: ((TrazoSettings) -> TrazoSettings) -> Unit, onInsert: () -> Unit) {
    ToolButton(
        TrazoIcons.Wand, if (settings.gesturesEnabled) "Gestos activados" else "Gestos desactivados",
        onClick = { update { it.copy(gesturesEnabled = !it.gesturesEnabled) } },
        selected = settings.gesturesEnabled,
    )
    ToolButton(
        TrazoIcons.Align, if (settings.autoAlign) "Auto-alineado activado" else "Auto-alineado desactivado",
        onClick = { update { it.copy(autoAlign = !it.autoAlign) } },
        selected = settings.autoAlign,
    )
    RowsWheel(settings.rows, onChange = { n -> update { it.copy(rows = n) } })
    ToolButton(TrazoIcons.Patterns, "Insertar patrón", onClick = onInsert)
}

/** Pluma, resaltador, goma, lazo, formas y mano. Tocar la herramienta elegida abre sus ajustes. */
@Composable
private fun ToolsGroup(
    vm: EditorViewModel,
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    actions: EditorActions,
    panel: BarPanel?,
    setPanel: (BarPanel?) -> Unit,
) {
    toolItems(vm, settings, update, actions, panel, setPanel).forEach { it() }
}

/** Cómo se dibuja el botón de una herramienta; los estilos con nombres usan otro. */
internal typealias ToolItemButton = @Composable (
    icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit,
) -> Unit

/** Cada herramienta de [ToolsGroup] por separado, en el orden elegido en Preferencias. */
internal fun toolItems(
    vm: EditorViewModel,
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    actions: EditorActions,
    panel: BarPanel?,
    setPanel: (BarPanel?) -> Unit,
    button: ToolItemButton? = null,
): List<@Composable () -> Unit> {
    val tools = listOf(
        Triple(EditorTool.PEN, TrazoIcons.Pen, "Pluma"),
        Triple(EditorTool.HIGHLIGHTER, TrazoIcons.Highlighter, "Resaltador"),
        Triple(EditorTool.ERASER, TrazoIcons.Eraser, "Goma"),
        Triple(EditorTool.LASSO, TrazoIcons.Lasso, "Lazo"),
        Triple(EditorTool.SHAPE, TrazoIcons.Shapes, "Formas"),
        Triple(EditorTool.PAN, TrazoIcons.Pan, "Mano: desplazar la hoja"),
    )
    return settings.toolbarTools.mapNotNull { wanted -> tools.firstOrNull { it.first == wanted } }.map { (tool, icon, label) ->
        val own = tool.panel()
        val item: @Composable () -> Unit = { Box {
            val onClick = { if (vm.editorTool == tool && own != null) setPanel(own) else vm.selectTool(tool) }
            val onLongClick = { vm.selectTool(tool); if (own != null) setPanel(own) }
            if (button != null) button(icon, label, vm.editorTool == tool, onClick, onLongClick)
            else ToolButton(
                icon, label, onClick = onClick, onLongClick = onLongClick,
                selected = vm.editorTool == tool,
                size = settings.toolbarButtonSize.dp.dp,
            )
            if (own != null) {
                PanelMenu(panel == own, { setPanel(null) }) {
                    when (own) {
                        BarPanel.PEN -> PenPanel(settings, update, actions)
                        BarPanel.HIGHLIGHTER -> HighlighterPanel(settings, update, actions)
                        BarPanel.ERASER -> EraserPanel(settings, update, onClear = { setPanel(null); actions.onClearPage() })
                        BarPanel.LASSO -> LassoPanel(
                            onSelectAll = { setPanel(null); vm.selectAll() },
                            canPaste = vm.canPaste,
                            onPaste = { setPanel(null); vm.pasteInView() },
                        )
                        BarPanel.SHAPE -> ShapePanel(settings, update, onInsert = { k -> setPanel(null); vm.insertParametric(k) })
                        BarPanel.PAPER -> Unit
                    }
                }
            }
        } }
        item
    }
}

@Composable
internal fun PanelMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = LocalUiStyle.current.menuShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) { content() }
}

/** Colores rápidos: tocar elige (o recolorea la selección); mantener apretado cambia ese color. */
@Composable
internal fun ColorStrip(
    vm: EditorViewModel,
    settings: TrazoSettings,
    actions: EditorActions,
    max: Int = Int.MAX_VALUE,
    square: Boolean = false,
) {
    val highlighter = vm.editorTool == EditorTool.HIGHLIGHTER
    val colors = if (highlighter) HighlighterPalette.take(settings.quickColors.size) else settings.quickColors
    val current = if (highlighter) settings.highlighterColor else settings.penColor
    colors.take(max).forEachIndexed { i, c ->
        val onLong = if (highlighter) null else ({ actions.onPickColor(ColorTarget.Quick(i)) })
        if (square) SquareSwatch(c, c == current, { actions.onQuickColor(c) }, onLong)
        else ColorDot(c, selected = c == current, onClick = { actions.onQuickColor(c) }, size = 22.dp, onLongClick = onLong)
    }
    RainbowDot(
        onClick = { actions.onPickColor(if (highlighter) ColorTarget.Highlighter else ColorTarget.Pen) },
        size = 22.dp,
        description = "Otro color",
    )
}

@Composable
internal fun ZoomGroup(vm: EditorViewModel, actions: EditorActions) {
    ToolButton(TrazoIcons.ZoomOut, "Alejar", onClick = { actions.onZoom(1f / 1.25f) }, size = 36.dp)
    Box(
        Modifier
            .heightIn(min = 36.dp)
            .widthIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = vm::fitToPage)
            .semantics { contentDescription = "Zoom ${vm.zoomPercent} %. Ajustar a la página" },
        contentAlignment = Alignment.Center,
    ) {
        Text("${vm.zoomPercent} %", style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
    ToolButton(TrazoIcons.ZoomIn, "Acercar", onClick = { actions.onZoom(1.25f) }, size = 36.dp)
}

// ------------------------------------------------------------------ paneles

private val PenBrushes = listOf(
    InkBrush.PEN to "Pluma",
    InkBrush.BALLPOINT to "Bolígrafo",
    InkBrush.CALLIGRAPHY to "Caligrafía",
    InkBrush.PENCIL to "Lápiz",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PenPanel(settings: TrazoSettings, update: ((TrazoSettings) -> TrazoSettings) -> Unit, actions: EditorActions) {
    ToolPanel("Pluma") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PenBrushes.forEach { (b, label) ->
                ChoiceChip(label, settings.brush == b, onClick = { update { it.copy(brush = b) } })
            }
        }
        // Colores antes que el grosor: en pantallas bajas (teléfono acostado) el menú corta lo último.
        SectionLabel("Color")
        ColorGrid(PenPalette, settings.penColor, onPick = { c -> update { it.copy(penColor = c) } }, onCustom = { actions.onPickColor(ColorTarget.Pen) })
        BrushSample(settings.brush, settings.penColor, settings.penWidth, Modifier.fillMaxWidth().height(40.dp))
        LabeledSlider(
            "Grosor", "%.1f".format(settings.penWidth), settings.penWidth, 1f..12f,
            onChange = { w -> update { it.copy(penWidth = (w * 2f).toInt() / 2f) } },
        )
    }
}

@Composable
private fun HighlighterPanel(settings: TrazoSettings, update: ((TrazoSettings) -> TrazoSettings) -> Unit, actions: EditorActions) {
    ToolPanel("Resaltador") {
        SectionLabel("Color")
        ColorGrid(
            HighlighterPalette, settings.highlighterColor,
            onPick = { c -> update { it.copy(highlighterColor = c) } },
            onCustom = { actions.onPickColor(ColorTarget.Highlighter) },
        )
        BrushSample(InkBrush.HIGHLIGHTER, settings.highlighterInk(), settings.highlighterWidth, Modifier.fillMaxWidth().height(40.dp))
        LabeledSlider(
            "Grosor", "%.0f".format(settings.highlighterWidth), settings.highlighterWidth, 6f..30f,
            onChange = { w -> update { it.copy(highlighterWidth = w.toInt().toFloat()) } },
        )
        LabeledSlider(
            "Opacidad", "${settings.highlighterOpacity} %", settings.highlighterOpacity.toFloat(), 10f..90f,
            onChange = { o -> update { it.copy(highlighterOpacity = o.toInt()) } },
        )
        Hint("El resaltador queda siempre debajo de la tinta, también mientras lo pasás, y al repasar no se oscurece. Nunca se toma como gesto.")
    }
}

@Composable
private fun EraserPanel(settings: TrazoSettings, update: ((TrazoSettings) -> TrazoSettings) -> Unit, onClear: () -> Unit) {
    ToolPanel("Goma") {
        ChoiceRow(EraserMode.entries, settings.eraserMode, { it.label }, { m -> update { it.copy(eraserMode = m) } })
        Hint(
            if (settings.eraserMode == EraserMode.AREA) "Área: borra solo lo que toca, y parte los trazos."
            else "Trazo: cada trazo que tocás se borra entero.",
        )
        LabeledSlider(
            "Tamaño", "${settings.eraserRadiusDp.toInt()} dp", settings.eraserRadiusDp, 4f..40f,
            onChange = { r -> update { it.copy(eraserRadiusDp = r.toInt().toFloat()) } },
        )
        SectionLabel("Botón lateral del lápiz")
        ChoiceRow(SideButtonAction.entries, settings.sideButton, { it.label }, { a -> update { it.copy(sideButton = a) } })
        Hint("Mantené apretado el botón del S Pen para borrar sin cambiar de herramienta; al soltarlo seguís escribiendo. El extremo goma del lápiz también borra.")
        TextButton(onClick = onClear) {
            Icon(Icons.Filled.Delete, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Borrar toda la página")
        }
    }
}

@Composable
private fun LassoPanel(onSelectAll: () -> Unit, canPaste: Boolean, onPaste: () -> Unit) {
    ToolPanel("Lazo") {
        Hint("Rodeá trazos para elegirlos. Después arrastralos, cambiales el tamaño desde la esquina o usá el menú que aparece debajo.")
        TextButton(onClick = onSelectAll) {
            Icon(TrazoIcons.SelectAll, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Seleccionar todo")
        }
        TextButton(onClick = onPaste, enabled = canPaste) {
            Icon(TrazoIcons.Paste, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Pegar")
        }
        Hint("También podés mantener el lazo apretado en un lugar vacío para pegar ahí, en esta hoja o en otra.")
    }
}

private val ShapeOptions = listOf(
    Triple(ShapeKind.LINE, TrazoIcons.ShapeLine, "Línea"),
    Triple(ShapeKind.ARROW, TrazoIcons.ShapeArrow, "Flecha"),
    Triple(ShapeKind.RECTANGLE, TrazoIcons.ShapeRect, "Rectángulo"),
    Triple(ShapeKind.ELLIPSE, TrazoIcons.ShapeEllipse, "Elipse"),
    Triple(ShapeKind.TRIANGLE, TrazoIcons.ShapeTriangle, "Triángulo"),
    Triple(ShapeKind.AXES, TrazoIcons.ShapeAxes, "Ejes"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShapePanel(
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    onInsert: (GeoKind) -> Unit,
) {
    ToolPanel("Formas") {
        SectionLabel("Trazar a mano")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ShapeOptions.forEach { (kind, icon, label) ->
                ChoiceChip(
                    label, settings.shape == kind, onClick = { update { it.copy(shape = kind) } },
                    leading = { Icon(icon, null, Modifier.size(18.dp)) },
                )
            }
        }
        Hint("Arrastrá desde un extremo hasta el otro. Usan el color y el grosor de la pluma.")
        SectionLabel("Dinámicas (medidas editables)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GeoKind.entries.filter { it != GeoKind.FREEFORM }.forEach { kind ->
                ChoiceChip(geoKindName(kind), false, onClick = { onInsert(kind) })
            }
        }
        Hint("Se insertan en el centro. Tocá una para cambiar ancho, alto, profundidad o giro; el lazo también las elige.")
    }
}

fun geoKindName(kind: GeoKind): String = when (kind) {
    GeoKind.CIRCLE -> "Círculo"
    GeoKind.ELLIPSE -> "Elipse"
    GeoKind.RECTANGLE -> "Rectángulo"
    GeoKind.SQUARE -> "Cuadrado"
    GeoKind.ROUNDED_RECTANGLE -> "Rect. redondeado"
    GeoKind.CAPSULE -> "Cápsula"
    GeoKind.TRIANGLE -> "Triángulo"
    GeoKind.DIAMOND -> "Rombo"
    GeoKind.HEXAGON -> "Hexágono"
    GeoKind.PENTAGON -> "Pentágono"
    GeoKind.PARALLELOGRAM -> "Paralelogramo"
    GeoKind.AXES_R2 -> "Ejes R²"
    GeoKind.AXES_R3 -> "Ejes R³"
    GeoKind.CUBOID -> "Cubo"
    GeoKind.CYLINDER -> "Cilindro"
    GeoKind.CONE -> "Cono"
    GeoKind.SPHERE -> "Esfera"
    GeoKind.VECTOR -> "Vector"
    GeoKind.OCTAGON -> "Octógono"
    GeoKind.TRAPEZOID -> "Trapecio"
    GeoKind.STAR_5 -> "Estrella"
    GeoKind.SEMICIRCLE -> "Semicírculo"
    GeoKind.ARC -> "Arco"
    GeoKind.DOUBLE_ARROW -> "Flecha doble"
    GeoKind.FREEFORM -> "Forma libre"
}

/** Tarjeta para editar la forma dinámica elegida: cada medida por separado, en vivo y deshacible en un paso. */
@Composable
fun ShapeInspector(vm: EditorViewModel, shape: ParametricShape, modifier: Modifier = Modifier) {
    val uniform = shape.kind == GeoKind.CIRCLE || shape.kind == GeoKind.SQUARE || shape.kind == GeoKind.SPHERE
    val hasDepth = shape.kind == GeoKind.CUBOID || shape.kind == GeoKind.AXES_R3
    val range = ParametricGeometry.MIN_SIZE..600f
    val done = { vm.commitShapeEdit() }
    Surface(
        shape = LocalUiStyle.current.menuShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 420.dp),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).heightIn(max = 360.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(shape.displayName ?: geoKindName(shape.kind), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                ToolButton(TrazoIcons.Duplicate, "Duplicar", onClick = vm::duplicateShape)
                ToolButton(Icons.Filled.Delete, "Eliminar", onClick = vm::deleteShape)
                ToolButton(Icons.Filled.Close, "Listo", onClick = vm::clearShapeSelection)
            }
            fun units(v: Float) = "${v.roundToInt()}"
            if (uniform) {
                LabeledSlider("Tamaño", units(shape.width), shape.width, range, { vm.setShapeDimension("x", it) }, onChangeFinished = done)
            } else {
                LabeledSlider("Ancho (X)", units(shape.width), shape.width, range, { vm.setShapeDimension("x", it) }, onChangeFinished = done)
                LabeledSlider("Alto (Z)", units(shape.height), shape.height, range, { vm.setShapeDimension("z", it) }, onChangeFinished = done)
            }
            if (hasDepth) {
                LabeledSlider("Profundidad (Y)", units(shape.depth), shape.depth, range, { vm.setShapeDimension("y", it) }, onChangeFinished = done)
            }
            if (shape.kind == GeoKind.ROUNDED_RECTANGLE) {
                val maxR = (minOf(shape.width, shape.height) / 2f).coerceAtLeast(1f)
                LabeledSlider("Radio de esquina", units(shape.cornerRadius), shape.cornerRadius, 0f..maxR, { vm.setShapeDimension("r", it) }, onChangeFinished = done)
            }
            if (!shape.kind.isProjected) {
                LabeledSlider("Giro", "${shape.rotationDegrees.roundToInt()}°", shape.rotationDegrees, -180f..180f, { vm.setShapeRotation(it) }, onChangeFinished = done)
            }
            TextButton(onClick = vm::convertShapeToInk) { Text("Convertir en tinta") }
        }
    }
}

@Composable
internal fun PaperPanel(vm: EditorViewModel, settings: TrazoSettings, update: ((TrazoSettings) -> TrazoSettings) -> Unit) {
    ToolPanel("Hoja") {
        SectionLabel("Fondo de este cuaderno")
        ChoiceRow(Paper.entries, vm.paper, ::paperName, vm::setPaper)
        SectionLabel("Tono")
        ChoiceRow(PaperTone.entries, settings.paperTone, { it.label }, { t -> update { it.copy(paperTone = t) } })
        Hint("En hoja oscura las tintas oscuras se ven claras; el color guardado no cambia.")
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ------------------------------------------------------------------ menú

@Composable
internal fun EditorMenu(vm: EditorViewModel, actions: EditorActions, buttonSize: Dp = 40.dp) {
    var open by remember { mutableStateOf(false) }
    fun item(text: String, icon: ImageVector?, enabled: Boolean = true, action: () -> Unit): @Composable () -> Unit = {
        DropdownMenuItem(
            text = { Text(text) },
            leadingIcon = icon?.let { { Icon(it, null, Modifier.size(20.dp)) } },
            enabled = enabled,
            onClick = { open = false; action() },
        )
    }
    Box {
        ToolButton(Icons.Filled.MoreVert, "Más opciones", onClick = { open = true }, size = buttonSize)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = LocalUiStyle.current.menuShape) {
            item("Nueva página", TrazoIcons.Pages, action = vm::addPage)()
            item("Duplicar página", TrazoIcons.Duplicate, action = vm::duplicatePage)()
            item("Mover página antes", Icons.AutoMirrored.Filled.KeyboardArrowLeft, vm.pageIndex > 0) { vm.movePage(-1) }()
            item("Mover página después", Icons.AutoMirrored.Filled.KeyboardArrowRight, vm.pageIndex < vm.pageCount - 1) { vm.movePage(1) }()
            item("Eliminar página…", Icons.Filled.Delete, vm.pageCount > 1, actions.onDeletePage)()
            HorizontalDivider()
            item("Seleccionar todo", TrazoIcons.SelectAll, action = vm::selectAll)()
            item("Borrar toda la página", TrazoIcons.Eraser, !vm.pageIsEmpty, actions.onClearPage)()
            item("Ajustar a la página", TrazoIcons.Fit, action = vm::fitToPage)()
            item("Modo gráfica", null, action = actions.onGraph)()
            val rk = vm.rulerKind
            item(if (rk == io.trazo.core.Ruler.Kind.RULER) "Quitar regla" else "Regla", null) {
                vm.toggleRuler(io.trazo.core.Ruler.Kind.RULER)
            }()
            item(if (rk == io.trazo.core.Ruler.Kind.PROTRACTOR) "Quitar transportador" else "Transportador", null) {
                vm.toggleRuler(io.trazo.core.Ruler.Kind.PROTRACTOR)
            }()
            HorizontalDivider()
            item("Exportar cuaderno como PDF…", TrazoIcons.Export, action = actions.onPdf)()
            item("Exportar página como PNG…", TrazoIcons.Export, action = actions.onPng)()
            HorizontalDivider()
            item("Biblioteca de patrones", TrazoIcons.Patterns, action = actions.onPatterns)()
            item("Preferencias", Icons.Filled.Settings, action = actions.onSettings)()
            HorizontalDivider()
            item("Hoja de errores", null, action = actions.onErrors)()
            item("Practicar errores frecuentes", null, action = actions.onPractice)()
            item("Modo examen", null, action = actions.onExam)()
        }
    }
}

// ------------------------------------------------------------------ selección

/**
 * Barra de la selección: quitar, girar, tamaño, duplicar, copiar, calcular, color y borrar. Abajo o
 * arriba va en una fila; a un costado, en columna; suelta, en un cuadrado de 4 columnas.
 */
@Composable
fun SelectionPill(
    vm: EditorViewModel,
    onCustomColor: () -> Unit,
    modifier: Modifier = Modifier,
    dock: BarDock = BarDock.BOTTOM,
    handle: (@Composable () -> Unit)? = null,
) {
    var colors by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val items = listOf<@Composable () -> Unit>(
        { ToolButton(Icons.Filled.Close, "Quitar selección", onClick = { vm.controller.clearSelection() }) },
        {
            ToolButton(
                TrazoIcons.Rotate, "Girar −15°", onClick = { vm.controller.rotateSelection(-15f) },
                modifier = Modifier.graphicsLayer(scaleX = -1f),
            )
        },
        { ToolButton(TrazoIcons.Rotate, "Girar +15°", onClick = { vm.controller.rotateSelection(15f) }) },
        { ToolButton(TrazoIcons.Shrink, "Achicar", onClick = { vm.controller.scaleSelection(0.85f) }) },
        { ToolButton(TrazoIcons.Grow, "Agrandar", onClick = { vm.controller.scaleSelection(1.15f) }) },
        { ToolButton(TrazoIcons.Duplicate, "Duplicar", onClick = vm::duplicateSelection) },
        {
            ToolButton(TrazoIcons.Copy, "Copiar", onClick = {
                vm.copySelection { Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show() }
            })
        },
        {
            ToolButton(TrazoIcons.Calculate, "Calcular", onClick = {
                vm.calculateSelection()?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            })
        },
        {
            Box {
                ToolButton(TrazoIcons.Palette, "Color de la selección", onClick = { colors = true }, selected = colors)
                PanelMenu(colors, { colors = false }) {
                    ToolPanel("Color de la selección") {
                        ColorGrid(
                            PenPalette, selected = vm.selectionColor ?: 0,
                            onPick = { c -> vm.recolorSelection(c); colors = false },
                            onCustom = { colors = false; onCustomColor() },
                        )
                    }
                }
            }
        },
        { ToolButton(Icons.Filled.Delete, "Borrar selección", onClick = { vm.controller.deleteSelection() }) },
    )
    Surface(
        shape = LocalUiStyle.current.barShape ?: RoundedCornerShape(if (dock == BarDock.FREE) 20.dp else 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        when (dock) {
            BarDock.TOP, BarDock.BOTTOM -> Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                handle?.invoke()
                items.first()()
                BarDivider()
                items.drop(1).forEach { it() }
            }
            BarDock.LEFT, BarDock.RIGHT -> Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                handle?.invoke()
                items.forEach { it() }
            }
            BarDock.FREE -> Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                handle?.invoke()
                items.chunked(4).forEach { row ->
                    Row { row.forEach { item -> Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { item() } } }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ barra compacta

/**
 * La barra suelta (o pegada a un costado): arriba la agarradera y 4 colores; debajo los mismos botones
 * que la barra superior, en el mismo orden, en [columns] columnas.
 */
@Composable
fun CompactToolbar(
    vm: EditorViewModel,
    settings: TrazoSettings,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    actions: EditorActions,
    columns: Int,
    handle: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var panel by remember { mutableStateOf<BarPanel?>(null) }
    val highlighter = vm.editorTool == EditorTool.HIGHLIGHTER
    val colors = (if (highlighter) HighlighterPalette else settings.quickColors).take(4)
    val current = if (highlighter) settings.highlighterColor else settings.penColor
    val items = buildList<@Composable () -> Unit> {
        add { ToolButton(Icons.AutoMirrored.Filled.ArrowBack, "Volver", onClick = actions.onBack) }
        add { ToolButton(TrazoIcons.Pages, "Páginas (${vm.pageIndex + 1}/${vm.pageCount})", onClick = actions.onPages, selected = actions.pagesOpen) }
        add {
            ToolButton(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Página anterior",
                onClick = { vm.goToPage(vm.pageIndex - 1) }, enabled = vm.pageIndex > 0,
            )
        }
        add {
            if (vm.pageIndex < vm.pageCount - 1) {
                ToolButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Página siguiente", onClick = { vm.goToPage(vm.pageIndex + 1) })
            } else {
                ToolButton(Icons.Filled.Add, "Nueva página", onClick = { vm.addPage() })
            }
        }
        add { UndoButton(vm) }
        add { RedoButton(vm) }
        add { ToolButton(AiStarsIcon, "Modo IA", onClick = actions.onAi, tint = Color.Unspecified) }
        addAll(toolItems(vm, settings, update, actions, panel, { panel = it }))
        add {
            ToolButton(
                TrazoIcons.Wand, if (settings.gesturesEnabled) "Gestos activados" else "Gestos desactivados",
                onClick = { update { it.copy(gesturesEnabled = !it.gesturesEnabled) } },
                selected = settings.gesturesEnabled,
            )
        }
        add {
            ToolButton(
                TrazoIcons.Align, if (settings.autoAlign) "Auto-alineado activado" else "Auto-alineado desactivado",
                onClick = { update { it.copy(autoAlign = !it.autoAlign) } },
                selected = settings.autoAlign,
            )
        }
        add { RowsWheel(settings.rows, onChange = { n -> update { it.copy(rows = n) } }) }
        add { ToolButton(TrazoIcons.Patterns, "Insertar patrón", onClick = actions.onInsert) }
        add {
            RainbowDot(
                onClick = { actions.onPickColor(if (highlighter) ColorTarget.Highlighter else ColorTarget.Pen) },
                size = 26.dp,
                description = "Otro color",
            )
        }
        add { ToolButton(TrazoIcons.ZoomOut, "Alejar", onClick = { actions.onZoom(1f / 1.25f) }) }
        add { ToolButton(TrazoIcons.Fit, "Zoom ${vm.zoomPercent} %. Ajustar a la página", onClick = vm::fitToPage) }
        add { ToolButton(TrazoIcons.ZoomIn, "Acercar", onClick = { actions.onZoom(1.25f) }) }
        add {
            Box {
                ToolButton(TrazoIcons.Paper, "Hoja", onClick = { panel = BarPanel.PAPER }, selected = panel == BarPanel.PAPER)
                PanelMenu(panel == BarPanel.PAPER, { panel = null }) { PaperPanel(vm, settings, update) }
            }
        }
        add { EditorMenu(vm, actions) }
    }
    Surface(
        shape = LocalUiStyle.current.barShape ?: RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 8.dp,
        modifier = modifier.width((columns * 44 + 12).dp),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            handle()
            colors.withIndex().chunked(columns).forEach { row ->
                Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (i, c) ->
                        ColorDot(
                            c,
                            selected = c == current,
                            onClick = { actions.onQuickColor(c) },
                            size = 24.dp,
                            onLongClick = if (highlighter) null else ({ actions.onPickColor(ColorTarget.Quick(i)) }),
                        )
                    }
                }
            }
            items.chunked(columns).forEach { row ->
                Row {
                    row.forEach { item -> Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { item() } }
                    repeat(columns - row.size) { Spacer(Modifier.size(44.dp)) }
                }
            }
        }
    }
}
