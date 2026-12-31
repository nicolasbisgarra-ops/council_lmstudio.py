package io.trazo.app.ui

import android.app.Application
import io.trazo.app.data.NotebookSummary
import io.trazo.app.data.Thumbnail
import io.trazo.app.data.TrazoRepository
import io.trazo.app.ink.PaperColors
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.LazyNotebook
import io.trazo.core.Notebook
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Las tapas del inicio se guardan en la caché y se reemplazan cuando el cuaderno cambia. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeCoversTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val look = CoverLook(96, PaperColors.LIGHT, 2f)

    @Test
    fun `a cover is stored once and replaced when the notebook changes`() = runBlocking {
        val repo = TrazoRepository(temporary.newFolder("repo"))
        val dir = temporary.newFolder("tapas")
        val book = LazyNotebook.of(Notebook.new("A"))
        repo.saveLazy(book)
        val covers = HomeCovers(dir)
        assertNotNull(covers.cover(repo.listNotebooks().single(), look))
        val first = dir.list().orEmpty().single()

        val stroke = InkStroke("s", listOf(InkPoint(100f, 100f), InkPoint(900f, 900f)), width = 8f)
        repo.saveLazy(book.withPage(0, book.page(0).copy(strokes = listOf(stroke))).copy(updatedAt = 5L))
        covers.cover(repo.listNotebooks().single(), look)
        assertNotEquals(first, dir.list().orEmpty().single())

        // Sale de disco, sin volver a leer el cuaderno.
        val stored = repo.listNotebooks().single().copy(thumbnail = Thumbnail { error("no hace falta") })
        assertNotNull(HomeCovers(dir).cover(stored, look))

        covers.prune(listOf(book.id))
        assertEquals(1, dir.list().orEmpty().size)
        covers.prune(emptyList())
        assertTrue(dir.list().orEmpty().isEmpty())
    }

    @Test
    fun `an unreadable first page gives a blank cover that is not stored`() = runBlocking {
        val dir = File(temporary.newFolder("cache"), "tapas")
        val nb = NotebookSummary("x", "X", 1, 0L, Thumbnail("{ esto no es una hoja"))
        assertNotNull(HomeCovers(dir).cover(nb, look))
        assertTrue(dir.list().orEmpty().isEmpty())
    }
}
