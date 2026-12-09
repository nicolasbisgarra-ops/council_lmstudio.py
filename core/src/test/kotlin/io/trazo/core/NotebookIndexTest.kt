package io.trazo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El índice del inicio guarda lo que muestra cada cuaderno y se descarta cuando el archivo cambió. */
class NotebookIndexTest {
    private val ids = IdGenerator.sequential("x")

    private fun notebook(pages: Int) = Notebook(
        "nb", "Física \"2\" {apuntes}",
        List(pages) { i -> Page("p$i", listOf(InkStroke(ids.next(), listOf(InkPoint(i.toFloat(), 1f), InkPoint(i + 3f, 4f))))) },
        Paper.DOTS, createdAt = 5L, updatedAt = 99L, folderId = "f1",
    )

    @Test fun `la entrada guarda lo que muestra el inicio`() {
        val n = notebook(3)
        val lazy = TrazoFormat.decodeLazy(TrazoFormat.encodeNotebook(n))
        val e = NotebookIndex.entryOf("nb.trazo.json", 123L, 456L, lazy)
        val back = NotebookIndex.decode(NotebookIndex.encode(listOf(e)))
        assertEquals(mapOf("nb.trazo.json" to e), back)
        val got = back.getValue("nb.trazo.json")
        assertEquals(3, got.pageCount)
        assertEquals(99L, got.updatedAt)
        assertEquals(Paper.DOTS, got.paper)
        assertEquals("f1", got.folderId)
        assertEquals(n.pages[0], got.firstPage())
        assertTrue(got.matches(123L, 456L))
        assertFalse(got.matches(124L, 456L))
        assertFalse(got.matches(123L, 457L))
    }

    @Test fun `un indice roto o de otra version no se usa`() {
        assertEquals(emptyMap<String, NotebookIndex.Entry>(), NotebookIndex.decode(null))
        assertEquals(emptyMap<String, NotebookIndex.Entry>(), NotebookIndex.decode("{no es json"))
        assertEquals(emptyMap<String, NotebookIndex.Entry>(), NotebookIndex.decode("""{"version":999,"entries":[]}"""))
    }
}
