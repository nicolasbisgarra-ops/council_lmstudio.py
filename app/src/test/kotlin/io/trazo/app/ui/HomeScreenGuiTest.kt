package io.trazo.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import io.trazo.app.TrazoApp
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.LazyNotebook
import io.trazo.core.Notebook
import io.trazo.core.Paper
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El inicio en cada estilo y tamaño. Con `-Dtrazo.capturas=true` deja los PNG en `build/capturas/`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TrazoApp::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenGuiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app: TrazoApp
        get() = RuntimeEnvironment.getApplication() as TrazoApp

    @Before
    fun seed() {
        app.settings.update { TrazoSettings() }
        val repo = app.repository
        repo.listNotebooks().forEach { repo.deleteNotebook(it.id) }
        repo.saveManualOrder(emptyList())
        val folders = repo.folders().folders.associateBy { it.name }.toMutableMap()
        listOf("Matemática" to 0xFF1E88E5L, "Física" to 0xFFFB8C00L, "Química" to 0xFF43A047L, "Idiomas" to 0xFF8E24AAL)
            .forEach { (name, color) -> folders.getOrPut(name) { repo.addFolder(name, color) } }
        val now = System.currentTimeMillis()
        listOf(
            "Cálculo I" to "Matemática", "Física I" to "Física", "Química orgánica" to "Química", "Álgebra lineal" to "Matemática",
            "Inglés B2" to "Idiomas", "Ejercicios parcial" to "Matemática", "Historia del arte" to null, "Ideas" to null,
            "Estadística" to "Matemática", "Laboratorio" to "Química",
        ).forEachIndexed { i, (name, folder) ->
            val paper = listOf(Paper.LINES, Paper.GRID, Paper.DOTS)[i % 3]
            val book = Notebook.new(name).copy(paper = paper, folderId = folder?.let { folders.getValue(it).id }, updatedAt = now - i * 7_200_000L - 60_000L)
            val lazy = LazyNotebook.of(book)
            repo.saveLazy(lazy.withPage(0, lazy.page(0).copy(strokes = handwriting(i))))
        }
        repo.loadHome()
    }

    @After
    fun restore() {
        app.settings.update { TrazoSettings() }
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun everyStyleOnTabletLandscape() = everyStyle("tablet")

    @Test
    @Config(qualifiers = "w753dp-h1204dp-port-mdpi")
    fun everyStyleOnTabletPortrait() = everyStyle("vertical")

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi")
    fun everyStyleOnPhone() = everyStyle("celular")

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-mdpi")
    fun everyStyleOnPhoneLandscape() = everyStyle("apaisado")

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 1.3f)
    fun everyStyleOnPhoneWithBigLetters() = everyStyle("letra130")

    private fun everyStyle(device: String) {
        var style by mutableStateOf(UiStyle.CLASSIC)
        compose.setContent { TrazoTheme(style = style) { key(style) { NotebookListScreen({ _, _ -> }, {}, {}) } } }
        for (s in UiStyle.entries) {
            compose.runOnIdle { style = s }
            settle()
            inside(compose.onNodeWithContentDescription("Más opciones"), "Más opciones en $s")
            val new = hasText("Nuevo cuaderno") or hasContentDescription("Nuevo cuaderno")
            // El botón extendido de Material solo expone su texto en el árbol sin fusionar.
            val found = compose.onAllNodes(new, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals("«Nuevo cuaderno» en $s $device", 1, found.size)
            inside(compose.onNode(new, useUnmergedTree = true), "Nuevo cuaderno en $s")
            compose.onNodeWithText("Cálculo I").assertExists()
            capture("$device-${s.name.lowercase()}")
        }
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun searchFiltersByNameAndFolderChipsFilter() {
        compose.setContent { TrazoTheme(style = UiStyle.PAPEL) { NotebookListScreen({ _, _ -> }, {}, {}) } }
        settle()
        // El campo recién existe al tocar la búsqueda: con un diálogo abierto es el único.
        assertTrue(compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Buscar en tus notas").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("calculo")
        compose.waitForIdle()
        compose.onNodeWithText("Cálculo I").assertExists()
        compose.onNodeWithText("Física I").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cerrar búsqueda").performClick()
        compose.onNodeWithText("Química").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laboratorio").assertExists()
        compose.onNodeWithText("Cálculo I").assertDoesNotExist()
        compose.onNodeWithContentDescription("Opciones de la carpeta Química").assertExists()
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun whatWasBeingLookedAtSurvivesLeavingTheScreen() {
        var home by mutableStateOf(true)
        // Como en la app: cada pantalla guarda lo suyo mientras hay otra encima.
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val saved = rememberSaveableStateHolder()
            TrazoTheme { if (home) saved.SaveableStateProvider(0) { NotebookListScreen({ _, _ -> }, {}, {}) } }
        }
        settle()
        compose.onNodeWithText("Química").performClick()
        compose.runOnIdle { home = false }
        compose.waitForIdle()
        compose.runOnIdle { home = true }
        settle()
        compose.onNodeWithText("Laboratorio").assertExists()
        compose.onNodeWithText("Cálculo I").assertDoesNotExist()
        // Android cierra la app en segundo plano y después se vuelve a abrir.
        restoration.emulateSavedInstanceStateRestore()
        settle()
        compose.onNodeWithText("Laboratorio").assertExists()
        compose.onNodeWithText("Cálculo I").assertDoesNotExist()
    }

    @Test
    fun emptyStateKeepsTheHeaderAndTheNewButton() {
        app.repository.listNotebooks().forEach { app.repository.deleteNotebook(it.id) }
        app.repository.loadHome()
        compose.setContent { TrazoTheme(style = UiStyle.SUIZO) { NotebookListScreen({ _, _ -> }, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Creá un cuaderno y escribí con el lápiz.").assertExists()
        compose.onNodeWithContentDescription("Más opciones").assertExists()
        compose.onNodeWithText("Nuevo cuaderno", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Crear").assertExists()
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun sidebarOffersPatternsAndSettings() {
        var opened = ""
        compose.setContent { TrazoTheme(style = UiStyle.GRAFITO) { NotebookListScreen({ _, _ -> }, { opened = "patrones" }, { opened = "preferencias" }) } }
        settle()
        compose.onNodeWithText("Biblioteca de patrones").performClick()
        assertEquals("patrones", opened)
        compose.onNodeWithText("Preferencias").performClick()
        assertEquals("preferencias", opened)
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun menuMovesANotebookInTheManualOrder() {
        compose.setContent { TrazoTheme { NotebookListScreen({ _, _ -> }, {}, {}) } }
        settle()
        chooseManual()
        compose.onNodeWithContentDescription("Opciones de Cálculo I").performClick()
        compose.onNodeWithText("Bajar").performClick()
        compose.waitUntil(5_000) { orderNames().take(2) == listOf("Física I", "Cálculo I") }
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun movingInsideAFolderUsesWhatIsOnScreen() {
        compose.setContent { TrazoTheme { NotebookListScreen({ _, _ -> }, {}, {}) } }
        settle()
        chooseManual()
        compose.onNodeWithText("Química").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Opciones de Química orgánica").performClick()
        compose.onNodeWithText("Bajar").performClick()
        compose.waitUntil(5_000) { orderNames().filter { it == "Laboratorio" || it == "Química orgánica" } == listOf("Laboratorio", "Química orgánica") }
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun draggingACoverReordersTheGrid() = dragFirstOntoSecond(UiStyle.PAPEL, Offset(230f, 0f))

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun draggingARowReordersTheTable() = dragFirstOntoSecond(UiStyle.SUIZO, Offset(0f, 80f))

    private fun dragFirstOntoSecond(style: UiStyle, by: Offset) {
        compose.setContent { TrazoTheme(style = style) { NotebookListScreen({ _, _ -> }, {}, {}) } }
        settle()
        chooseManual()
        // Sin fusionar: en la tabla la fila entera junta las descripciones y el dedo caería fuera del asidero.
        compose.onNodeWithContentDescription("Mover Cálculo I", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(8) { moveBy(by / 8f) }
            up()
        }
        compose.waitUntil(5_000) { orderNames().take(2) == listOf("Física I", "Cálculo I") }
    }

    private fun chooseManual() {
        compose.onNodeWithText("Ordenar:", substring = true).performClick()
        compose.onNodeWithText("Ordenar: Manual (arrastrar)").performClick()
        compose.waitForIdle()
    }

    private fun orderNames(): List<String> {
        val names = app.repository.listNotebooks().associate { it.id to it.name }
        return app.repository.manualOrder().mapNotNull { names[it] }
    }

    /** Las tapas se dibujan fuera del hilo principal. */
    private fun settle() {
        repeat(30) {
            compose.waitForIdle()
            Thread.sleep(40)
        }
    }

    private fun inside(node: SemanticsNodeInteraction, what: String) {
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bounds = node.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "$what se sale de la pantalla: $bounds",
            bounds.width > 0 && bounds.left >= 0 && bounds.top >= 0 && bounds.right <= screen.right && bounds.bottom <= screen.bottom,
        )
    }

    private fun capture(name: String) {
        if (System.getProperty("trazo.capturas") != "true") return
        compose.runOnIdle {
            val view: View = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val dir = File("../build/capturas").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    /** Unos renglones de «letra» en la parte de arriba de la hoja, distintos en cada cuaderno. */
    private fun handwriting(seed: Int): List<InkStroke> {
        val colors = listOf(0xFF1E4FA0.toInt(), 0xFFB3261E.toInt(), 0xFF2E7D32.toInt(), 0xFF1E2A38.toInt(), 0xFF6A3FA0.toInt())
        return (0 until 3).flatMap { line ->
            (0 until 3 - line % 2).map { word ->
                val left = 130f + word * 270f + seed * 7f
                val base = 170f + line * 128f
                val points = (0..90).map { i ->
                    val t = i / 90f
                    InkPoint(
                        left + t * 200f + 22f * sin(t * (34 + seed + word)),
                        base - 30f * cos(t * (34 + seed + word)) * (0.5f + 0.5f * sin(t * (9 + line))),
                    )
                }
                InkStroke("$seed-$line-$word", points, color = colors[(seed + line / 2) % colors.size], width = 6f)
            }
        }
    }
}
