package io.trazo.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Índice de la pantalla de inicio: lo que muestra cada cuaderno (nombre, hojas, papel, carpeta y portada) sin
 * leer el archivo entero; la miniatura de la primera hoja va aparte. Cada entrada recuerda el tamaño y la fecha del archivo del
 * que salió; si el archivo cambió, la entrada no vale y el cuaderno se vuelve a leer.
 */
object NotebookIndex {
    const val VERSION = 2

    @Serializable
    data class Entry(
        val file: String,
        val length: Long,
        val modified: Long,
        val id: String,
        val name: String,
        val pageCount: Int,
        val updatedAt: Long,
        val paper: Paper = Paper.LINES,
        val folderId: String? = null,
        val coverKind: CoverKind = CoverKind.FIRST_PAGE,
        val coverImage: String? = null,
    ) {
        /** El archivo sigue igual que cuando se armó la entrada. */
        fun matches(length: Long, modified: Long) = this.length == length && this.modified == modified
    }

    @Serializable
    // El default es 1 (y no [VERSION]) a propósito: `encodeDefaults = false` omite los valores por defecto, y un
    // APK anterior tiene que ver la versión escrita para descartar un índice que no es suyo.
    private data class Doc(val version: Int = 1, val entries: List<Entry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun entryOf(file: String, length: Long, modified: Long, nb: LazyNotebook) = Entry(
        file, length, modified, nb.id, nb.name, nb.pageCount, nb.updatedAt, nb.paper, nb.folderId,
        nb.coverKind, nb.coverImage,
    )

    fun encode(entries: Collection<Entry>): String =
        json.encodeToString(Doc.serializer(), Doc(VERSION, entries.sortedBy { it.file }))

    /** Un índice ilegible o de otra versión se descarta: los cuadernos se vuelven a leer. */
    fun decode(text: String?): Map<String, Entry> {
        if (text.isNullOrBlank()) return emptyMap()
        val doc = runCatching { json.decodeFromString(Doc.serializer(), text) }.getOrNull() ?: return emptyMap()
        if (doc.version != VERSION) return emptyMap()
        return doc.entries.associateBy { it.file }
    }
}
