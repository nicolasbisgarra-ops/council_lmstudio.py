package io.trazo.app.data

import android.app.Application
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.LazyNotebook
import io.trazo.core.Notebook
import io.trazo.core.TrazoFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La lista de cuadernos no decodifica las primeras hojas: cada tarjeta decodifica la suya cuando se ve.
 * Antes eso demoraba ~3 s cada arranque en frío.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class NotebookThumbnailTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `listing does not decode first pages and reuses the thumbnail`() {
        val repo = TrazoRepository(temporary.newFolder("list"))
        val book = LazyNotebook.of(Notebook.new("A"))
        val stroke = InkStroke("s1", listOf(InkPoint(1f, 1f), InkPoint(5f, 5f)))
        repo.saveLazy(book.withPage(0, book.page(0).copy(strokes = listOf(stroke))))

        val first = repo.listNotebooks().single()
        assertNull(first.thumbnail.inkIfDecoded)
        assertEquals(listOf("s1"), first.thumbnail.ink.map { it.id })
        // Volver al inicio da la misma miniatura, ya decodificada.
        val again = repo.listNotebooks().single()
        assertSame(first.thumbnail, again.thumbnail)
        assertEquals(listOf("s1"), again.thumbnail.inkIfDecoded?.map { it.id })
    }

    @Test
    fun `an unreadable first page gives a blank thumbnail instead of a crash`() {
        val thumb = Thumbnail("{ esto no es una hoja")
        assertTrue(thumb.ink.isEmpty())
        assertTrue(thumb.page.strokes.isEmpty())
    }

    @Test
    fun `a readable first page decodes like the file`() {
        val book = LazyNotebook.of(Notebook.new("B"))
        val json = book.slots[0].json()
        assertEquals(TrazoFormat.decodePage(json), Thumbnail(json).page)
    }
}
