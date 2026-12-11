package io.trazo.app.data

import android.app.Application
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.LazyNotebook
import io.trazo.core.Notebook
import io.trazo.core.Page
import io.trazo.core.PageImage
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * El guardado del editor va a un hilo aparte (no frena al hilo principal), pero quien lee después siempre ve
 * lo último: la lista, la sincronización y la limpieza de imágenes escriben antes los guardados pendientes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class RepositorySaveQueueTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `a queued save is written off the caller thread`() {
        val repo = TrazoRepository(temporary.newFolder("writer"))
        val book = LazyNotebook.of(Notebook.new("A"))
        repo.saveLazy(book)
        val thread = AtomicReference<String>()
        val result = AtomicReference<Boolean>()
        repo.saveLazyAsync(book.withPage(0, page(book, 3))) { ok ->
            thread.set(Thread.currentThread().name)
            result.set(ok)
        }.get(10, TimeUnit.SECONDS)
        assertEquals(true, result.get())
        assertEquals("trazo-save", thread.get())
        assertEquals(3, repo.loadLazy(book.id)!!.page(0).strokes.size)
    }

    @Test
    fun `reading right after queueing sees the newest version`() {
        val repo = TrazoRepository(temporary.newFolder("read-your-writes"))
        val book = LazyNotebook.of(Notebook.new("B"))
        repo.saveLazy(book)
        repo.saveLazyAsync(book.withPage(0, page(book, 1)))
        repo.saveLazyAsync(book.withPage(0, page(book, 2)))
        // Sin esperar al hilo de guardado: leer escribe lo pendiente primero.
        assertEquals(2, repo.loadLazy(book.id)!!.page(0).strokes.size)
        assertEquals(2, repo.listNotebooks().single { it.id == book.id }.firstPage.strokes.size)
    }

    @Test
    fun `newer queued save replaces an older one that was not written yet`() {
        val repo = TrazoRepository(temporary.newFolder("coalesce"))
        val book = LazyNotebook.of(Notebook.new("C"))
        repo.saveLazy(book)
        val calls = mutableListOf<Int>()
        val futures = (1..5).map { n ->
            repo.saveLazyAsync(book.withPage(0, page(book, n))) { synchronized(calls) { calls += n } }
        }
        futures.forEach { it.get(10, TimeUnit.SECONDS) }
        assertEquals(5, repo.loadLazy(book.id)!!.page(0).strokes.size)
        // La última siempre se escribe; las anteriores pueden haberse salteado.
        assertTrue(synchronized(calls) { calls.last() } == 5)
    }

    @Test
    fun `image cleanup keeps images named only by a save that is still pending`() {
        val root = temporary.newFolder("images")
        val repo = TrazoRepository(root)
        val used = "a".repeat(64) + ".webp"
        val pendingOnly = "b".repeat(64) + ".webp"
        val unused = "c".repeat(64) + ".webp"
        val old = System.currentTimeMillis() - 2 * 3_600_000L
        for (name in listOf(used, pendingOnly, unused)) {
            File(repo.imagesDir, name).apply { writeBytes(byteArrayOf(1, 2, 3)); setLastModified(old) }
        }
        val first = LazyNotebook.of(Notebook.new("Con imagen"))
        repo.saveLazy(first.withPage(0, first.page(0).copy(images = listOf(image("i1", used)))))
        val second = LazyNotebook.of(Notebook.new("Pendiente"))
        repo.saveLazy(second)
        repo.saveLazyAsync(second.withPage(0, second.page(0).copy(images = listOf(image("i2", pendingOnly)))))

        repo.collectUnusedImages()

        assertTrue(File(repo.imagesDir, used).isFile)
        assertTrue(File(repo.imagesDir, pendingOnly).isFile)
        assertFalse(File(repo.imagesDir, unused).exists())
    }

    /**
     * Lo que antes congelaba la pantalla: la sincronización o la limpieza de imágenes tienen el candado y el
     * editor guarda al salir. Antes el hilo principal esperaba todo ese tiempo; ahora encola y sigue.
     */
    @Test
    fun `queueing a save does not wait for a busy repository`() {
        val repo = TrazoRepository(temporary.newFolder("busy"))
        val book = LazyNotebook.of(Notebook.new("D"))
        repo.saveLazy(book)
        val lock = TrazoRepository::class.java.getDeclaredField("lock").apply { isAccessible = true }.get(repo)
        val holding = java.util.concurrent.CountDownLatch(1)
        val holder = Thread {
            synchronized(lock) {
                holding.countDown()
                Thread.sleep(BUSY_MS)
            }
        }.apply { start() }
        holding.await()

        val started = System.nanoTime()
        val future = repo.saveLazyAsync(book.withPage(0, page(book, 4)))
        val queuedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("encolar tardó $queuedMs ms con el repositorio ocupado", queuedMs < BUSY_MS / 4)

        future.get(10, TimeUnit.SECONDS)
        holder.join()
        assertEquals(4, repo.loadLazy(book.id)!!.page(0).strokes.size)
    }

    @Test
    fun `open notebooks are tracked without the repository lock`() {
        val repo = TrazoRepository(temporary.newFolder("open"))
        repo.markOpen("x")
        repo.markOpen("x")
        repo.markClosed("x")
        assertEquals(setOf("x"), repo.openNotebookIds())
        repo.markClosed("x")
        assertEquals(emptySet<String>(), repo.openNotebookIds())
    }

    private fun page(book: LazyNotebook, strokes: Int): Page = book.page(0).copy(
        strokes = (1..strokes).map { i -> InkStroke("s$i", listOf(InkPoint(i.toFloat(), 0f), InkPoint(i + 5f, 5f))) },
    )

    private fun image(id: String, asset: String) = PageImage(id, asset, 0f, 0f, 10f, 10f)

    private companion object {
        const val BUSY_MS = 1_500L
    }
}
