package io.trazo.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.AtomicFile
import io.trazo.core.CoverKind
import io.trazo.core.Covers
import io.trazo.core.Folder
import io.trazo.core.FolderCatalog
import io.trazo.core.IdGenerator
import io.trazo.core.InkPattern
import io.trazo.core.Notebook
import io.trazo.core.Page
import io.trazo.core.PageImages
import io.trazo.core.imageAssets
import io.trazo.core.Paper
import io.trazo.core.PatternCategory
import io.trazo.core.PatternLibrary
import io.trazo.core.PatternUpgrades
import io.trazo.core.PdfImport
import io.trazo.core.PresetPatterns
import io.trazo.core.LazyNotebook
import io.trazo.core.NotebookIndex
import io.trazo.core.NotebookOrder
import io.trazo.core.TrazoFormat
import io.trazo.core.normalizedCover
import io.trazo.core.remapPatternIds
import io.trazo.core.sync.NotebookPrint
import io.trazo.core.sync.SyncHash
import io.trazo.core.sync.SyncKey
import io.trazo.core.sync.SyncMerge
import io.trazo.core.sync.SyncProtocol
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class NotebookSummary(
    val id: String,
    val name: String,
    val pageCount: Int,
    val updatedAt: Long,
    /** La primera hoja para la miniatura; se decodifica recién cuando una tarjeta la pide. */
    val thumbnail: Thumbnail,
    val paper: Paper = Paper.LINES,
    val folderId: String? = null,
    /** Archivo de la portada elegida; null muestra la primera hoja. */
    val coverFile: File? = null,
    /** Cambia cuando cambia el archivo del cuaderno: forma parte de la clave de la miniatura guardada. */
    val stamp: String = "",
) {
    /** Decodifica la primera hoja si todavía no se hizo: no llamar desde el hilo principal. */
    val firstPage: Page get() = thumbnail.page
}

/**
 * La primera hoja de un cuaderno, decodificada una sola vez y recién cuando hace falta. Antes la lista
 * decodificaba las primeras hojas de todos los cuadernos antes de mostrarse: ~3 s en cada arranque en frío.
 */
class Thumbnail(private val read: () -> String) {
    constructor(json: String) : this({ json })

    /** El texto de la primera hoja sin dejar nada en memoria; null si no se puede leer. */
    fun readJson(): String? = runCatching(read).onFailure { android.util.Log.w("Trazo", "Miniatura ilegible", it) }.getOrNull()

    /** La hoja, o una vacía si no se puede leer (la miniatura queda en blanco en vez de cerrar la app). */
    val page: Page by lazy {
        runCatching { TrazoFormat.decodePage(read()) }
            .onFailure { android.util.Log.w("Trazo", "Miniatura ilegible", it) }
            .getOrElse { Page(id = "") }
    }
    @Volatile private var decodedInk: List<io.trazo.core.InkStroke>? = null
    /** La tinta a dibujar en la miniatura; decodifica la hoja la primera vez. */
    val ink: List<io.trazo.core.InkStroke> get() = decodedInk ?: page.allInk.also { decodedInk = it }
    /** La tinta si ya se decodificó; null si todavía hay que decodificarla (fuera del hilo principal). */
    val inkIfDecoded: List<io.trazo.core.InkStroke>? get() = decodedInk
}

/** Todo lo que muestra el inicio, leído de una vez. */
data class HomeData(val notebooks: List<NotebookSummary>, val folders: FolderCatalog, val order: List<String>)

/**
 * Persistencia local, offline. Cada cuaderno es un JSON versionado escrito de forma atómica
 * ([AtomicFile]); la biblioteca de patrones vive en `patterns.json` y `presets-version` recuerda qué
 * versión de la biblioteca de partida ([PresetPatterns]) ya se instaló. Se guardan los trazos
 * originales, nunca solo una imagen.
 */
class TrazoRepository(root: File) {
    private val notebooksDir = File(root, "notebooks").apply { mkdirs() }
    private val patternsFile = AtomicFile(File(root, "patterns.json"))
    private val presetsFile = File(root, "presets-version")
    private val foldersFile = AtomicFile(File(root, "folders.json"))
    private val orderFile = AtomicFile(File(root, "notebook-order.json"))
    private val coversDir = File(root, "covers").apply { mkdirs() }
    /** Imágenes de las hojas, por contenido: `images/<sha256>.webp|png`. */
    val imagesDir = File(root, "images").apply { mkdirs() }
    private val lock = Any()
    private val manualOrderRevision = AtomicLong()

    // ------------------------------------------------------------------ guardado del editor en segundo plano

    /**
     * Guardados del editor que todavía no llegaron a disco: el más nuevo por cuaderno (uno más nuevo reemplaza
     * al anterior sin escribirlo). Los escribe el hilo `trazo-save`; y cualquier operación que toma el candado
     * los escribe antes ([locked]), así que quien lee un cuaderno (la lista, la sincronización, otra pantalla)
     * siempre ve lo último que se dibujó, aunque el guardado todavía no haya corrido.
     */
    private val pendingSaves = java.util.concurrent.ConcurrentHashMap<String, PendingSave>()

