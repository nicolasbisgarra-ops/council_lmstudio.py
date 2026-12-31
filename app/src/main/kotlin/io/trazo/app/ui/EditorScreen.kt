@file:OptIn(ExperimentalMaterial3Api::class)

package io.trazo.app.ui

import android.app.Application
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import io.trazo.app.data.BarDock
import io.trazo.app.data.UiStyle
import io.trazo.app.ink.InkCanvasView
import io.trazo.app.trazo
import io.trazo.core.InkEvent
import io.trazo.core.InkPattern
import io.trazo.core.InkStroke
import io.trazo.core.Paper
import kotlinx.coroutines.launch

/** La vista de tinta en pantalla, para los botones de zoom de la barra. */
private class CanvasRef { var view: InkCanvasView? = null }

@Composable
fun EditorScreen(
    notebookId: String,
    /** Hoja a abrir; null = la última abierta. */
    startPage: Int? = null,
    onBack: () -> Unit,
    onPatterns: () -> Unit,
    onSettings: () -> Unit,
    onTeachNewPattern: (List<InkStroke>) -> Unit,
    /** Abre las preferencias directo en la página del Modo IA. */
    onAiSettings: () -> Unit = onSettings,
    onPractice: () -> Unit = {},
    onExam: () -> Unit = {},
    onErrors: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val vm: EditorViewModel = viewModel(key = "editor-$notebookId") { EditorViewModel(app, notebookId, startPage = startPage) }
    val store = app.trazo.settings
    val settings by store.settings.collectAsState()
    val patterns by app.trazo.repository.patterns.collectAsState()
    val study by app.trazo.study.state.collectAsState()
    val enabledPatterns = remember(patterns) { patterns.filter { it.enabled } }
    val density = LocalDensity.current.density
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val canvas = remember { CanvasRef() }
    var canvasSize by remember { mutableStateOf(0 to 0) }
    var showInsert by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    // Página por borrar (pide confirmación): la actual desde el menú o cualquiera desde el panel.
    var deletePageAt by remember { mutableStateOf<Int?>(null) }
    // Each editor starts minimized; an explicit choice survives configuration restoration.
    var pagesOpen by rememberSaveable { mutableStateOf(false) }
    var aiMenu by rememberSaveable { mutableStateOf(false) }
    var graphOpen by rememberSaveable { mutableStateOf(false) }
    // Exportar con marcas de la IA: se pregunta solo a quien usa el Modo IA. true = PDF, false = PNG.
    var exportAsk by remember { mutableStateOf<Boolean?>(null) }
    var exportAi by rememberSaveable { mutableStateOf(false) }
    // PDF para entregar: hoja blanca, sin marcas IA ni hojas vacías, con pie (ver HandIn).
    var exportClean by rememberSaveable { mutableStateOf(false) }
    var colorTarget by remember { mutableStateOf<ColorTarget?>(null) }
    var wheelAt by remember { mutableStateOf<Offset?>(null) }
    // Lazo apretado sobre un lugar vacío: dónde ofrecer «Pegar» (vista) y dónde pegar (documento).
    var pasteAt by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    // El panel lateral de patrones se puede minimizar para dejarle todo el ancho a la hoja.
    var railOpen by rememberSaveable { mutableStateOf(true) }
    // Ancho del chat mientras se arrastra el asa (dp); al soltar se guarda en las preferencias.
    var chatDragDp by remember { mutableStateOf<Float?>(null) }
    val paper = paperColors(settings.paperTone)
    val accent = MaterialTheme.colorScheme.primary.toArgb()

    Probe("screen")
    // Nada de esto se lee suelto: el autoguardado reemplaza el cuaderno después de cada trazo.
    val hasNotebook by remember(vm) { derivedStateOf { vm.notebook != null } }
    val title by remember(vm) { derivedStateOf { vm.notebook?.name.orEmpty() } }

    LaunchedEffect(settings, density) { vm.applySettings(settings, density) }
    LaunchedEffect(paper.dark) { vm.darkPaper = paper.dark }

    fun export(uri: android.net.Uri?, pdf: Boolean) {
        if (uri == null) return
        val appContext = context.applicationContext
        vm.exportTo(appContext.contentResolver, uri, pdf, includeAi = exportAi, clean = pdf && exportClean) { error ->
            val message = when {
                error != null -> "No se pudo exportar: ${error.message}"
                pdf && exportClean -> "PDF para entregar listo"
                pdf -> "PDF exportado"
                else -> "Página exportada"
            }
            Toast.makeText(appContext, message, if (error == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
        }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> export(uri, pdf = true) }
    val pngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri -> export(uri, pdf = false) }
    // Imágenes de la galería o de archivos: se abren en el editor de recorte.
    fun openImage(uri: android.net.Uri?) {
        if (uri == null) return
        val resolver = context.applicationContext.contentResolver
        vm.openImageEditor({ resolver.openInputStream(uri) ?: error("No se pudo abrir la imagen") }, paper.dark)
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> openImage(uri) }
    val fileImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> openImage(uri) }
    LaunchedEffect(vm.imageMessage) {
        vm.imageMessage?.let { Toast.makeText(context.applicationContext, it, Toast.LENGTH_LONG).show() }
        vm.imageMessage = null
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                // Una interrupción nunca convierte un gesto a medio sostener.
                Lifecycle.Event.ON_PAUSE -> vm.controller.cancel()
                // A segundo plano: se guarda fuera del hilo principal, esperando como mucho medio segundo a que
                // llegue a disco (si la sincronización tiene el candado, la pantalla no se congela esperándola).
                Lifecycle.Event.ON_STOP -> vm.saveNow(waitMillis = 500)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(vm.lastConversion) {
        val c = vm.lastConversion ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(
            "Reemplazado en tinta: ${c.pattern.name}", actionLabel = "Deshacer",
            withDismissAction = true, duration = SnackbarDuration.Short,
        )
        if (r == SnackbarResult.ActionPerformed) vm.undo()
        vm.lastConversion = null
    }

    LaunchedEffect(vm.teachOffer) {
        val offer = vm.teachOffer ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(
            "No reconocí el gesto: tu escritura quedó igual", actionLabel = "Enseñar",
            withDismissAction = true, duration = SnackbarDuration.Long,
        )
        if (r == SnackbarResult.ActionPerformed) vm.teaching = offer
        vm.teachOffer = null
    }

    vm.pageLoadError?.let {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("No se pudo abrir la página", style = MaterialTheme.typography.titleLarge)
                Text("La página guardada contiene datos que no se pueden leer.")
                Text("Los datos originales se conservaron. Volvé a la lista para exportar una copia del cuaderno.")
                TextButton(onClick = onBack) { Text("Volver a mis cuadernos") }
            }
        }
        return
    }
    if (!hasNotebook) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (vm.loading) {
                CircularProgressIndicator()
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No se encontró el cuaderno.")
                    TextButton(onClick = onBack) { Text("Volver") }
                }
            }
        }
        return
    }

    // Borrar la página entera se deshace como cualquier otro cambio; el aviso lo ofrece a mano.
    fun clearPage() {
        if (vm.pageIsEmpty) return
        vm.clearPage()
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar("Página borrada", actionLabel = "Deshacer", withDismissAction = true, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) vm.undo()
        }
    }

    // Un color rápido recolorea la selección si la hay; si no, es la tinta de la herramienta.
    fun quickColor(c: Int) {
        when {
            vm.hasSelection -> vm.recolorSelection(c)
            vm.editorTool == EditorTool.HIGHLIGHTER -> store.update { it.copy(highlighterColor = c) }
            else -> {
                store.update { it.copy(penColor = c) }
                if (vm.editorTool != EditorTool.PEN && vm.editorTool != EditorTool.SHAPE) vm.selectTool(EditorTool.PEN)
            }
        }
    }

    // Botón del lápiz en el aire: 1 clic abre o cierra la ruleta, 2 alternan los colores de
    // Preferencias, 3 prenden o apagan el modo formas.
    fun penButtonClicks(count: Int, x: Float, y: Float) {
        when (count) {
            1 -> wheelAt = if (wheelAt == null) Offset(x, y) else null
            2 -> {
                wheelAt = null
                val (a, b) = store.settings.value.swapColors
                store.update { it.copy(penColor = if (it.penColor == a) b else a) }
                if (vm.editorTool != EditorTool.PEN && vm.editorTool != EditorTool.SHAPE) vm.selectTool(EditorTool.PEN)
            }
            else -> {
                wheelAt = null
                val on = vm.toggleShapeTool()
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(
                        if (on) "Modo formas activado" else "Modo formas desactivado",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    val toolMover = rememberBarMover { d, f -> store.update { it.copy(toolbarDock = d, toolbarFree = f) } }
    val selectionMover = rememberBarMover { d, f -> store.update { it.copy(selectionDock = d, selectionFree = f) } }
    val dock = settings.toolbarDock
    val toolHandle: @Composable () -> Unit = { DragHandle(toolMover) }
    // La distribución propia del estilo es la de la posición por omisión, y solo en tablet.
    val config = LocalConfiguration.current
    val uiStyle = LocalUiStyle.current
    val look = uiStyle.editorLook.takeIf {
        uiStyle != UiStyle.CLASSIC && dock == BarDock.TOP && minOf(config.screenWidthDp, config.screenHeightDp) >= 600
    }
    BoxWithConstraints(Modifier.fillMaxSize().barContainer(toolMover)) {
        val actions = EditorActions(
            onBack = { vm.saveNow(); onBack() },
            onRename = { renaming = true },
            onInsert = { showInsert = true },
            onZoom = { f -> canvas.view?.zoomStep(f) },
            onPickColor = { colorTarget = it },
            onQuickColor = ::quickColor,
            onClearPage = ::clearPage,
            onDeletePage = { deletePageAt = vm.pageIndex },
            onPages = { pagesOpen = !pagesOpen },
            pagesOpen = pagesOpen,
            onAi = { aiMenu = true },
            onGraph = { graphOpen = true },
            onPdf = {
                if (!vm.usesAi) exportAi = false
                exportAsk = true
            },
            onPng = {
                if (vm.usesAi) exportAsk = false else { exportAi = false; pngLauncher.launch("$title - página ${vm.pageIndex + 1}.png") }
            },
            onPatterns = onPatterns,
            onSettings = onSettings,
            onPractice = { vm.saveNow(); onPractice() },
            onExam = { vm.saveNow(); onExam() },
            onErrors = { vm.saveNow(); onErrors() },
        )
        val sideToolbar: @Composable () -> Unit = {
            CompactToolbar(
                vm, settings, store::update, actions, columns = 2, handle = toolHandle,
                modifier = Modifier.fillMaxHeight(),
            )
        }

        val styled = look?.let { StyledBar(vm, settings, store::update, actions, title, it, toolHandle) }
        Row(Modifier.fillMaxSize()) {
            if (styled?.look?.barLayout == BarLayout.RAIL) EditorRail(styled)
            Scaffold(
                modifier = Modifier.weight(1f),
                topBar = {
                    // An empty layout here would suppress Scaffold's status-bar inset in side/free mode.
                    if (dock == BarDock.TOP || study.examActive) {
                        Column(if (study.examActive) Modifier.statusBarsPadding() else Modifier) {
                            if (study.examActive) Surface(color = MaterialTheme.colorScheme.errorContainer) {
                                TextButton(onClick = onExam) { Text("Examen activo · Volver a las preguntas") }
                            }
                            when {
                                dock != BarDock.TOP -> Unit
                                styled != null -> StyledTopBar(styled, statusBar = !study.examActive)
                                else -> EditorTopBar(vm, title, settings, store::update, actions, handle = toolHandle)
                            }
                        }
                    }
                },
                bottomBar = {
                    if (dock == BarDock.BOTTOM) EditorTopBar(vm, title, settings, store::update, actions, handle = toolHandle, atTop = false)
                    if (styled?.look?.barLayout == BarLayout.CARD) EditorCard(styled)
                },
                snackbarHost = { SnackbarHost(snackbar) },
                containerColor = Color(paper.desk),
            ) { padding ->
                BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
                    Probe("content")
                    // En tablet los patrones quedan en un panel lateral; en teléfono, en la hoja inferior.
                    val wide = maxWidth >= 840.dp
                    val chatFixed = maxWidth >= 720.dp
                    val chatWidth = if (maxWidth >= 1100.dp) 400.dp else 340.dp
                    // Ancho del chat: el guardado (o el de por omisión), entre 240 dp y 80 % (92 % en teléfono) de la pantalla.
                    val chatMaxDp = maxOf(240f, maxWidth.value * if (chatFixed) 0.8f else 0.92f)
                    val chatDefaultDp = if (chatFixed) chatWidth.value else maxWidth.value * 0.92f
                    val chatWidthNow = (chatDragDp ?: settings.chatWidthDp.takeIf { it > 0f } ?: chatDefaultDp).coerceIn(240f, chatMaxDp)
                    val chat: @Composable (Modifier) -> Unit = { m ->
                        AiChatPanel(
                            vm, m,
                            fontSp = settings.chatFontSp,
                            onFontSp = { sp -> store.update { it.copy(chatFontSp = sp) } },
                            onResizeBy = { d -> chatDragDp = (chatWidthNow + d).coerceIn(240f, chatMaxDp) },
                            onResizeEnd = {
                                chatDragDp?.let { w -> store.update { it.copy(chatWidthDp = w) } }
                                chatDragDp = null
                            },
                        )
                    }
                    val budget = TabletLayoutPolicy.decide(TabletLayoutPolicy.Input(
                        availableWidthDp = maxWidth.value.toInt(),
                        fontScale = LocalDensity.current.fontScale,
                        sideToolbarWidthDp = if (dock == BarDock.LEFT || dock == BarDock.RIGHT) ToolbarPreferences.SIDE_WIDTH_DP else 0,
                        pagesRequested = true,
                        pagesPanelWidthDp = if (pagesOpen) TabletLayoutPolicy.DEFAULT_PAGES_PANEL_DP else 0,
                        patternRailRequested = wide,
                        patternRailWidthDp = if (railOpen) 232 else 40,
                    ))
                    val previewOpen = pagesOpen
                    val fixedPages = budget.showFixedPages && previewOpen
                    Row(Modifier.fillMaxSize()) {
                        if (dock == BarDock.LEFT) sideToolbar()
                        if (styled?.look?.barLayout == BarLayout.ISLANDS) EditorSideIsland(styled)
                        if (fixedPages) {
                            PagesPanel(vm, paper, onDelete = { deletePageAt = it }, onMinimize = { pagesOpen = false })
                        }
                        // Chat de revisión fijo a la izquierda de la hoja cuando entra; en teléfono va encima.
                        if (vm.chatOpen && chatFixed) {
                            chat(Modifier.width(chatWidthNow.dp).fillMaxHeight())
                        }
                        Box(Modifier.weight(1f).fillMaxHeight().barContainer(selectionMover).onSizeChanged { canvasSize = it.width to it.height; vm.viewSize = canvasSize }) {
                            AndroidView(
                                factory = { ctx ->
                                    InkCanvasView(ctx).apply {
                                        viewport = vm.viewport
                                        controller = vm.controller
                                        onTwoFingerTap = vm::undo
                                        val toggleGestures = {
                                            store.update { it.copy(gesturesEnabled = !it.gesturesEnabled) }
                                            val on = store.settings.value.gesturesEnabled
                                            scope.launch {
                                                snackbar.currentSnackbarData?.dismiss()
                                                snackbar.showSnackbar(
                                                    if (on) "Detección automática activada" else "Detección automática desactivada",
                                                    duration = SnackbarDuration.Short,
                                                )
                                            }
                                            Unit
                                        }
                                        onThreeFingerTap = toggleGestures
                                        onHoldSecondDoubleTap = toggleGestures
                                        onHoldDoubleTap = {
                                            store.update { it.copy(autoAlign = !it.autoAlign) }
                                            val on = store.settings.value.autoAlign
                                            scope.launch {
                                                snackbar.currentSnackbarData?.dismiss()
                                                snackbar.showSnackbar(
                                                    if (on) "Auto-alineado activado" else "Auto-alineado desactivado",
                                                    duration = SnackbarDuration.Short,
                                                )
                                            }
                                        }
                                        onPenButtonClicks = ::penButtonClicks
                                        onViewportChanged = { vm.zoomPercent = this.zoomPercent; vm.mathExplanation = null; vm.viewportTick++; pasteAt = null }
                                        onLassoLongPress = { x, y, dx, dy -> pasteAt = Offset(x, y) to Offset(dx, dy) }
                                        // Arrastrar y soltar una imagen desde otra app (pantalla dividida o ventana).
                                        setOnDragListener { view, e ->
                                            when (e.action) {
                                                android.view.DragEvent.ACTION_DRAG_STARTED -> e.clipDescription?.hasMimeType("image/*") == true
                                                android.view.DragEvent.ACTION_DROP -> {
                                                    val uri = e.clipData?.let { clip -> (0 until clip.itemCount).firstNotNullOfOrNull { clip.getItemAt(it).uri } }
                                                    val activity = view.context.findActivity()
                                                    if (uri == null || activity == null) false else {
                                                        val grant = activity.requestDragAndDropPermissions(e)
                                                        val resolver = activity.contentResolver
                                                        vm.insertImageDirect(
                                                            { resolver.openInputStream(uri) ?: error("No se pudo abrir la imagen") },
                                                            darkPaper = paperColors.dark, at = vm.viewToDoc(e.x, e.y),
                                                            onDone = { grant?.release() },
                                                        )
                                                        true
                                                    }
                                                }
                                                else -> true
                                            }
                                        }
                                        canvas.view = this
                                    }
                                },
                                onRelease = { v -> if (canvas.view === v) canvas.view = null },
                                update = { v ->
                                    EditorProbe.hit("canvas")
                                    vm.pageIndex // releer al cambiar de página
                                    vm.fitRequest // y al pedir "Ajustar a la página"
                                    v.controller = vm.controller
                                    if (v.viewport !== vm.viewport || !vm.viewport.isSet) v.viewport = vm.viewport
                                    v.paper = vm.paper
                                    v.fingerDraws = settings.fingerDraws
                                    v.showHoldIndicator = settings.showHoldIndicator
                                    v.hapticsEnabled = settings.haptics
                                    v.paperColors = paper
                                    v.accentColor = accent
                                    vm.rulerKind // al poner o quitar la regla
                                    v.invalidate()
                                },
                                modifier = Modifier.fillMaxSize().clipToBounds(),
                            )
                            ShapeInspectorHost(vm, Modifier.align(Alignment.BottomCenter).padding(16.dp))
                            vm.mathExplanation?.let { e ->
                                MathBubble(e, vm.viewport, onDismiss = { vm.mathExplanation = null }, onWrite = { vm.writeExplanation(e) })
                            }
                            // De la IA queda solo el chat: la revisión con marcas sobre la hoja está apagada (AI_MARKS_ON_SHEET).
                            if (AI_MARKS_ON_SHEET) {
                                AiOverlay(vm, Modifier.align(Alignment.TopEnd))
                                vm.aiNote?.takeIf { vm.aiVisible }?.let { note -> AiNoteBubble(vm, note) }
                            }
                            // Se muestra al levantar el lápiz, encima de donde quedó la punta.
                            // Selección rápida al mantener el lápiz: no es de la IA, queda siempre.
                            AmbiguityHost(vm, settings.symbolColors)
                            if (vm.hasSelection) {
                                SelectionMenu(vm, onCustomColor = { colorTarget = ColorTarget.Selection })
                                val selectionDock = settings.selectionDock
                                SelectionPill(
                                    vm,
                                    onCustomColor = { colorTarget = ColorTarget.Selection },
                                    modifier = when (selectionDock) {
                                        BarDock.BOTTOM -> Modifier.align(Alignment.BottomCenter).padding(16.dp)
                                        BarDock.TOP -> Modifier.align(Alignment.TopCenter).padding(16.dp)
                                        BarDock.LEFT -> Modifier.align(Alignment.CenterStart).padding(8.dp)
                                        BarDock.RIGHT -> Modifier.align(Alignment.CenterEnd).padding(8.dp)
                                        BarDock.FREE -> Modifier.freePlacement(selectionMover, settings.selectionFree)
                                    },
                                    dock = selectionDock,
                                    handle = { DragHandle(selectionMover) },
                                )
                            }
                            // Con algo elegido, abajo va su menú: la píldora le deja el lugar.
                            styled?.look?.pill?.takeIf { !vm.hasSelection && vm.shapeSelected == null }?.let {
                                SheetPill(styled, Modifier.align(it).padding(16.dp))
                            }
                            DockPreview(selectionMover, showSquare = settings.selectionDock != BarDock.FREE)
                            pasteAt?.let { (view, doc) ->
                                PasteMenu(
                                    view, canPaste = vm.canPaste,
                                    onPaste = { pasteAt = null; vm.paste(doc.x, doc.y) },
                                    onDismiss = { pasteAt = null },
                                    canPasteImage = remember(view) { vm.canPasteImage },
                                    onPasteImage = { pasteAt = null; vm.pasteSystemImage(paper.dark, doc.x to doc.y) },
                                )
                            }
                            wheelAt?.let { at ->
                                ToolWheel(
                                    vm, settings, at,
                                    onColor = ::quickColor,
                                    onCustomColor = {
                                        colorTarget = if (vm.editorTool == EditorTool.HIGHLIGHTER) ColorTarget.Highlighter else ColorTarget.Pen
                                    },
                                    onDismiss = { wheelAt = null },
                                    // La ruleta tapa el lienzo: escucha ella misma el botón para cerrarse o cambiar.
                                    onPenButtonClicks = { n -> penButtonClicks(n, at.x, at.y) },
                                )
                            }
                        }
                        if (budget.showPatternRail && railOpen) {
                            PatternRail(
                                patterns = enabledPatterns,
                                onInsert = { vm.insertPattern(it, canvasSize.first, canvasSize.second) },
                                onLibrary = onPatterns,
                                onMinimize = { railOpen = false },
                            )
                        } else if (budget.showPatternRail) {
                            PatternRailTab(onOpen = { railOpen = true })
                        }
                        if (dock == BarDock.RIGHT) sideToolbar()
                    }
                    if (vm.chatOpen && !chatFixed) {
                        chat(Modifier.align(Alignment.TopStart).fillMaxHeight().width(chatWidthNow.dp))
                    }
                    if (previewOpen && !fixedPages) {
                        PagesPanel(vm, paper, onDelete = { deletePageAt = it },
                            onMinimize = { pagesOpen = false },
                            modifier = Modifier.align(Alignment.TopStart)
                                .padding(start = if (dock == BarDock.LEFT) ToolbarPreferences.SIDE_WIDTH_DP.dp else 0.dp))
                    }
                }
            }
        }
        if (dock == BarDock.FREE) {
            CompactToolbar(
                vm, settings, store::update, actions, columns = 4, handle = toolHandle,
                modifier = Modifier.freePlacement(toolMover, settings.toolbarFree),
            )
        }
        DockPreview(toolMover, showSquare = dock != BarDock.FREE)
    }


    // Los diálogos esperan a que se levante el lápiz para no interrumpir el trazo.
    vm.complexPrompt?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.complexPrompt = null },
            title = { Text("No tiene solución real") },
            text = { Text("$msg Sus raíces son imaginarias. ¿Querés resolverla con números imaginarios?") },
            confirmButton = { TextButton(onClick = { vm.calculateWithImaginaries() }) { Text("Resolver con imaginarios") } },
            dismissButton = { TextButton(onClick = { vm.complexPrompt = null }) { Text("No") } },
        )
    }
    if (showInsert) {
        ModalBottomSheet(
            onDismissRequest = { showInsert = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.fillMaxHeight(0.8f).padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Insertar patrón", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showInsert = false; onPatterns() }) { Text("Biblioteca") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    androidx.compose.material3.OutlinedButton(onClick = {
                        showInsert = false
                        galleryLauncher.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Icon(TrazoIcons.Image, null, Modifier.padding(end = 6.dp)); Text("Galería") }
                    androidx.compose.material3.OutlinedButton(onClick = {
                        showInsert = false
                        fileImageLauncher.launch(arrayOf("image/*"))
                    }) { Text("Archivos") }
                    val clipImage = remember { vm.canPasteImage }
                    androidx.compose.material3.OutlinedButton(enabled = clipImage, onClick = {
                        showInsert = false
                        vm.pasteSystemImage(paper.dark)
                    }) { Icon(TrazoIcons.Paste, null, Modifier.padding(end = 6.dp)); Text("Pegar imagen") }
                }
                Text(
                    "La imagen va debajo de la tinta; la galería y los archivos se abren para recortarlos y ajustarlos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                Text(
                    "Va al centro de la vista como tinta tuya, editable con el lazo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                PatternPicker(
                    enabledPatterns,
                    onPick = { p -> vm.insertPattern(p, canvasSize.first, canvasSize.second); showInsert = false },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    vm.imageEdit?.let { session -> ImageCropDialog(vm, session, paper.dark) }
    if (graphOpen) GraphDialog(vm, paper.dark) { graphOpen = false }

    vm.teaching?.takeIf { !vm.isDrawing }?.let { offer ->
        TeachSheet(
            offer = offer,
            vm = vm,
            patterns = enabledPatterns,
            learn = settings.learnFromCorrections,
            onNewPattern = { gesture -> vm.teaching = null; onTeachNewPattern(gesture) },
        )
    }

    colorTarget?.let { target ->
        val initial = when (target) {
            ColorTarget.Pen -> settings.penColor
            ColorTarget.Highlighter -> settings.highlighterColor
            ColorTarget.Selection -> vm.selectionColor ?: settings.penColor
            is ColorTarget.Quick -> settings.quickColors.getOrElse(target.slot) { settings.penColor }
        }
        ColorPickerDialog(
            initial = initial,
            title = when (target) {
                ColorTarget.Pen -> "Color de la pluma"
                ColorTarget.Highlighter -> "Color del resaltador"
                ColorTarget.Selection -> "Color de la selección"
                is ColorTarget.Quick -> "Cambiar este color rápido"
            },
            onDismiss = { colorTarget = null },
            onPick = { c ->
                colorTarget = null
                when (target) {
                    ColorTarget.Pen -> store.update { it.copy(penColor = c) }
                    ColorTarget.Highlighter -> store.update { it.copy(highlighterColor = c) }
                    ColorTarget.Selection -> vm.recolorSelection(c)
                    is ColorTarget.Quick -> store.update { s ->
                        s.copy(quickColors = s.quickColors.mapIndexed { i, q -> if (i == target.slot) c else q }, penColor = c)
                    }
                }
            },
            suggestions = if (target == ColorTarget.Highlighter) HighlighterPalette else PenPalette,
        )
    }

    if (renaming) {
        NameDialog("Renombrar cuaderno", title) { name ->
            renaming = false
            if (!name.isNullOrBlank()) vm.rename(name)
        }
    }

    if (aiMenu) {
        AiQuickMenu(
            onDismiss = { aiMenu = false },
            onConfigure = { aiMenu = false; onAiSettings() },
            onReview = if (AI_MARKS_ON_SHEET) ({ aiMenu = false; vm.reviewWithAi() }) else null,
            reviewing = vm.aiProgress?.running == true,
            pending = vm.aiPending,
            onChat = { aiMenu = false; vm.openChat() },
        )
    }

    exportAsk?.let { pdf ->
        AlertDialog(
            onDismissRequest = { exportAsk = null },
            title = { Text(if (pdf) "Exportar PDF" else "Exportar página") },
            text = {
                androidx.compose.foundation.layout.Column {
                    if (pdf) Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(exportClean, { exportClean = it })
                        Text("Para entregar: hoja blanca, sin marcas ni hojas vacías, con número de página")
                    }
                    if (vm.usesAi) Row(verticalAlignment = Alignment.CenterVertically) {
                        val enabled = !(pdf && exportClean)
                        androidx.compose.material3.Checkbox(exportAi && enabled, { exportAi = it }, enabled = enabled)
                        Text("Incluir correcciones de la IA")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportAsk = null
                    if (pdf) pdfLauncher.launch(if (exportClean) "$title - entrega.pdf" else "$title.pdf")
                    else pngLauncher.launch("$title - página ${vm.pageIndex + 1}.png")
                }) { Text("Exportar") }
            },
            dismissButton = { TextButton(onClick = { exportAsk = null }) { Text("Cancelar") } },
        )
    }

    deletePageAt?.let { at ->
        AlertDialog(
            onDismissRequest = { deletePageAt = null },
            title = { Text("¿Eliminar la página ${at + 1}?") },
            text = { Text("Se borran sus trazos. Esta acción no se puede deshacer.") },
            confirmButton = { TextButton(onClick = { deletePageAt = null; vm.deletePage(at) }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { deletePageAt = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun ShapeInspectorHost(vm: EditorViewModel, modifier: Modifier) {
    val shape by remember(vm) { derivedStateOf { vm.selectedShape } }
    shape?.let { ShapeInspector(vm, it, modifier) }
}

/** La burbuja espera a que se levante el lápiz; leerlo acá no recompone el resto. */
@Composable
private fun AmbiguityHost(vm: EditorViewModel, symbolColors: Map<String, Int>) {
    val amb = vm.ambiguous?.takeIf { !vm.isDrawing } ?: return
    LaunchedEffect(amb) { vm.ambiguousShown() }
    AmbiguityBubble(
        amb, vm.penOf(amb), vm.viewport, onChoose = vm::chooseAmbiguous,
        colorOf = { id -> io.trazo.core.settings.SymbolColors.colorFor(symbolColors, id) },
    )
}

/**
 * "¿Qué patrón era?": elegir qué trazos forman el gesto (si hay varios grupos posibles) y por qué
 * patrón reemplazarlos. Todas las vistas previas son tinta.
 */
@Composable
private fun TeachSheet(
    offer: InkEvent.NotRecognized,
    vm: EditorViewModel,
    patterns: List<InkPattern>,
    learn: Boolean,
    onNewPattern: (List<InkStroke>) -> Unit,
) {
    val groups = remember(offer, vm.revision) {
        offer.candidates.mapNotNull { ids -> vm.strokesOf(ids)?.let { ids to it } }
    }
    if (groups.isEmpty()) {
        LaunchedEffect(offer) { vm.teaching = null }
        return
    }
    var chosen by remember(offer) { mutableIntStateOf(0) }
    val group = groups[chosen.coerceIn(0, groups.lastIndex)]
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = { vm.teaching = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxHeight(0.85f).padding(horizontal = 16.dp)) {
            Text("¿Qué patrón era?", style = MaterialTheme.typography.titleLarge)
            if (groups.size > 1) {
                Text("Trazos que forman el gesto:", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    groups.forEachIndexed { i, (_, strokes) ->
                        val selected = i == chosen
                        Surface(
                            onClick = { chosen = i },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                            border = if (selected) BorderStroke(2.dp, scheme.primary) else null,
                        ) {
                            Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                InkPreview(strokes, Modifier.size(84.dp))
                                Text(if (strokes.size == 1) "1 trazo" else "${strokes.size} trazos", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            Text(
                if (learn) "Reemplazar y recordar este gesto como ejemplo:" else "Reemplazar por:",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
            )
            PatternPicker(patterns, onPick = { p -> vm.teach(p, group.first); vm.teaching = null }, modifier = Modifier.weight(1f))
            TextButton(onClick = { onNewPattern(group.second) }) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Crear un patrón nuevo con este gesto")
            }
        }
    }
}

/** Panel lateral de tablet: los patrones a mano para insertar con un toque. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PatternRail(
    patterns: List<InkPattern>,
    onInsert: (InkPattern) -> Unit,
    onLibrary: () -> Unit,
    onMinimize: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.width(232.dp).fillMaxHeight()) {
        Column(Modifier.padding(horizontal = 8.dp)) {
            // Con letra grande «Biblioteca» baja de renglón en vez de partir «Patrones».
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onMinimize) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Minimizar patrones")
                    }
                    SectionLabel("Patrones")
                }
                TextButton(onClick = onLibrary) { Text("Biblioteca") }
            }
            PatternPicker(patterns, onInsert, Modifier.weight(1f), minTile = 96.dp, showSections = false)
        }
    }
}

/** Pestaña angosta que queda al minimizar el panel de patrones: un toque lo vuelve a abrir. */
@Composable
private fun PatternRailTab(onOpen: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.width(40.dp).fillMaxHeight()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = onOpen, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mostrar patrones")
            }
            IconButton(onClick = onOpen) {
                Icon(TrazoIcons.Patterns, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
    }
}

fun paperName(p: Paper) = when (p) {
    Paper.PLAIN -> "Liso"
    Paper.LINES -> "Rayado"
    Paper.GRID -> "Cuadriculado"
    Paper.DOTS -> "Punteado"
}

/** La actividad detrás de un contexto de vista (los permisos de arrastrar y soltar se piden a ella). */
private fun android.content.Context.findActivity(): android.app.Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

/** Revisión de la IA con marcas sobre la hoja (apagada: de la IA queda solo el chat). */
internal const val AI_MARKS_ON_SHEET = false
