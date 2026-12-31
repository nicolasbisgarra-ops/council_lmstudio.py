@file:OptIn(ExperimentalMaterial3Api::class)

package io.trazo.app.ui

import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import io.trazo.app.data.UiStyle
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.trazo.app.data.HomeData
import io.trazo.app.data.NotebookSummary
import io.trazo.app.ink.PaperColors
import io.trazo.app.trazo
import io.trazo.core.Folder
import io.trazo.core.FolderCatalog
import io.trazo.core.FolderNotEmptyException
import io.trazo.core.PdfImport
import io.trazo.core.Notebook
import io.trazo.core.NoteSearch
import io.trazo.core.NotebookOrder
import io.trazo.core.Paper
import java.io.File
import io.trazo.core.moveItem
import io.trazo.core.positionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Orden de la lista de cuadernos. */
private enum class NotebookSort(val label: String) { RECENT("Recientes"), NAME("Nombre"), MANUAL("Manual (arrastrar)") }

/** Filtros de la fila de carpetas que no son una carpeta. */
private const val FILTER_ALL = "\u0000todos"
private const val FILTER_NONE = "\u0000sin-carpeta"

/** Colores para las carpetas. */
private val FOLDER_COLORS = listOf(
    0xFF607D8BL, 0xFFE53935L, 0xFFFB8C00L, 0xFFFDD835L, 0xFF43A047L, 0xFF00ACC1L, 0xFF1E88E5L, 0xFF8E24AAL, 0xFFD81B60L,
)

