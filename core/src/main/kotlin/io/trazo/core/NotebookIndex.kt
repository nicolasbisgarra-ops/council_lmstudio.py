package io.trazo.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Índice de la pantalla de inicio: lo que muestra cada cuaderno (nombre, hojas, papel, carpeta, portada y
 * la primera hoja) sin leer el archivo entero. Cada entrada recuerda el tamaño y la fecha del archivo del
 * que salió; si el archivo cambió, la entrada no vale y el cuaderno se vuelve a leer.
 */
object NotebookIndex {
    const val VERSION = 1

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
        /** La primera hoja tal como está en el archivo (JSON); vacío si el cuaderno no tiene hojas. */
        val firstPage: String = "",
    ) {
        /** El archivo sigue igual que cuando se armó la entrada. */
        fun matches(length: Long, modified: Long) = this.length == length && this.modified == modified

        fun firstPage(): Page? = firstPage.takeIf { it.isNotEmpty() }?.let { TrazoFormat.decodePage(it) }
    }

    @Serializable
    private data class Doc(val version: Int = VERSION, val entries: List<Entry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun entryOf(file: String, length: Long, modified: Long, nb: LazyNotebook) = Entry(
        file, length, modified, nb.id, nb.name, nb.pageCount, nb.updatedAt, nb.paper, nb.folderId,
        nb.coverKind, nb.coverImage, if (nb.pageCount > 0) nb.slots[0].json() else "",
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