    private class PendingSave(val notebook: LazyNotebook, val onResult: (Boolean) -> Unit)

    /** La biblioteca de patrones cambió en memoria y falta escribirla (va por la misma cola). */
    private val patternsDirty = java.util.concurrent.atomic.AtomicBoolean()

    /** Un solo hilo de escritura: los guardados salen en orden y nunca dos a la vez. Se apaga si no hay trabajo. */
    private val saveWriter = java.util.concurrent.ThreadPoolExecutor(
        1, 1, 30L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
    ) { r ->
        // Prioridad de fondo: el guardado no le quita tiempo de núcleo grande al hilo que dibuja la tinta.
        Thread({ runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }; r.run() }, "trazo-save")
            .apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    /**
     * Guarda el cuaderno sin frenar a quien llama (el hilo principal al salir del editor o pasar a segundo
     * plano). [onResult] avisa si llegó a disco; puede llamarse desde otro hilo, y no se llama si un guardado
     * más nuevo del mismo cuaderno lo reemplazó antes de escribirse. El [java.util.concurrent.Future] termina
     * cuando la escritura terminó (o la reemplazó una más nueva que ya se escribió).
     */
    fun saveLazyAsync(n: LazyNotebook, onResult: (Boolean) -> Unit = {}): java.util.concurrent.Future<*> {
        pendingSaves[n.id] = PendingSave(n, onResult)
        return saveWriter.submit(Runnable { locked { } })
    }

    /** Toma el candado general después de escribir los guardados pendientes del editor. */
    private inline fun <T> locked(block: () -> T): T = synchronized(lock) {
        flushPendingSavesLocked()
        block()
    }

    /** Escribe lo que quede pendiente (también lo que falló antes), sin frenar a quien llama. */
    fun flushPendingAsync(): java.util.concurrent.Future<*> = saveWriter.submit(Runnable { locked { } })

    private fun savePatternsAsync() {
        patternsDirty.set(true)
        flushPendingAsync()
    }

    private fun flushPendingSavesLocked() {
        // Se escribe siempre el último estado, así que el orden de las ediciones se respeta solo.
        if (patternsDirty.compareAndSet(true, false)) {
            runCatching { writePatternsFile(_patterns.value) }.onFailure {
                patternsDirty.set(true)
                runCatching { android.util.Log.e("Trazo", "No se pudieron guardar los patrones", it) }
            }
        }
        if (pendingSaves.isEmpty()) return
        for (id in pendingSaves.keys.toList()) {
            val pending = pendingSaves.remove(id) ?: continue
            val ok = try {
                writeNotebook(fileFor(id), pending.notebook)
                true
            } catch (t: Throwable) {
                // Disco lleno, sin memoria...: el editor sigue con los cambios y vuelve a intentar en el próximo guardado.
                runCatching { android.util.Log.e("Trazo", "No se pudo guardar el cuaderno $id", t) }
                false
            }
            runCatching { pending.onResult(ok) }
        }
    }

    private val _patterns = MutableStateFlow(loadPatterns())
    val patterns: StateFlow<List<InkPattern>> = _patterns.asStateFlow()

    // ------------------------------------------------------------------ patrones

    private fun loadPatterns(): List<InkPattern> = locked {
        val fresh = !patternsFile.baseFile.exists()
        val decoded = if (fresh) emptyList() else {
            runCatching { TrazoFormat.decodePatterns(patternsFile.readFully().toString(Charsets.UTF_8)) }
                .getOrElse { return PresetPatterns.install(emptyList(), 0) }
        }
        // Una biblioteca guardada antes de existir `presets-version` ya tiene el núcleo (versión 1).
        val installed = if (fresh) 0 else presetsFile.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 1
        // Primero se completan los guardados con una versión anterior (y los del usuario reciben su nombre),
        // así los signos nuevos ya ven esos nombres al instalarse.
        var list = PatternUpgrades.upgrade(decoded)
        if (installed < PresetPatterns.VERSION) list = PresetPatterns.install(list, installed)
        runCatching {
            if (fresh || list != decoded) writePatternsFile(list)
            if (installed < PresetPatterns.VERSION) presetsFile.writeText(PresetPatterns.VERSION.toString())
        }
        list
    }

    private fun writePatternsFile(list: List<InkPattern>) = write(patternsFile, TrazoFormat.encodePatterns(list))

    /** Cambia la biblioteca sin pisar lo que haya cambiado otro hilo; el archivo se escribe en segundo plano. */
    private fun editPatterns(change: (List<InkPattern>) -> List<InkPattern>) {
        _patterns.update(change)
        savePatternsAsync()
    }