@Composable
fun NotebookListScreen(onOpen: (String, Int?) -> Unit, onPatterns: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val repo = context.trazo.repository
    val settings by context.trazo.settings.settings.collectAsState()
    // La lista precargada al arrancar ya está en el primer cuadro.
    val preloaded = remember { repo.home.value }
    var items by remember { mutableStateOf(preloaded?.notebooks.orEmpty()) }
    var loaded by remember { mutableStateOf(preloaded != null) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NotebookSummary?>(null) }
    var deleting by remember { mutableStateOf<NotebookSummary?>(null) }
    var folders by remember { mutableStateOf(preloaded?.folders ?: FolderCatalog()) }
    var order by remember { mutableStateOf(preloaded?.order.orEmpty()) }
    var pendingOrderRevision by remember { mutableStateOf<Long?>(null) }
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var addingFolder by remember { mutableStateOf(false) }
    var addingSubfolderOf by remember { mutableStateOf<Folder?>(null) }
    var folderMenu by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Folder?>(null) }
    var recoloringFolder by remember { mutableStateOf<Folder?>(null) }
    var movingFolder by remember { mutableStateOf<Folder?>(null) }
    var moving by remember { mutableStateOf<NotebookSummary?>(null) }
    var coverFor by remember { mutableStateOf<NotebookSummary?>(null) }
    var coverId by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(NotebookSort.MANUAL) }
    var menu by remember { mutableStateOf(false) }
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

    val shown = remember(items, query, sort, filter, order, folders) {
        val q = searchKey(query)
        val inFolder = when (filter) {
            FILTER_ALL -> items
            FILTER_NONE -> items.filter { it.folderId == null || folders[it.folderId] == null }
            else -> {
                val sub = folders.descendants(filter)
                items.filter { it.folderId in sub }
            }
        }
        val filtered = if (q.isEmpty()) inFolder else inFolder.filter { searchKey(it.name).contains(q) }
        when (sort) {
            NotebookSort.RECENT -> filtered.sortedByDescending { it.updatedAt }
            NotebookSort.NAME -> filtered.sortedBy { searchKey(it.name) }
            NotebookSort.MANUAL -> NotebookOrder.sorted(filtered, order, { it.id }, { it.updatedAt })
        }
    }

    // Índice de lo escrito a mano: se arma una vez al abrir la búsqueda (y si cambian los cuadernos).
    var contentIndex by remember { mutableStateOf<List<NoteSearch.Entry>?>(null) }
    LaunchedEffect(searching, items) {
        if (!searching) return@LaunchedEffect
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
    val manualList = rememberLazyListState()
    // Arrastrar reacomoda solo los cuadernos que se ven (carpeta elegida); el resto queda en su lugar.
    val reorder = rememberReorderableState(manualList) { from, to ->
        if (sort == NotebookSort.MANUAL && query.isBlank()) {
            // Se relee [order] en cada paso: puede haber varios movimientos antes de recomponer.
            val full = NotebookOrder.sorted(items, order, { it.id }, { it.updatedAt }).map { it.id }
            val visibleIds = shown.mapTo(HashSet()) { it.id }
            order = NotebookOrder.withSubset(full, moveItem(full.filter { it in visibleIds }, from, to))
            orderDirty = true
        }
    }
    PersistReorderOnEnd(reorder, { orderDirty }) {
        val next = order
        orderDirty = false
        val revision = repo.beginManualOrderSave()
        pendingOrderRevision = revision
        scope.launch {
            val error = withContext(Dispatchers.IO) { runCatching { repo.saveManualOrder(next, revision) }.exceptionOrNull() }
            if (pendingOrderRevision == revision) pendingOrderRevision = null
            if (error != null) Toast.makeText(context, "No se pudo guardar el orden: ${error.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Sube o baja un cuaderno un lugar entre los que se ven, en el orden manual completo. */
    fun shift(nb: NotebookSummary, delta: Int) {
        if (query.isNotBlank()) return // La búsqueda no permite ordenar un subconjunto incompleto.
        val i = shown.indexOfFirst { it.id == nb.id }
        val j = i + delta
        if (i < 0 || j !in shown.indices) return
        val full = NotebookOrder.sorted(items, order, { it.id }, { it.updatedAt }).map { it.id }
        // Reordenar solo lo visible; los elementos ocultos conservan su posición en el orden completo.
        val next = NotebookOrder.withSubset(full, moveItem(shown.map { it.id }, i, j))
        order = next
        val revision = repo.beginManualOrderSave()
        pendingOrderRevision = revision
        scope.launch {
            val error = withContext(Dispatchers.IO) { runCatching { repo.saveManualOrder(next, revision) }.exceptionOrNull() }
            if (pendingOrderRevision == revision) pendingOrderRevision = null
            if (error != null) Toast.makeText(context, "No se pudo guardar el orden: ${error.message}", Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        SearchField(query, { query = it }, "Buscar cuaderno", Modifier.fillMaxWidth().padding(end = 4.dp))
                    } else {
                        Column {
                            Text("Cuadernos")
                            Text(
                                if (items.size == 1) "1 cuaderno" else "${items.size} cuadernos",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (searching) {
                        IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Filled.Close, "Cerrar búsqueda") }
                    } else {
                        IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Buscar") }
                    }
                    Box {
                        // Compacto y pegado al título para que no empuje el texto ni quede debajo.
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.MoreVert, "Más opciones") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = LocalUiStyle.current.menuShape) {
                            NotebookSort.entries.forEach { o ->
                                DropdownMenuItem(
                                    text = { Text("Ordenar: ${o.label}") },
                                    leadingIcon = { Icon(TrazoIcons.Sort, null) },
                                    trailingIcon = if (sort == o) {
                                        { Icon(Icons.Filled.Check, "Elegido") }
                                    } else null,
                                    onClick = { menu = false; sort = o },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Importar cuaderno…") },
                                leadingIcon = { Icon(TrazoIcons.Import, null) },
                                onClick = { menu = false; importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            )
                            DropdownMenuItem(
                                text = { Text("Importar PDF para anotar…") },
                                leadingIcon = { Icon(TrazoIcons.Import, null) },
                                onClick = { menu = false; pdfLauncher.launch(arrayOf("application/pdf")) },
                            )
                            DropdownMenuItem(
                                text = { Text("Biblioteca de patrones") },
                                leadingIcon = { Icon(TrazoIcons.Patterns, null) },
                                onClick = { menu = false; onPatterns() },
                            )
                            DropdownMenuItem(
                                text = { Text("Preferencias") },
                                leadingIcon = { Icon(Icons.Filled.Settings, null) },
                                onClick = { menu = false; onSettings() },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
        floatingActionButton = {
            val style = LocalUiStyle.current
            val fabShape = style.fabShape
            if (fabShape == null) {
                ExtendedFloatingActionButton(
                    onClick = { creating = true },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("Nuevo cuaderno") },
                )
            } else {
                // Los estilos usan el color de acento lleno, como en sus diseños.
                ExtendedFloatingActionButton(
                    onClick = { creating = true },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("Nuevo cuaderno") },
                    shape = fabShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
    ) { padding ->
        when {
            loaded && items.isEmpty() -> EmptyState(Modifier.padding(padding))
            else -> Column(Modifier.padding(padding).fillMaxSize()) {
              FolderRow(
                  folders, filter, onSelect = { filter = it }, onAdd = { addingFolder = true },
                  onAddSubfolder = { addingSubfolderOf = it },
                  menuOpen = folderMenu, onMenu = { folderMenu = it },
                  onRename = { renamingFolder = it }, onRecolor = { recoloringFolder = it },
                  onMove = { movingFolder = it },
                  onDelete = { f ->
                      io("Carpeta eliminada", "No se puede eliminar") {
                          try {
                              repo.deleteFolder(f.id)
                          } catch (e: FolderNotEmptyException) {
                              error("La carpeta tiene ${e.count} ${if (e.count == 1) "cuaderno o subcarpeta" else "cuadernos o subcarpetas"}. Movelos o eliminalos primero.")
                          }
                      }
                  },
              )
              if (searching && query.isNotBlank()) {
                  NoteHits(
                      hits, indexing = contentIndex == null, fill = shown.isEmpty(),
                      onOpen = { e -> onOpen(e.notebookId, e.pageIndex) },
                  )
              }
              if (shown.isEmpty()) {
                  if (!(searching && query.isNotBlank() && (hits.isNotEmpty() || contentIndex == null))) Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                      Text(
                          if (query.isNotBlank()) "No aparece en nombres ni en apuntes." else "No hay cuadernos en esta carpeta.",
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                  }
              } else if (sort == NotebookSort.MANUAL) LazyColumn(
                state = manualList,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                itemsIndexed(shown, key = { _, nb -> nb.id }) { index, nb ->
                    ReorderableItem(reorder, nb.id) { _ ->
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                if (query.isBlank()) Icon(
                                    Icons.Filled.Menu, "Mover ${nb.name}",
                                    Modifier.dragHandle(reorder, nb.id).padding(12.dp).size(24.dp),
                                )
                                Text(positionLabel(index, shown.size), style = MaterialTheme.typography.labelSmall)
                            }
                            NotebookCard(
                                nb, colors, compact = true,
                                onOpen = { onOpen(nb.id, null) },
                                onRename = { renaming = nb },
                                onExport = { exportId = nb.id; exportLauncher.launch("${nb.name}.trazo") },
                                onDelete = { deleting = nb },
                                onMove = { moving = nb },
                                onCover = { coverFor = nb },
                                onShift = if (query.isBlank()) ({ d: Int -> shift(nb, d) }) else null,
                            )
                        }
                    }
                }
              } else BoxWithConstraints(Modifier.fillMaxSize()) {
                // En pantallas bajas (teléfono horizontal) la tapa a 168 dp de ancho ocupa toda la
                // altura y el nombre queda fuera de la vista: se angosta la columna para que entren
                // la tapa y su nombre.
                val fitWidth = (maxHeight * 0.6f) * (Notebook.PAGE_WIDTH / Notebook.PAGE_HEIGHT)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minOf(168.dp, maxOf(112.dp, fitWidth))),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(shown, key = { it.id }) { nb ->
                        NotebookCard(
                            nb, colors,
                            onOpen = { onOpen(nb.id, null) },
                            onRename = { renaming = nb },
                            onExport = { exportId = nb.id; exportLauncher.launch("${nb.name}.trazo") },
                            onDelete = { deleting = nb },
                            onMove = { moving = nb },
                            onCover = { coverFor = nb },
                            onShift = null,
                        )
                    }
                }
              }
            }
        }
    }

    if (creating) {
        NewNotebookDialog(settings.paper) { name, paper ->
            creating = false
            // Un cuaderno nuevo queda en la carpeta que se está mirando.
            val folderId = filter.takeIf { it != FILTER_ALL && it != FILTER_NONE }
            if (name != null) scope.launch {
                val id = withContext(Dispatchers.IO) { runCatching { repo.createNotebook(name, paper, folderId).id } }
                id.onSuccess { onOpen(it, null) }.onFailure { Toast.makeText(context, "No se pudo crear: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }
    renaming?.let { nb ->
        NameDialog("Renombrar", nb.name) { name ->
            renaming = null
            if (name != null) io("Cuaderno renombrado", "No se pudo renombrar") { repo.renameNotebook(nb.id, name) }
        }
    }
    if (addingFolder) {
        NameDialog("Nueva carpeta", "") { name ->
            addingFolder = false
            if (name != null) io("Carpeta creada", "No se pudo crear") { filter = repo.addFolder(name).id }
        }
    }
    addingSubfolderOf?.let { parent ->
        NameDialog("Nueva subcarpeta", "") { name ->
            addingSubfolderOf = null
            if (name != null) io("Subcarpeta creada", "No se pudo crear") { filter = repo.addFolder(name, parentId = parent.id).id }
        }
    }
    renamingFolder?.let { f ->
        NameDialog("Renombrar carpeta", f.name) { name ->
            renamingFolder = null
            if (name != null) io("Carpeta renombrada", "No se pudo renombrar") { repo.renameFolder(f.id, name) }
        }
    }
    recoloringFolder?.let { f ->
        AlertDialog(
            onDismissRequest = { recoloringFolder = null },
            title = { Text("Color de «${f.name}»") },
            text = {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FOLDER_COLORS.forEach { c ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(Color(c.toInt()))
                                .border(if (c == f.colorArgb) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable {
                                    recoloringFolder = null
                                    io("Color cambiado", "No se pudo cambiar") { repo.recolorFolder(f.id, c) }
                                },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { recoloringFolder = null }) { Text("Cerrar") } },
        )
    }
    movingFolder?.let { folder ->
        val forbidden = folders.descendants(folder.id)
        val options = listOf<Folder?>(null) + folders.treeOrder().filter {
            it.id !in forbidden && runCatching { folders.moved(folder.id, it.id) }.isSuccess
        }
        AlertDialog(
            onDismissRequest = { movingFolder = null },
            title = { Text("Mover «${folder.name}»") },
            text = {
                Column {
                    options.forEach { target ->
                        val selected = folder.parentId == target?.id
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                                movingFolder = null
                                io("Carpeta movida", "No se pudo mover") { repo.moveFolder(folder.id, target?.id) }
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            if (target != null) Box(Modifier.padding(start = 8.dp).size(12.dp).clip(CircleShape).background(Color(target.colorArgb.toInt())))
                            val label = if (target == null) "Raíz" else folderLabel(folders, target)
                            Text(label, Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { movingFolder = null }) { Text("Cancelar") } },
        )
    }
    moving?.let { nb ->
        val options = listOf<Folder?>(null) + folders.treeOrder()
        AlertDialog(
            onDismissRequest = { moving = null },
            title = { Text("Mover «${nb.name}»") },
            text = {
                Column {
                    options.forEach { f ->
                        val selected = (nb.folderId?.takeIf { folders[it] != null }) == f?.id
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                                moving = null
                                io("Cuaderno movido", "No se pudo mover") { repo.moveToFolder(nb.id, f?.id) }
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            if (f != null) Box(Modifier.padding(start = 8.dp).size(12.dp).clip(CircleShape).background(Color(f.colorArgb.toInt())))
                            Text(if (f == null) "Sin carpeta" else folderLabel(folders, f), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moving = null }) { Text("Cancelar") } },
        )
    }
    coverFor?.let { nb ->
        AlertDialog(
            onDismissRequest = { coverFor = null },
            title = { Text("Portada de «${nb.name}»") },
            text = {
                Column {
                    DropdownMenuItem(text = { Text("Usar primera hoja") }, leadingIcon = { Icon(TrazoIcons.Notebook, null) }, onClick = {
                        coverFor = null
                        io("Portada cambiada", "No se pudo cambiar") { repo.clearCover(nb.id) }
                    })
                    DropdownMenuItem(text = { Text("Elegir imagen…") }, leadingIcon = { Icon(TrazoIcons.Import, null) }, onClick = {
                        coverFor = null
                        coverId = nb.id
                        coverLauncher.launch(arrayOf("image/*"))
                    })
                    if (nb.coverFile != null) {
                        DropdownMenuItem(text = { Text("Quitar imagen") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = {
                            coverFor = null
                            io("Imagen quitada", "No se pudo quitar") { repo.clearCover(nb.id) }
                        })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { coverFor = null }) { Text("Cancelar") } },
        )
    }
    deleting?.let { nb ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Eliminar «${nb.name}»?") },
            text = { Text("Se borran sus páginas y trazos de este dispositivo.") },
            confirmButton = { TextButton(onClick = { deleting = null; io("Cuaderno eliminado", "No se pudo eliminar") { repo.deleteNotebook(nb.id) } }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

/** Tapa del cuaderno: la primera página como miniatura real (papel y tinta) y su menú. */
@Composable
private fun NotebookCard(
    nb: NotebookSummary,
    colors: PaperColors,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onMove: () -> Unit,
    onCover: () -> Unit,
    /** Subir (-1) o bajar (+1) en el orden manual; null fuera de ese orden. */
    onShift: ((Int) -> Unit)?,
    compact: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    val style = LocalUiStyle.current
    @Composable
    fun cover(modifier: Modifier) {
        val shape = RoundedCornerShape(style.coverRadius)
        // Suizo marca la tapa con un filete negro en vez de sombra; Pastel y Flotante la apoyan más suave.
        val elevation = when (style) {
            UiStyle.SUIZO -> 0.dp
            UiStyle.PASTEL, UiStyle.FLOTANTE -> 2.dp
            else -> 4.dp
        }
        Surface(
            onClick = onOpen,
            shape = shape,
            border = if (style == UiStyle.SUIZO) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
            modifier = modifier.aspectRatio(Notebook.PAGE_WIDTH / Notebook.PAGE_HEIGHT).shadow(elevation, shape),
        ) {
            Box {
                val cover = coverBitmap(nb.coverFile)
                if (cover != null) {
                    Image(cover, "Portada de ${nb.name}", Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop)
                } else {
                    HomeCover(nb, colors, Modifier.fillMaxSize().clip(shape))
                }
                // Papel: lomo de cuaderno a la izquierda; Suizo: una franja roja fina.
                when (style) {
                    UiStyle.PAPEL -> Box(Modifier.fillMaxHeight().width(6.dp).background(MaterialTheme.colorScheme.primary))
                    UiStyle.SUIZO -> Box(Modifier.fillMaxHeight().width(4.dp).background(MaterialTheme.colorScheme.secondary))
                    else -> Unit
                }
            }
        }
    }
    @Composable
    fun details(modifier: Modifier) {
        Row(modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
            // El nombre también abre el cuaderno, no solo la miniatura.
            Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpen).padding(start = 2.dp)) {
                Text(nb.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (nb.pageCount == 1) "1 pág." else "${nb.pageCount} págs.") + " · " + whenText(nb.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                // Compacto y pegado al título para que no empuje el texto ni quede debajo.
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.MoreVert, "Opciones de ${nb.name}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = LocalUiStyle.current.menuShape) {
                    DropdownMenuItem(text = { Text("Renombrar") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Mover a carpeta…") }, leadingIcon = { Icon(TrazoIcons.Notebook, null) }, onClick = { menu = false; onMove() })
                    DropdownMenuItem(text = { Text("Portada…") }, leadingIcon = { Icon(TrazoIcons.Import, null) }, onClick = { menu = false; onCover() })
                    if (onShift != null) {
                        DropdownMenuItem(text = { Text("Subir") }, onClick = { menu = false; onShift(-1) })
                        DropdownMenuItem(text = { Text("Bajar") }, onClick = { menu = false; onShift(1) })
                    }
                    DropdownMenuItem(text = { Text("Exportar…") }, leadingIcon = { Icon(TrazoIcons.Export, null) }, onClick = { menu = false; onExport() })
                    DropdownMenuItem(text = { Text("Eliminar…") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
    if (compact) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            cover(Modifier.width(72.dp))
            details(Modifier.weight(1f))
        }
    } else {
        Column {
            cover(Modifier.fillMaxWidth())
            details(Modifier.fillMaxWidth())
        }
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

private fun folderLabel(folders: FolderCatalog, folder: Folder): String {
    val depth = (folders.path(folder.id).size - 1).coerceAtLeast(0)
    return if (depth == 0) folder.name else "${"  ".repeat(depth - 1)}↳ ${folder.name}"
}

/** Fila de carpetas: Todos, Sin carpeta, cada carpeta y «+ Carpeta»; la elegida tiene su menú y su ruta. */
@Composable
private fun FolderRow(
    folders: FolderCatalog,
    filter: String,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onAddSubfolder: (Folder) -> Unit,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onRename: (Folder) -> Unit,
    onRecolor: (Folder) -> Unit,
    onMove: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
) {
    val current = folders[filter]
    val path = remember(folders, current) { current?.let { folders.path(it.id) }.orEmpty() }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = filter == FILTER_ALL, onClick = { onSelect(FILTER_ALL) }, label = { Text("Todos") })
                FilterChip(selected = filter == FILTER_NONE, onClick = { onSelect(FILTER_NONE) }, label = { Text("Sin carpeta") })
                folders.treeOrder().forEach { f ->
                    FilterChip(
                        selected = filter == f.id,
                        onClick = { onSelect(f.id) },
                        label = { Text(folderLabel(folders, f), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(Color(f.colorArgb.toInt()))) },
                    )
                }
                FilterChip(selected = false, onClick = onAdd, label = { Text("Carpeta") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) })
            }
            if (current != null) {
                Box(Modifier.padding(end = 8.dp)) {
                    IconButton(onClick = { onMenu(true) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.MoreVert, "Opciones de la carpeta ${current.name}") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }, shape = LocalUiStyle.current.menuShape) {
                        DropdownMenuItem(text = { Text("Nueva subcarpeta") }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = { onMenu(false); onAddSubfolder(current) })
                        DropdownMenuItem(text = { Text("Mover a…") }, onClick = { onMenu(false); onMove(current) })
                        DropdownMenuItem(text = { Text("Renombrar") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { onMenu(false); onRename(current) })
                        DropdownMenuItem(text = { Text("Color") }, onClick = { onMenu(false); onRecolor(current) })
                        DropdownMenuItem(text = { Text("Eliminar") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { onMenu(false); onDelete(current) })
                    }
                }
            }
        }
        if (path.isNotEmpty()) {
            Text(
                path.joinToString(" › ") { it.name },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
    }
}

/** "ahora", "hace 5 min", "ayer"… en castellano, como el resto de la interfaz. */
private fun whenText(time: Long): String {
    val ago = System.currentTimeMillis() - time
    return when {
        ago < DateUtils.MINUTE_IN_MILLIS -> "ahora"
        ago < DateUtils.HOUR_IN_MILLIS -> "hace ${ago / DateUtils.MINUTE_IN_MILLIS} min"
        ago < DateUtils.DAY_IN_MILLIS -> "hace ${ago / DateUtils.HOUR_IN_MILLIS} h"
        ago < 2 * DateUtils.DAY_IN_MILLIS -> "ayer"
        ago < DateUtils.WEEK_IN_MILLIS -> "hace ${ago / DateUtils.DAY_IN_MILLIS} días"
        else -> java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("es")).format(java.util.Date(time))
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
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

/** Nombre y papel de un cuaderno nuevo. */
@Composable
private fun NewNotebookDialog(defaultPaper: Paper, onResult: (String?, Paper) -> Unit) {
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

/** Renglones escritos a mano que contienen la búsqueda; tocar uno abre esa hoja. */
@Composable
private fun NoteHits(hits: List<NoteSearch.Entry>, indexing: Boolean, fill: Boolean, onOpen: (NoteSearch.Entry) -> Unit) {
    if (!indexing && hits.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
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

/** El tiempo de arranque hasta la lista de cuadernos ya quedó en el registro. */
private var startupLogged = false
