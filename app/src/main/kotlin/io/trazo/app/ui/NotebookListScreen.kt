@file:OptIn(ExperimentalMaterial3Api::class)

package io.trazo.app.ui

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.trazo.app.data.HomeData
import io.trazo.app.data.NotebookSummary
import io.trazo.app.data.UiStyle
import io.trazo.app.trazo
import io.trazo.core.Folder
import io.trazo.core.FolderCatalog
import io.trazo.core.FolderNotEmptyException
import io.trazo.core.NoteSearch
import io.trazo.core.NotebookOrder
import io.trazo.core.PdfImport
import io.trazo.core.moveItem
import io.trazo.core.positionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NotebookListScreen(onOpen: (String, Int?) -> Unit, onPatterns: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val repo = context.trazo.repository
    val settings by context.trazo.settings.settings.collectAsState()
    // La lista precargada al arrancar ya está en el primer cuadro.
    val preloaded = remember { repo.home.value }
    var items by remember { mutableStateOf(preloaded?.notebooks.orEmpty()) }
    var loaded by remember { mutableStateOf(preloaded != null) }
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }
    var folders by remember { mutableStateOf(preloaded?.folders ?: FolderCatalog()) }
    var order by remember { mutableStateOf(preloaded?.order.orEmpty()) }
    var pendingOrderRevision by remember { mutableStateOf<Long?>(null) }
    // Carpeta, búsqueda, orden y desplazamiento sobreviven a abrir un cuaderno y volver, y a que Android cierre la app.
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    // Null hasta que se elige un orden.
    var chosenSort by rememberSaveable { mutableStateOf<NotebookSort?>(null) }
    val grid = rememberLazyGridState()
    val list = rememberLazyListState()
    var coverId by rememberSaveable { mutableStateOf<String?>(null) }
    // Sobrevive a una recreación mientras el selector de archivos está abierto.
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val colors = paperColors(settings.paperTone)
    fun show(home: HomeData) {
        // Desde que arrancó el proceso hasta tener la lista, una vez por arranque.
        if (!startupLogged) {
            startupLogged = true
            val since = android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()
            io.trazo.app.data.ActionTrace.act("startup:list", since.toFloat())
        }
        items = home.notebooks
        folders = home.folders
        if (pendingOrderRevision == null) order = home.order
        // La carpeta elegida pudo haberse borrado.
        if (filter != FILTER_ALL && filter != FILTER_NONE && home.folders[filter] == null) filter = FILTER_ALL
        loaded = true
    }
    fun refresh() {
        scope.launch {
            val asked = android.os.SystemClock.uptimeMillis()
            val home = withContext(Dispatchers.IO) { repo.loadHome() }
            io.trazo.app.data.ActionTrace.act("list:load", (android.os.SystemClock.uptimeMillis() - asked).toFloat())
            show(home)
            withContext(Dispatchers.IO) { context.trazo.homeCovers.prune(home.notebooks.map { it.id }) }
        }
    }
    // Si la precarga termina después del primer cuadro, se muestra sin esperar la lectura de abajo.
    LaunchedEffect(Unit) { repo.home.value?.let(::show) ?: show(repo.home.filterNotNull().first()) }
    // También cuando la sincronización trae cambios de otro dispositivo.
    val synced by repo.changes.collectAsState()
    LaunchedEffect(synced) { refresh() }
    // El sistema anota cuándo el inicio quedó usable y optimiza el arranque hasta ahí.
    ReportDrawnWhen { loaded }

    /** Lectura/escritura de archivos fuera del hilo principal, con aviso del resultado. */
    fun io(done: String, failed: String, block: () -> Unit) {
        scope.launch {
            val error = withContext(Dispatchers.IO) { runCatching(block).exceptionOrNull() }
            if (error == null) {
                refresh()
                Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "$failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = exportId ?: return@rememberLauncherForActivityResult
        exportId = null
        if (uri != null) io("Cuaderno exportado", "No se pudo exportar") {
            val out = context.contentResolver.openOutputStream(uri) ?: error("No se pudo abrir el archivo")
            out.use { repo.exportNotebook(id, it) }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) io("Cuaderno importado", "Archivo no válido") {
            val input = context.contentResolver.openInputStream(uri) ?: error("No se pudo abrir el archivo")
            input.use { repo.importNotebook(it) }
        }
    }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val folder = filter.takeIf { it != FILTER_ALL && it != FILTER_NONE }
        Toast.makeText(context, "Importando PDF…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    val fd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("No se pudo abrir el archivo")
                    // PdfRenderer cierra el descriptor al terminar (y importPdf, si no lo pudo abrir).
                    repo.importPdf(fd, PdfImport.nameFor(fileName), folder)
                }
            }
            result.onSuccess { r ->
                refresh()
                val msg = if (r.imported < r.total) "Se importaron ${r.imported} de ${r.total} hojas (el máximo): escribí encima"
                else "PDF importado: escribí encima"
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }.onFailure { Toast.makeText(context, "No se pudo abrir el PDF: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    val coverLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = coverId ?: return@rememberLauncherForActivityResult
        coverId = null
        if (uri != null) io("Portada cambiada", "No se pudo usar la imagen") {
            repo.setCoverImage(id) { context.contentResolver.openInputStream(uri) ?: error("No se pudo abrir la imagen") }
        }
    }

    // Sin un orden armado a mano, lo más reciente primero.
    val sort = chosenSort ?: if (order.isEmpty()) NotebookSort.RECENT else NotebookSort.MANUAL
    val all = remember(items, folders) { homeItems(items, folders) }
    val tree = remember(folders) { folders.treeOrder() }
    val counts = remember(all, folders) { folderCounts(all, folders) }
    val shown = remember(all, query, sort, filter, order, folders) {
        val q = searchKey(query)
        val inFolder = when (filter) {
            FILTER_ALL -> all
            FILTER_NONE -> all.filter { it.folder == null }
            else -> {
                val sub = folders.descendants(filter)
                all.filter { it.nb.folderId in sub }
            }
        }
        val filtered = if (q.isEmpty()) inFolder else inFolder.filter { searchKey(it.nb.name).contains(q) }
        when (sort) {
            NotebookSort.RECENT -> filtered.sortedByDescending { it.nb.updatedAt }
            NotebookSort.NAME -> filtered.sortedBy { searchKey(it.nb.name) }
            NotebookSort.MANUAL -> NotebookOrder.sorted(filtered, order, { it.nb.id }, { it.nb.updatedAt })
        }
    }

    // Índice de lo escrito a mano: se arma una vez al abrir la búsqueda (y si cambian los cuadernos).
    var contentIndex by remember { mutableStateOf<List<NoteSearch.Entry>?>(null) }
    val indexed = searching || query.isNotBlank()
    LaunchedEffect(indexed, items) {
        if (!indexed) return@LaunchedEffect
        val patterns = repo.patterns.value
        contentIndex = withContext(Dispatchers.IO) {
            items.flatMap { nb ->
                val book = runCatching { repo.loadLazy(nb.id) }.getOrNull() ?: return@flatMap emptyList()
                (0 until book.pageCount).flatMap { i ->
                    runCatching { NoteSearch.index(nb.id, nb.name, i, book.page(i), patterns) }.getOrDefault(emptyList())
                }
            }
        }
    }
    val hits = remember(contentIndex, query) { contentIndex?.let { NoteSearch.search(it, query, limit = 50) }.orEmpty() }

    var orderDirty by remember { mutableStateOf(false) }
    fun saveOrder(next: List<String>) {
        val revision = repo.beginManualOrderSave()
        pendingOrderRevision = revision
        scope.launch {
            val error = withContext(Dispatchers.IO) { runCatching { repo.saveManualOrder(next, revision) }.exceptionOrNull() }
            if (pendingOrderRevision == revision) pendingOrderRevision = null
            if (error != null) Toast.makeText(context, "No se pudo guardar el orden: ${error.message}", Toast.LENGTH_LONG).show()
        }
    }
    // Arrastrar reacomoda solo los cuadernos que se ven (carpeta elegida); el resto queda en su lugar.
    // Lambdas y no referencias a función: dos referencias comparan igual aunque hayan capturado otra lista.
    val drag: (Int, Int) -> Unit = drag@{ from, to ->
        if (sort != NotebookSort.MANUAL || query.isNotBlank()) return@drag
        // Se relee [order] en cada paso: puede haber varios movimientos antes de recomponer.
        val full = NotebookOrder.sorted(items, order, { it.id }, { it.updatedAt }).map { it.id }
        val visibleIds = shown.mapTo(HashSet()) { it.nb.id }
        order = NotebookOrder.withSubset(full, moveItem(full.filter { it in visibleIds }, from, to))
        orderDirty = true
    }
    val listReorder = rememberReorderableState(list, drag)
    val gridReorder = rememberGridReorderState(grid, drag)

    /** Sube o baja un cuaderno un lugar entre los que se ven, en el orden manual completo. */
    val shift: (NotebookSummary, Int) -> Unit = shift@{ nb, delta ->
        if (query.isNotBlank()) return@shift // La búsqueda no permite ordenar un subconjunto incompleto.
        val i = shown.indexOfFirst { it.nb.id == nb.id }
        val j = i + delta
        if (i < 0 || j !in shown.indices) return@shift
        val full = NotebookOrder.sorted(items, order, { it.id }, { it.updatedAt }).map { it.id }
        // Reordenar solo lo visible; los elementos ocultos conservan su posición en el orden completo.
        val next = NotebookOrder.withSubset(full, moveItem(shown.map { it.nb.id }, i, j))
        order = next
        saveOrder(next)
    }

    val latestShift by rememberUpdatedState(shift)
    val latestOpen by rememberUpdatedState(onOpen)
    val actions = remember {
        NotebookActions(
            open = { latestOpen(it.id, null) },
            rename = { dialog = HomeDialog.Rename(it) },
            move = { dialog = HomeDialog.Move(it) },
            cover = { dialog = HomeDialog.Cover(it) },
            export = { exportId = it.id; exportLauncher.launch("${it.name}.trazo") },
            delete = { dialog = HomeDialog.Delete(it) },
            shift = { nb, d -> latestShift(nb, d) },
        )
    }
    val folderActions = remember {
        FolderActions(
            select = { filter = it },
            add = { dialog = HomeDialog.NewFolder },
            subfolder = { dialog = HomeDialog.Subfolder(it) },
            rename = { dialog = HomeDialog.RenameFolder(it) },
            recolor = { dialog = HomeDialog.RecolorFolder(it) },
            move = { dialog = HomeDialog.MoveFolder(it) },
            delete = { f ->
                io("Carpeta eliminada", "No se puede eliminar") {
                    try {
                        repo.deleteFolder(f.id)
                    } catch (e: FolderNotEmptyException) {
                        error("La carpeta tiene ${e.count} ${if (e.count == 1) "cuaderno o subcarpeta" else "cuadernos o subcarpetas"}. Movelos o eliminalos primero.")
                    }
                }
            },
        )
    }

    val style = LocalUiStyle.current
    val look = remember(style) { homeLook(style) }
    PersistReorderOnEnd(if (look.table) listReorder else gridReorder, { orderDirty }) {
        orderDirty = false
        saveOrder(order)
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            val short = maxHeight < 480.dp
            // En tablet hay barra lateral; en celular (también apaisado) las carpetas son chips.
            val sidebar = if (look.sidebar && !short && maxWidth >= 700.dp) {
                if (maxWidth >= 1000.dp) 240.dp else 200.dp
            } else 0.dp
            val width = maxWidth - sidebar
            val height = maxHeight
            val wide = width >= 600.dp
            val roomy = width >= 860.dp
            val margin = if (wide) look.margin else 16.dp
            val newInHeader = look.newInHeader && wide && !short
            val movable = sort == NotebookSort.MANUAL && query.isBlank()
            val current = folders[filter]
            Row(Modifier.fillMaxSize()) {
                if (sidebar > 0.dp) {
                    FolderSidebar(folders, tree, counts, filter, folderActions, onPatterns, onSettings, short = height < 600.dp, Modifier.width(sidebar))
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    HomeHeader(
                        look, wide, roomy, short,
                        title = when {
                            style != UiStyle.GRAFITO -> look.title
                            !wide && filter == FILTER_ALL -> "Cuadernos"
                            current != null -> current.name
                            filter == FILTER_NONE -> "Sin carpeta"
                            else -> look.title
                        },
                        count = items.size,
                        search = SearchControls(
                            query, searching || query.isNotEmpty(),
                            onQuery = { query = it },
                            onOpen = { searching = true },
                            onClose = { searching = false; query = "" },
                        ),
                        sort = sort,
                        onSort = { chosenSort = it },
                        more = MoreActions(
                            importNotebook = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            importPdf = { pdfLauncher.launch(arrayOf("application/pdf")) },
                            patterns = onPatterns.takeIf { sidebar == 0.dp },
                            settings = onSettings.takeIf { sidebar == 0.dp },
                        ),
                        onNew = if (newInHeader) ({ dialog = HomeDialog.NewNotebook }) else null,
                    )
                    if (sidebar == 0.dp) {
                        FolderRow(look, margin, folders, tree, counts, filter, folderActions) {
                            if (look.table && roomy) SortButton(sort, { chosenSort = it }, labelled = true)
                        }
                        // Papel separa el encabezado de las tapas con un filete.
                        if (style == UiStyle.PAPEL) HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    } else {
                        Box(Modifier.padding(horizontal = margin)) {
                            if (current?.parentId != null) FolderPath(folders, current, Modifier)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        val searchingText = query.isNotBlank()
                        Column(Modifier.fillMaxSize()) {
                            if (searchingText) {
                                NoteHits(
                                    hits, indexing = contentIndex == null, fill = shown.isEmpty(), margin = margin,
                                    onOpen = { e -> onOpen(e.notebookId, e.pageIndex) },
                                )
                            }
                            when {
                                loaded && items.isEmpty() -> EmptyState()
                                shown.isEmpty() -> if (loaded && !(searchingText && (hits.isNotEmpty() || contentIndex == null))) {
                                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            if (query.isNotBlank()) "No aparece en nombres ni en apuntes." else "No hay cuadernos en esta carpeta.",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                                look.table -> {
                                    if (wide) NotebookTableHeader(margin, movable)
                                    LazyColumn(
                                        state = list,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(bottom = if (newInHeader) 16.dp else 96.dp),
                                    ) {
                                        itemsIndexed(shown, key = { _, it -> it.nb.id }, contentType = { _, _ -> "fila" }) { index, item ->
                                            ReorderableItem(listReorder, item.nb.id) { _ ->
                                                NotebookTableRow(
                                                    item, wide, margin, colors, actions, movable,
                                                    handle = if (movable) Modifier.dragHandle(listReorder, item.nb.id) else null,
                                                    position = if (movable) positionLabel(index, shown.size) else null,
                                                )
                                            }
                                        }
                                    }
                                }
                                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                                    // En pantallas bajas (teléfono horizontal) una tapa ancha ocupa toda la altura y
                                    // el nombre queda fuera de la vista: se angosta la columna para que entren los dos.
                                    val fit = (maxHeight * 0.6f) * look.coverAspect
                                    val preferred = if (wide) look.minCard else 140.dp
                                    // El papel cambia apenas de tono en Grafito para despegarse de la tarjeta.
                                    val raised = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb()
                                    val cardColors = remember(colors, look, raised) {
                                        if (look.card == CardStyle.BOXED && colors == stylePaper(UiStyle.GRAFITO)) colors.copy(sheet = raised) else colors
                                    }
                                    LazyVerticalGrid(
                                        columns = GridCells.Adaptive(minOf(preferred, maxOf(112.dp, fit))),
                                        state = grid,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(start = margin, top = 12.dp, end = margin, bottom = if (newInHeader) 16.dp else 96.dp),
                                        horizontalArrangement = Arrangement.spacedBy(if (wide) look.gap else 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(if (wide) look.gap else 16.dp),
                                    ) {
                                        itemsIndexed(shown, key = { _, it -> it.nb.id }, contentType = { _, _ -> "tapa" }) { index, item ->
                                            GridReorderItem(gridReorder, item.nb.id) {
                                                NotebookCard(
                                                    item, look, cardColors, actions, movable,
                                                    handle = if (movable) Modifier.dragHandle(gridReorder, item.nb.id) else null,
                                                    position = if (movable) positionLabel(index, shown.size) else null,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (!newInHeader) {
                            NewNotebookButton(Modifier.align(Alignment.BottomEnd).padding(if (wide) 24.dp else 16.dp)) {
                                dialog = HomeDialog.NewNotebook
                            }
                        }
                    }
                }
            }
        }
    }

    val close = { dialog = null }
    when (val d = dialog) {
        null -> Unit
        HomeDialog.NewNotebook -> NewNotebookDialog(settings.paper) { name, paper ->
            close()
            // Un cuaderno nuevo queda en la carpeta que se está mirando.
            val folderId = filter.takeIf { it != FILTER_ALL && it != FILTER_NONE }
            if (name != null) scope.launch {
                val id = withContext(Dispatchers.IO) { runCatching { repo.createNotebook(name, paper, folderId).id } }
                id.onSuccess { onOpen(it, null) }.onFailure { Toast.makeText(context, "No se pudo crear: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
        is HomeDialog.Rename -> NameDialog("Renombrar", d.notebook.name) { name ->
            close()
            if (name != null) io("Cuaderno renombrado", "No se pudo renombrar") { repo.renameNotebook(d.notebook.id, name) }
        }
        HomeDialog.NewFolder -> NameDialog("Nueva carpeta", "") { name ->
            close()
            if (name != null) io("Carpeta creada", "No se pudo crear") { filter = repo.addFolder(name).id }
        }
        is HomeDialog.Subfolder -> NameDialog("Nueva subcarpeta", "") { name ->
            close()
            if (name != null) io("Subcarpeta creada", "No se pudo crear") { filter = repo.addFolder(name, parentId = d.parent.id).id }
        }
        is HomeDialog.RenameFolder -> NameDialog("Renombrar carpeta", d.folder.name) { name ->
            close()
            if (name != null) io("Carpeta renombrada", "No se pudo renombrar") { repo.renameFolder(d.folder.id, name) }
        }
        is HomeDialog.RecolorFolder -> FolderColorDialog(d.folder, onPick = { c ->
            close()
            io("Color cambiado", "No se pudo cambiar") { repo.recolorFolder(d.folder.id, c) }
        }, close)
        is HomeDialog.MoveFolder -> {
            val folder = d.folder
            val forbidden = folders.descendants(folder.id)
            val options = listOf<Folder?>(null) + tree.filter { it.id !in forbidden && runCatching { folders.moved(folder.id, it.id) }.isSuccess }
            PickFolderDialog("Mover «${folder.name}»", folders, options, folder.parentId, "Raíz", onPick = { target ->
                close()
                io("Carpeta movida", "No se pudo mover") { repo.moveFolder(folder.id, target?.id) }
            }, close)
        }
        is HomeDialog.Move -> {
            val nb = d.notebook
            PickFolderDialog("Mover «${nb.name}»", folders, listOf<Folder?>(null) + tree, nb.folderId?.takeIf { folders[it] != null }, "Sin carpeta", onPick = { f ->
                close()
                io("Cuaderno movido", "No se pudo mover") { repo.moveToFolder(nb.id, f?.id) }
            }, close)
        }
        is HomeDialog.Cover -> CoverDialog(
            d.notebook,
            onFirstPage = {
                close()
                io("Portada cambiada", "No se pudo cambiar") { repo.clearCover(d.notebook.id) }
            },
            onImage = {
                close()
                coverId = d.notebook.id
                coverLauncher.launch(arrayOf("image/*"))
            },
            onRemoveImage = {
                close()
                io("Imagen quitada", "No se pudo quitar") { repo.clearCover(d.notebook.id) }
            },
            close,
        )
        is HomeDialog.Delete -> DeleteNotebookDialog(d.notebook, onDelete = {
            close()
            io("Cuaderno eliminado", "No se pudo eliminar") { repo.deleteNotebook(d.notebook.id) }
        }, close)
    }
}

/** El tiempo de arranque hasta la lista de cuadernos ya quedó en el registro. */
private var startupLogged = false