    fun upsertPattern(p: InkPattern) {
        val stamped = p.copy(updatedAt = System.currentTimeMillis())
        editPatterns { list ->
            if (list.none { it.id == p.id }) list + stamped else list.map { if (it.id == p.id) stamped else it }
        }
    }

    fun deletePattern(id: String) = editPatterns { list -> list.filterNot { it.id == id } }

    fun setPatternEnabled(id: String, enabled: Boolean) {
        _patterns.value.firstOrNull { it.id == id }?.let { upsertPattern(it.copy(enabled = enabled)) }
    }

    /** Activa o desactiva de una vez todos los patrones de una sección ([PatternCategory]). */
    fun setCategoryEnabled(category: String, enabled: Boolean) =
        setPatternsEnabled(_patterns.value.filter { PatternCategory.of(it) == category }.map { it.id }, enabled)

    /** Activa o desactiva varios patrones con una sola escritura (una sección o un resultado de búsqueda). */
    fun setPatternsEnabled(ids: Collection<String>, enabled: Boolean) {
        val now = System.currentTimeMillis()
        val wanted = ids.toSet()
        editPatterns { list ->
            list.map { if (it.id in wanted && it.enabled != enabled) it.copy(enabled = enabled, updatedAt = now) else it }
        }
    }

    /** Biblioteca completa como JSON versionado, para llevar los patrones a otro dispositivo. */
    fun exportPatterns(out: OutputStream) {
        out.write(TrazoFormat.encodePatterns(patterns.value).toByteArray(Charsets.UTF_8))
    }

    /** Fusiona los patrones de un archivo exportado; devuelve cuántos se agregaron. */
    fun importPatterns(input: InputStream): Int =
        mergePatterns(TrazoFormat.decodePatterns(input))

    private fun mergePatterns(incoming: List<InkPattern>): Int = locked {
        val before = _patterns.value
        val added = PatternLibrary.merge(before, PatternUpgrades.upgrade(incoming)).drop(before.size)
        addImported(added)
        added.size
    }

    /** Para pruebas: corre entre que la importación lee la biblioteca y publica lo que agrega. */
    internal var beforeImportPublish: () -> Unit = {}

    /** Agrega solo los patrones nuevos: lo editado o borrado mientras tanto queda como lo dejó el usuario. */
    private fun addImported(added: List<InkPattern>) {
        beforeImportPublish()
        if (added.isEmpty()) return
        editPatterns { list -> list + added.filter { a -> list.none { it.id == a.id } } }
    }

    /** Restaura integral, raíz y fracción y vuelve a agregar los signos que falten, sin tocar los del usuario. */
    fun restoreDefaultPatterns() = editPatterns { PresetPatterns.restore(it) }

    // ------------------------------------------------------------------ cuadernos

    private fun fileFor(id: String) = AtomicFile(File(notebooksDir, "${safe(id)}.trazo.json"))

    private val indexFile = AtomicFile(File(root, "notebook-index.json"))
    /** Lo que muestra el inicio por archivo de cuaderno; ver [NotebookIndex]. Se carga la primera vez. */
    private var index: HashMap<String, NotebookIndex.Entry>? = null
    /** Las miniaturas por archivo: volver al inicio no decodifica otra vez las primeras hojas ya vistas. */
    private val thumbnails = HashMap<String, Pair<NotebookIndex.Entry, Thumbnail>>()

    /**
     * Los cuadernos para la pantalla de inicio. Solo se leen enteros los archivos que cambiaron desde la
     * última vez (o todos, la primera vez que corre esta versión); el resto sale de `notebook-index.json`.
     */
    fun listNotebooks(now: Long = System.currentTimeMillis()): List<NotebookSummary> = locked {
        val idx = index ?: run {
            val t0 = android.os.SystemClock.uptimeMillis()
            HashMap(NotebookIndex.decode(runCatching { indexFile.readFully().toString(Charsets.UTF_8) }.getOrNull()))
                .also { ActionTrace.act("list:index n=${it.size}", (android.os.SystemClock.uptimeMillis() - t0).toFloat()) }
        }.also { index = it }
        var dirty = false
        val seen = HashSet<String>()
        val out = notebooksDir.listFiles { f -> f.name.endsWith(".trazo.json") }.orEmpty().mapNotNull { f ->
            seen += f.name
            val len = f.length()
            val mod = f.lastModified()
            runCatching {
                val cached = idx[f.name]?.takeIf { it.matches(len, mod) && it.pageCount > 0 }
                val entry = cached ?: NotebookIndex.entryOf(
                    f.name, len, mod, readLazyFile(AtomicFile(f)),
                ).also {
                    // Un archivo recién escrito puede cambiar dentro del mismo tic del reloj: no se guarda.
                    if (now - mod > 3_000L && it.pageCount > 0) { idx[f.name] = it; dirty = true }
                }
                if (entry.pageCount == 0) error("sin hojas")
                val thumb = thumbnails[f.name]?.takeIf { it.first == entry }?.second
                    ?: Thumbnail { firstPageJson(f) }.also { thumbnails[f.name] = entry to it }
                val (kind, image) = Covers.normalized(entry.coverKind, entry.coverImage)
                val cover = image?.let { name -> File(coversDir, name) }?.takeIf { c -> kind == CoverKind.IMAGE && c.isFile }
                NotebookSummary(
                    entry.id, entry.name, entry.pageCount, entry.updatedAt, thumb, entry.paper, entry.folderId, cover,
                    "${len}_${mod}_${entry.updatedAt}",
                )
            }.onFailure { android.util.Log.w("Trazo", "Cuaderno ilegible: ${f.name}", it) }.getOrNull()
        }
        if (idx.keys.retainAll(seen)) dirty = true
        thumbnails.keys.retainAll(seen)
        if (dirty) runCatching { write(indexFile, NotebookIndex.encode(idx.values)) }
        out.sortedByDescending { it.updatedAt }
    }

