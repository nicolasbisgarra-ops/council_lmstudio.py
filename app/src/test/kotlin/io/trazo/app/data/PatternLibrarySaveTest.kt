package io.trazo.app.data

import android.app.Application
import io.trazo.core.InkPattern
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.Notebook
import io.trazo.core.TrazoFormat
import io.trazo.core.sync.SyncKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Editar un patrón mientras corre una importación no pierde la edición, y lo editado llega a disco. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class PatternLibrarySaveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `an edit made during an import survives and nothing is duplicated`() {
        val root = temporary.newFolder("import")
        val repo = TrazoRepository(root)
        repo.upsertPattern(pattern("mine", 0f))
        repo.upsertPattern(pattern("gone", 7f))
        val count = repo.patterns.value.size
        val archive = ByteArrayOutputStream().also {
            TrazoFormat.exportArchive(Notebook.new("N"), listOf(pattern("new", 40f)), it)
        }.toByteArray()
        repo.beforeImportPublish = {
            val t = Thread {
                repo.upsertPattern(repo.patterns.value.single { it.id == "mine" }.copy(name = "editado"))
                repo.deletePattern("gone")
            }
            t.start()
            t.join(5_000)
            assertFalse("editar no espera a la importación", t.isAlive)
        }

        repo.importNotebook(ByteArrayInputStream(archive))

        fun check(list: List<InkPattern>) {
            assertEquals("editado", list.single { it.id == "mine" }.name)
            assertEquals(1, list.count { it.id == "new" })
            assertTrue(list.none { it.id == "gone" })
            assertEquals(count, list.size)
        }
        check(repo.patterns.value)
        repo.flushPendingAsync().get()
        check(TrazoFormat.decodePatterns(File(root, "patterns.json").readText()))
    }

    @Test
    fun `the library is written off the caller thread and the last state wins`() {
        val root = temporary.newFolder("queue")
        val repo = TrazoRepository(root)
        repeat(5) { repo.upsertPattern(pattern("p", 0f).copy(name = "v$it")) }
        // Sin esperar: leer para sincronizar escribe lo pendiente primero.
        val text = repo.syncRead(SyncKey.Patterns)!!
        assertEquals("v4", TrazoFormat.decodePatterns(text).single { it.id == "p" }.name)
        assertNull(repo.home.value)
    }

    private fun pattern(id: String, offset: Float): InkPattern {
        fun ink(s: String) = listOf(InkStroke("$id-$s", listOf(InkPoint(offset, 0f), InkPoint(offset + 10f, 20f + offset))))
        return InkPattern(id = id, name = id, gestureExamples = listOf(ink("g")), outputInk = ink("o"))
    }
}
