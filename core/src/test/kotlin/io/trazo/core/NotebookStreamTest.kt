package io.trazo.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/** Abrir y guardar de a una hoja: mismo cuaderno que leer el archivo entero, sin tenerlo entero en memoria. */
class NotebookStreamTest {
    private val ids = IdGenerator.sequential("s")

    private fun stroke(x: Float, note: String = "") =
        InkStroke(ids.next() + note, listOf(InkPoint(x, 10f, 0.5f, 7L), InkPoint(x + 5f, 20f)))

    private fun notebook(pages: Int) = Notebook(
        "nb", "Cuaderno \"notebook\":{\"pages\":[ raro ñ ✓",
        List(pages) { i -> Page("p$i", listOf(stroke(i.toFloat(), "\\\"}]{["), stroke(i + 50f, "ü\u0001"))) },
        Paper.GRID, createdAt = 5L, updatedAt = 9L, lastPage = 2, folderId = "f\"1",
    )

    private fun stream(text: String, chunk: Int = Int.MAX_VALUE): InputStream {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return object : InputStream() {
            var i = 0
            override fun read(): Int = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (i >= bytes.size) return -1
                val n = minOf(len, chunk, bytes.size - i)
                System.arraycopy(bytes, i, b, off, n)
                i += n
                return n
            }
        }
    }

    @Test fun `leer de a pedazos da el mismo cuaderno`() {
        val n = notebook(5)
        for (chunk in listOf(1, 3, 7, 4096, Int.MAX_VALUE)) {
            val lazy = TrazoFormat.readLazy(stream(TrazoFormat.encodeNotebook(n), chunk))
            assertEquals("chunk=$chunk", n, TrazoFormat.materialize(lazy))
            assertFalse(lazy.slots.any { it.isLoaded })
            assertEquals(n.pages.map { it.id }, lazy.slots.map { it.id })
        }
    }

    @Test fun `el archivo con espacios y saltos de linea tambien se lee`() {
        val n = notebook(3)
        val pretty = Json(TrazoFormat.json) { prettyPrint = true }
        val text = pretty.encodeToString(Notebook.serializer(), n)
            .let { "{\n  \"format\" : \"trazo-notebook\" ,\n  \"schemaVersion\" : 1 ,\n  \"notebook\" : $it\n}\n" }
        assertEquals(n, TrazoFormat.materialize(TrazoFormat.readLazy(stream(text, 5))))
    }

    @Test fun `guardar de a una hoja en paralelo da el mismo cuaderno`() {
        val n = notebook(17)
        val out = StringBuilder()
        TrazoFormat.writeNotebook(n, out)
        assertEquals(n, TrazoFormat.decodeNotebook(out.toString()))
        assertEquals(n, TrazoFormat.materialize(TrazoFormat.readLazy(stream(out.toString(), 11))))
        // Mezcla de hojas fijas y cargadas: el orden se mantiene.
        val mixed = TrazoFormat.decodeLazy(out.toString()).let { l ->
            l.copy(slots = l.slots.mapIndexed { i, s -> if (i % 3 == 0) s.loaded() else s })
        }
        assertEquals(n, TrazoFormat.decodeNotebook(TrazoFormat.encodeLazy(mixed)))
    }

    @Test fun `un archivo sin hojas donde se esperan no se parte`() {
        assertNull(NotebookStream.split(stream("{\"format\":\"trazo-notebook\",\"notebook\":{\"id\":\"x\"}}")))
        assertNull(NotebookStream.split(stream("{\"notebook\":{\"pages\":[1,2]}}")))
        assertNull(NotebookStream.split(stream("{\"notebook\":{\"pages\":[{\"id\":\"a\"}")))
        assertTrue(runCatching { TrazoFormat.readLazy(stream("[]")) }.isFailure)
    }

    @Test fun `un esquema mas nuevo no se abre`() {
        val text = TrazoFormat.encodeNotebook(notebook(1)).replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        val error = runCatching { TrazoFormat.readLazy(stream(text)) }.exceptionOrNull()
        assertTrue(error is UnsupportedSchemaException)
    }

    @Test fun `parallelMap mantiene el orden`() {
        val items = (0 until 1000).toList()
        assertEquals(items.map { it * 2 }, TrazoFormat.parallelMap(items) { it * 2 })
    }
}