    /**
     * La primera hoja de [f] sin leer las demás. No toma el candado (no frena un guardado): el archivo se
     * reemplaza entero de una vez, y se lee sin AtomicFile, que al abrir puede tocar un guardado en curso.
     */
    private fun firstPageJson(f: File): String =
        runCatching { f.inputStream().buffered(64 * 1024).use { TrazoFormat.readFirstPage(it) } }.getOrNull()
            ?: locked { readLazyFile(AtomicFile(f)).slots[0].json() }

    private val _home = MutableStateFlow<HomeData?>(null)
    /** Lo último leído para el inicio; null hasta la primera lectura. */
    val home: StateFlow<HomeData?> = _home.asStateFlow()

    fun loadHome(): HomeData = locked {
        HomeData(listNotebooks(), folders(), manualOrder()).also { _home.value = it }
    }

    // ------------------------------------------------------------------ carpetas y orden manual

    fun folders(): FolderCatalog = locked {
        FolderCatalog.decode(runCatching { foldersFile.readFully().toString(Charsets.UTF_8) }.getOrNull())
    }

    private fun saveFolders(c: FolderCatalog) = write(foldersFile, FolderCatalog.encode(c))

    fun addFolder(name: String, colorArgb: Long = Folder.DEFAULT_COLOR, parentId: String? = null): Folder = locked {
        val (c, f) = folders().add(name, colorArgb, parentId = parentId)
        saveFolders(c)
        f
    }

    fun moveFolder(id: String, parentId: String?) = locked { saveFolders(folders().moved(id, parentId)) }

    fun renameFolder(id: String, name: String) = locked { saveFolders(folders().renamed(id, name)) }

    fun recolorFolder(id: String, colorArgb: Long) = locked { saveFolders(folders().recolored(id, colorArgb)) }

    /** Elimina una carpeta vacía; si tiene cuadernos lanza [io.trazo.core.FolderNotEmptyException]. */
    fun deleteFolder(id: String) = locked {
        saveFolders(folders().removed(id, listNotebooks().map { it.folderId }))
    }

    /** Mueve el cuaderno a [folderId] (null: «Sin carpeta») sin cambiar su fecha de modificación. */
    fun moveToFolder(id: String, folderId: String?): Unit = locked {
        if (folderId != null && folders()[folderId] == null) return
        loadLazy(id)?.let { if (it.folderId != folderId) saveLazy(it.copy(folderId = folderId)) }
    }

    fun manualOrder(): List<String> = locked {
        NotebookOrder.decode(runCatching { orderFile.readFully().toString(Charsets.UTF_8) }.getOrNull())
    }

    /** Reserva una versión antes de despachar una escritura fuera del hilo principal. */
    fun beginManualOrderSave(): Long = manualOrderRevision.incrementAndGet()

    /** Guarda el orden manual; escrituras de versiones viejas no pueden pisar una más nueva. */
    fun saveManualOrder(ids: List<String>) = saveManualOrder(ids, beginManualOrderSave())

    fun saveManualOrder(ids: List<String>, revision: Long) = locked {
        if (revision == manualOrderRevision.get()) {
            write(orderFile, NotebookOrder.encode(ids))
            _home.update { it?.copy(order = ids) }
        }
    }

    // ------------------------------------------------------------------ portadas

    /**
     * Usa la imagen como portada: se reduce a [Covers.MAX_SIDE] px, se endereza según su EXIF y se guarda
     * como WEBP de hasta [Covers.MAX_BYTES] en `covers/<sha256>.webp`. [open] se llama más de una vez.
     */
    fun setCoverImage(id: String, open: () -> InputStream) {
        val bytes = encodeCover(open) ?: error("La imagen no se pudo leer")
        val name = sha256(bytes) + ".webp"
        locked {
            val n = loadLazy(id) ?: return
            val f = File(coversDir, name)
            if (!f.isFile) write(AtomicFile(f), bytes)
            saveLazy(n.copy(coverKind = CoverKind.IMAGE, coverImage = name))
            n.coverImage?.let { dropCoverIfUnused(it) }
        }
    }

    /** Vuelve a mostrar la primera hoja; la imagen se borra si ningún otro cuaderno la usa. */
    fun clearCover(id: String): Unit = locked {
        val n = loadLazy(id) ?: return
        if (n.coverKind == CoverKind.FIRST_PAGE && n.coverImage == null) return
        saveLazy(n.copy(coverKind = CoverKind.FIRST_PAGE, coverImage = null))
        n.coverImage?.let { dropCoverIfUnused(it) }
    }

    private fun dropCoverIfUnused(name: String) {
        if (!Covers.isValidName(name)) return
        val used = notebooksDir.listFiles { f -> f.name.endsWith(".trazo.json") }.orEmpty().any { f ->
            runCatching { readLazyFile(AtomicFile(f)).coverImage == name }.getOrDefault(true)
        }
        if (!used) File(coversDir, name).delete()
    }

    private fun coverBytes(n: Notebook): ByteArray? =
        n.coverImage?.takeIf { n.coverKind == CoverKind.IMAGE && Covers.isValidName(it) }
            ?.let { File(coversDir, it) }?.takeIf { it.isFile }?.readBytes()

    private fun encodeCover(open: () -> InputStream): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= Covers.MAX_SIDE) sample *= 2
        val decoded = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val orientation = runCatching {
            open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        val scale = minOf(1f, Covers.MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
        if (scale < 1f) m.postScale(scale, scale)
        val bmp = if (m.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        try {
            for (quality in intArrayOf(85, 70, 55, 40)) {
                val out = ByteArrayOutputStream()
                bmp.compress(format, quality, out)
                val bytes = out.toByteArray()
                if (Covers.extensionOf(bytes) == "webp") return bytes
            }
            return null
        } finally {
            if (bmp !== decoded) bmp.recycle()
            decoded.recycle()
        }
    }

    // ------------------------------------------------------------------ imágenes de las hojas

    /** Guarda los bytes (WEBP o PNG) de una imagen de hoja y devuelve su nombre. */
    fun storeImage(bytes: ByteArray): String {
        val ext = PageImages.extensionOf(bytes) ?: error("Formato de imagen no válido")
        require(bytes.size <= PageImages.MAX_BYTES) { "La imagen es demasiado grande" }
        val name = sha256(bytes) + "." + ext
        locked {
            val f = File(imagesDir, name)
            if (!f.isFile) write(AtomicFile(f), bytes)
        }
        return name
    }

    private fun imageBytes(n: Notebook): Map<String, ByteArray> =
        n.imageAssets().filter(PageImages::isValidName).mapNotNull { name ->
            File(imagesDir, name).takeIf { it.isFile }?.let { name to it.readBytes() }
        }.toMap()

    /**
     * Borra las imágenes que ningún cuaderno nombra. Solo las que tienen más de una hora: una recién
     * guardada puede pertenecer a una hoja que todavía no se escribió.
     */
    fun collectUnusedImages(now: Long = System.currentTimeMillis()) {
        val files = imagesDir.listFiles { f -> PageImages.isValidName(f.name) && now - f.lastModified() > 3_600_000L }.orEmpty()
        if (files.isEmpty()) return
        // Primera pasada sin el candado: leer todos los cuadernos puede tardar segundos y, con el candado tomado,
        // frenaba al editor y a la sincronización. Se lee el archivo tal cual (sin AtomicFile, que al abrir puede
        // tocar un guardado en curso) y se anota su tamaño y fecha antes y después de leerlo.
        val scanned = HashMap<String, Pair<Long, Long>>()
        val used = HashSet<String>()
        for (f in notebooksDir.listFiles { f -> f.name.endsWith(".trazo.json") }.orEmpty()) {
            val before = f.length() to f.lastModified()
            val text = runCatching { f.readBytes().toString(Charsets.UTF_8) }.getOrNull() ?: continue
            if (f.length() to f.lastModified() != before) continue
            IMAGE_NAME.findAll(text).forEach { used += it.value }
            scanned[f.name] = before
        }
        locked {
            // Segunda pasada con el candado: solo los cuadernos que cambiaron, aparecieron o no se pudieron leer
            // en la primera (casi siempre ninguno), así el candado se tiene unos milisegundos.
            for (f in notebooksDir.listFiles { f -> f.name.endsWith(".trazo.json") }.orEmpty()) {
                if (scanned[f.name] == (f.length() to f.lastModified())) continue
                // Un cuaderno que no se pudo leer conserva todo: no se borra nada.
                val text = runCatching { AtomicFile(f).readFully().toString(Charsets.UTF_8) }.getOrNull() ?: return
                IMAGE_NAME.findAll(text).forEach { used += it.value }
            }
            files.filter { it.name !in used }.forEach { it.delete() }
        }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /**
     * Todo el cuaderno decodificado. Se lee de a una hoja (ver [readLazyFile]) y las hojas se decodifican en
     * paralelo: antes se armaba el árbol JSON del archivo entero, y un cuaderno de 110 MB no entraba en memoria.
     */
    fun loadNotebook(id: String): Notebook? = locked {
        val f = fileFor(id)
        if (!f.baseFile.exists()) return null
        runCatching { TrazoFormat.materialize(readLazyFile(f)) }
            .recoverCatching { TrazoFormat.decodeNotebook(f.readFully().toString(Charsets.UTF_8)) }
            .onFailure { logLoadFailure(id, it) }
            .getOrNull()
    }

    /** El cuaderno con las páginas fijas, sin decodificar sus trazos (lo que usa el editor). */
    fun loadLazy(id: String): LazyNotebook? = locked {
        val f = fileFor(id)
        if (!f.baseFile.exists()) return null
        runCatching { readLazyFile(f) }.onFailure { logLoadFailure(id, it) }.getOrNull()
    }

    /**
     * Lee el archivo de a pedazos, sin tenerlo entero en memoria (bytes + texto + copia de cada hoja). Si no tiene
     * la forma esperada (un archivo viejo o raro), lo lee entero como siempre.
     */
    private fun readLazyFile(f: AtomicFile): LazyNotebook =
        runCatching { f.openRead().buffered(64 * 1024).use { TrazoFormat.readLazy(it) } }
            .getOrElse { e ->
                if (e is OutOfMemoryError) throw e
                TrazoFormat.decodeLazy(f.readFully().toString(Charsets.UTF_8))
            }

    private fun logLoadFailure(id: String, t: Throwable) {
        runCatching { android.util.Log.e("Trazo", "No se pudo abrir el cuaderno $id", t) }
    }

    fun saveLazy(n: LazyNotebook) = locked {
        writeNotebook(fileFor(n.id), n)
    }

    /** Directo al archivo de a una hoja, codificando las hojas en paralelo (sin armar el texto entero). */
    fun saveNotebook(n: Notebook) = locked {
        writeNotebook(fileFor(n.id), LazyNotebook.of(n))
    }

    /** Bajo el candado: si la sincronización guarda el cuaderno en el medio, no se pisa con la versión vieja. */
    fun renameNotebook(id: String, name: String) = locked {
        loadNotebook(id)?.let { saveNotebook(it.copy(name = name, updatedAt = System.currentTimeMillis())) }
    }

    fun createNotebook(name: String, paper: Paper = Paper.LINES, folderId: String? = null): Notebook =
        Notebook.new(name.ifBlank { "Cuaderno" }).copy(paper = paper, folderId = folderId?.takeIf { folders()[it] != null })
            .also { saveNotebook(it) }

    /**
     * Cuaderno nuevo con una hoja por página del PDF (hasta [PdfImport.MAX_PAGES]): cada página se dibuja
     * sobre blanco a [PDF_RENDER_WIDTH] px de ancho y queda como fondo fijo, para escribir encima.
     */
    fun importPdf(fd: ParcelFileDescriptor, name: String, folderId: String? = null, onProgress: (Int, Int) -> Unit = { _, _ -> }): PdfResult {
        // Si el PDF está dañado o tiene contraseña, el constructor falla y el descriptor hay que cerrarlo acá.
        val renderer = try { PdfRenderer(fd) } catch (t: Throwable) { fd.close(); throw t }
        var total = 0
        val rendered = renderer.use { pdf ->
            total = pdf.pageCount
            val count = minOf(pdf.pageCount, PdfImport.MAX_PAGES)
            require(count > 0) { "El PDF no tiene hojas" }
            (0 until count).map { i ->
                onProgress(i, count)
                pdf.openPage(i).use { page ->
                    // Mismo factor en los dos lados; las hojas muy largas se achican enteras (sin aplastarlas)
                    // para no pasar de 3 anchos de alto y no quedarse sin memoria.
                    val s = minOf(PDF_RENDER_WIDTH.toFloat() / page.width.coerceAtLeast(1), PDF_RENDER_WIDTH * 3f / page.height.coerceAtLeast(1))
                    val w = (page.width * s).toInt().coerceAtLeast(1)
                    val h = (page.height * s).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val bytes = ImageImport.encode(bmp) ?: error("La hoja ${i + 1} es demasiado grande")
                        PdfImport.RenderedPage(storeImage(bytes), w, h)
                    } finally {
                        bmp.recycle()
                    }
                }
            }
        }
        val notebook = PdfImport.notebook(name, rendered).copy(folderId = folderId?.takeIf { folders()[it] != null })
            .also { saveNotebook(it) }
        return PdfResult(notebook, rendered.size, total)
    }

    /** El cuaderno importado y cuántas hojas entraron de cuántas tenía el PDF. */
    data class PdfResult(val notebook: Notebook, val imported: Int, val total: Int)

    fun deleteNotebook(id: String) = locked {
        val cover = loadLazy(id)?.coverImage
        fileFor(id).delete()
        cover?.let { dropCoverIfUnused(it) }
        // An old queued order may still include this deleted notebook: invalidate its revision.
        val current = manualOrder()
        if (id in current) saveManualOrder(current.filterNot { it == id }, beginManualOrderSave())
    }

    fun exportNotebook(id: String, out: OutputStream) {
        val n = loadNotebook(id) ?: error("Notebook $id not found")
        val used = n.pages.flatMap { p ->
            p.strokes.mapNotNull { it.patternId } + p.parametricShapes.mapNotNull { it.sourcePatternId }
        }.toSet()
        TrazoFormat.exportArchive(n, patterns.value.filter { it.id in used }, out, coverBytes(n), imageBytes(n))
    }

    /**
     * Valida el archivo antes de modificar datos. El cuaderno y la biblioteca de patrones
     * se escriben bajo un mismo lock; si falla guardar el cuaderno se intenta revertir
     * el cambio previo de patrones y se elimina la portada recién creada.
     */
    fun importNotebook(input: InputStream): Notebook {
        val archive = TrazoFormat.importArchive(input)
        return locked {
            var n = archive.notebook
            if (fileFor(n.id).baseFile.exists()) n = n.copy(id = IdGenerator.RANDOM.next(), name = n.name + " (importado)")
            n = n.copy(updatedAt = System.currentTimeMillis())
            val oldPatterns = _patterns.value
            val merge = PatternLibrary.mergeWithRemapping(oldPatterns, PatternUpgrades.upgrade(archive.patterns))
            val added = merge.patterns.drop(oldPatterns.size)
            n = n.remapPatternIds(merge.idRemap)
            var createdCover: File? = null
            val createdImages = ArrayList<File>()
            var patternsWritten = false
            try {
                for ((name, bytes) in archive.images) {
                    if (!PageImages.isValidName(name)) continue
                    val f = File(imagesDir, name)
                    if (!f.isFile) {
                        write(AtomicFile(f), bytes)
                        createdImages += f
                    }
                }
                val cover = archive.cover
                n = if (cover == null) n.normalizedCover() else {
                    val name = sha256(cover) + "." + Covers.extensionOf(cover)
                    val f = File(coversDir, name)
                    if (!f.isFile) {
                        write(AtomicFile(f), cover)
                        createdCover = f
                    }
                    n.copy(coverKind = CoverKind.IMAGE, coverImage = name)
                }
                if (added.isNotEmpty()) {
                    writePatternsFile(oldPatterns + added)
                    patternsWritten = true
                }
                saveNotebook(n)
                addImported(added)
            } catch (error: Exception) {
                if (patternsWritten) runCatching { writePatternsFile(_patterns.value) }
                    .onFailure { error.addSuppressed(it) }
                createdCover?.delete()
                createdImages.forEach { it.delete() }
                throw error
            }
            n
        }
    }

    // ------------------------------------------------------------------ sincronización entre dispositivos

    private val rootDir = root
    private val _changes = MutableStateFlow(0L)
    /** Cambia cuando la sincronización escribe algo: la lista de cuadernos se vuelve a leer. */
    val changes: StateFlow<Long> = _changes.asStateFlow()
    private val openNotebooks = HashMap<String, Int>()
    private val printCache = HashMap<String, Triple<Long, Long, NotebookPrint>>()

    /** El editor tiene abierto el cuaderno: la sincronización no lo toca hasta que se cierre. */
    // Candado propio y chico: abrir o cerrar el editor nunca espera a que termine la sincronización o la
    // limpieza de imágenes (con el candado general, el hilo principal quedaba esperando segundos).
    fun markOpen(id: String): Unit = synchronized(openNotebooks) { openNotebooks[id] = (openNotebooks[id] ?: 0) + 1 }

    fun markClosed(id: String): Unit = synchronized(openNotebooks) {
        val n = (openNotebooks[id] ?: 0) - 1
        if (n <= 0) openNotebooks.remove(id) else openNotebooks[id] = n
    }

    fun openNotebookIds(): Set<String> = synchronized(openNotebooks) { openNotebooks.keys.toSet() }

    /** Huellas de todos los cuadernos; solo se vuelven a calcular los archivos que cambiaron. */
    fun syncPrints(now: Long = System.currentTimeMillis()): Map<String, NotebookPrint> = locked {
        val out = HashMap<String, NotebookPrint>()
        val seen = HashSet<String>()
        for (f in notebooksDir.listFiles { f -> f.name.endsWith(".trazo.json") }.orEmpty()) {
            seen += f.name
            val len = f.length()
            val mod = f.lastModified()
            val cached = printCache[f.name]?.takeIf { it.first == len && it.second == mod }?.third
            val print = cached ?: runCatching {
                SyncMerge.print(readLazyFile(AtomicFile(f)))
            }.getOrNull()?.also {
                // Un archivo recién escrito puede cambiar dentro del mismo tic del reloj: no se guarda en caché.
                if (now - mod > 3_000L) printCache[f.name] = Triple(len, mod, it)
            }
            print?.let { out[it.id] = it }
        }
        printCache.keys.retainAll(seen)
        out
    }

    private fun syncFile(key: SyncKey): AtomicFile = when (key) {
        is SyncKey.NotebookKey -> fileFor(key.id)
        SyncKey.Patterns -> patternsFile
        SyncKey.Folders -> foldersFile
        SyncKey.Order -> orderFile
    }

    fun syncRead(key: SyncKey): String? = locked {
        val f = syncFile(key)
        if (!f.baseFile.exists()) null else runCatching { f.readFully().toString(Charsets.UTF_8) }.getOrNull()
    }

    /**
     * Reemplaza un archivo con lo que trajo la sincronización, solo si sigue siendo la versión que se leyó
     * ([expect]). El cuaderno conserva la última hoja abierta en este dispositivo.
     */
    fun syncReplace(key: SyncKey, expect: String, text: String?): Boolean = locked {
        if (key is SyncKey.NotebookKey && key.id in openNotebookIds()) return false
        // La biblioteca se edita sin este candado: se anota antes de escribir lo pendiente para notar un cambio.
        val patternsBefore = _patterns.value
        flushPendingSavesLocked()
        if (key == SyncKey.Patterns && patternsDirty.get()) return false
        // Del archivo actual solo hacen falta su huella y la última hoja: no se lo retiene entero.
        val keep = syncRead(key).let { current ->
            if (SyncHash.fingerprint(current) != expect) return false
            if (key is SyncKey.NotebookKey) current?.let(TrazoFormat::lastPage) ?: 0 else 0
        }
        val f = syncFile(key)
        when (key) {
            is SyncKey.NotebookKey -> if (text == null) f.delete() else {
                writeNotebook(f, TrazoFormat.decodeLazy(text).copy(lastPage = keep))
            }
            SyncKey.Patterns -> {
                val list = TrazoFormat.decodePatterns(text ?: return false)
                if (!_patterns.compareAndSet(patternsBefore, list)) return false
                runCatching { write(f, text) }.onFailure { patternsDirty.set(true) }.getOrThrow()
            }
            SyncKey.Folders -> write(f, text ?: return false)
            SyncKey.Order -> {
                // Una escritura del orden ya despachada con la versión vieja no pisa la nueva.
                manualOrderRevision.incrementAndGet()
                write(f, text ?: return false)
            }
        }
        _changes.value = _changes.value + 1
        true
    }

    fun syncBlobNames(): Set<String> = locked {
        val images = imagesDir.list().orEmpty().filter(PageImages::isValidName).map { "images/$it" }
        val covers = coversDir.list().orEmpty().filter(Covers::isValidName).map { "covers/$it" }
        (images + covers).toSet()
    }

    fun syncReadBlob(name: String): ByteArray? =
        if (!SyncProtocol.isValidBlob(name)) null else File(rootDir, name).takeIf { it.isFile }?.readBytes()

    fun syncWriteBlob(name: String, bytes: ByteArray) {
        if (!SyncProtocol.isValidBlob(name)) return
        locked {
            val f = File(rootDir, name)
            if (!f.isFile) write(AtomicFile(f), bytes)
        }
    }

    private fun write(file: AtomicFile, text: String) = write(file, text.toByteArray(Charsets.UTF_8))

    /** Un cuaderno directo al archivo, sin armar su texto ni sus bytes enteros en memoria. */
    private fun writeNotebook(file: AtomicFile, n: LazyNotebook) {
        // Puede cambiar dentro del mismo tic del reloj y con el mismo tamaño: no vale lo que había en memoria.
        thumbnails.remove(file.baseFile.name)
        index?.remove(file.baseFile.name)
        val out = file.startWrite()
        try {
            val w = java.io.BufferedWriter(java.io.OutputStreamWriter(out, Charsets.UTF_8), 64 * 1024)
            TrazoFormat.writeLazy(n, w)
            w.flush()
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        } catch (e: OutOfMemoryError) {
            file.failWrite(out)
            throw e
        }
    }

    private fun write(file: AtomicFile, bytes: ByteArray) {
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private companion object {
        /** Ancho en píxeles de cada hoja de un PDF importado: nítido para leer con zoom sin pesar demasiado. */
        const val PDF_RENDER_WIDTH = 1600
        val IMAGE_NAME = Regex("[0-9a-f]{64}\\.(webp|png)")
    }
}
