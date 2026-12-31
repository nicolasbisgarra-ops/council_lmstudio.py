package io.trazo.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.trazo.app.MainActivity
import io.trazo.app.TrazoApp
import io.trazo.app.data.BarDock
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
import io.trazo.app.ink.InkCanvasView
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** El editor en cada estilo y tamaño: los controles están y no se salen de la pantalla. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TrazoApp::class, sdk = [34])
class EditorStylesGuiTest {
    private val STATUS_BAR = 0

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app: TrazoApp
        get() = compose.activity.application as TrazoApp

    private var notebookId: String? = null

    @After
    fun cleanUp() {
        notebookId?.let(app.repository::deleteNotebook)
        compose.runOnIdle { app.settings.update { TrazoSettings() } }
    }

    @Test @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun tabletLandscape() = everyStyle("1204x753")

    @Test @Config(qualifiers = "w753dp-h1204dp-port-mdpi")
    fun tabletPortrait() = everyStyle("753x1204")

    @Test @Config(qualifiers = "w360dp-h800dp-port-mdpi")
    fun phonePortrait() = everyStyle("360x800")

    @Test @Config(qualifiers = "w800dp-h360dp-land-mdpi")
    fun phoneLandscape() = everyStyle("800x360")

    @Test @Config(qualifiers = "w1204dp-h753dp-land-mdpi", fontScale = 1.3f)
    fun tabletLandscapeLargeText() = everyStyle("1204x753-130")

    @Test @Config(qualifiers = "w360dp-h800dp-port-mdpi")
    fun menusOnPhone() = menusAndDocks("360x800")

    @Test @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun menusAndDocksOnTablet() = menusAndDocks("1204x753")

    /** La herramienta elegida se ve al armar la barra, aunque esté al final de la fila. */
    @Test @Config(qualifiers = "w360dp-h800dp-port-mdpi")
    fun phoneShowsTheSelectedTool() {
        openEditor()
        val pan = "Mano: desplazar la hoja"
        compose.onNodeWithContentDescription(pan).performScrollTo().performClick()
        for (dock in listOf(BarDock.FREE, BarDock.TOP)) {
            compose.runOnIdle { app.settings.update { it.copy(toolbarDock = dock) } }
            compose.waitForIdle()
        }
        shot("phone-mano")
        val b = compose.onNodeWithContentDescription(pan).fetchSemanticsNode().boundsInRoot
        assertTrue("la herramienta elegida no se ve: $b", b.width >= 39f && b.right <= compose.activity.window.decorView.width)
    }

    private fun menusAndDocks(size: String) {
        openEditor()
        for (style in listOf(UiStyle.PAPEL, UiStyle.SUIZO, UiStyle.GRAFITO)) {
            compose.runOnIdle { app.settings.update { it.copy(uiStyle = style) } }
            compose.waitForIdle()
            popup("$style-$size-herramienta", "Grosor") {
                val pen = compose.onNodeWithContentDescription("Pluma")
                runCatching { pen.performScrollTo() } // la fila del teléfono quedó corrida
                pen.performClick()
            }
            popup("$style-$size-mas", "Nueva página") { compose.onNodeWithContentDescription("Más opciones").performClick() }
            popup("$style-$size-hoja", "Rayado") {
                if (size.startsWith("360")) compose.onNodeWithContentDescription("Hoja").performScrollTo().performClick()
                else openSheet()
            }
            compose.onNodeWithContentDescription("Páginas").performClick()
            compose.waitForIdle()
            shot("$style-$size-paginas")
            compose.onNodeWithContentDescription("Minimizar vista previa de páginas").performClick()
        }
        if (size.startsWith("360")) return
        for (dock in listOf(BarDock.LEFT, BarDock.FREE)) {
            compose.runOnIdle { app.settings.update { it.copy(uiStyle = UiStyle.GRAFITO, toolbarDock = dock) } }
            compose.waitForIdle()
            shot("GRAFITO-$size-$dock")
            compose.onNodeWithContentDescription("Volver").assertExists()
            compose.onNodeWithContentDescription("Deshacer").assertExists()
        }
    }

    /** Abre un menú, comprueba que [text] está y lo cierra. */
    private fun popup(name: String, text: String, open: () -> Unit) {
        open()
        compose.waitForIdle()
        compose.onAllNodesWithText(text).onFirst().assertExists()
        shot(name)
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
    }

    private fun openSheet() {
        compose.onAllNodes(hasContentDescription("Hoja y zoom", substring = true).or(hasClickLabel("Hoja y zoom")))
            .onFirst().performClick()
    }

    private fun openEditor() {
        val name = "Álgebra lineal"
        notebookId = app.repository.createNotebook(name).id
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Pluma").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun everyStyle(size: String) {
        openEditor()
        for (style in UiStyle.entries) {
            compose.runOnIdle { app.settings.update { it.copy(uiStyle = style) } }
            compose.waitForIdle()
            shot("editor-$style-$size")
            val window = compose.activity.window.decorView
            // Volver, deshacer, Modo IA, páginas y menú: siempre enteros en pantalla.
            for (desc in listOf("Volver", "Deshacer", "Modo IA", "Páginas", "Más opciones")) {
                val nodes = compose.onAllNodesWithContentDescription(desc, substring = desc == "Páginas").fetchSemanticsNodes()
                // En teléfono acostado o angosto la fila de abajo se desliza.
                if (desc == "Deshacer" && size.startsWith("360")) continue
                assertTrue("$style $size: falta $desc", nodes.isNotEmpty())
                val b = nodes.first().boundsInRoot
                assertTrue(
                    "$style $size: $desc fuera de pantalla $b",
                    b.left >= 0 && b.top >= 0 && b.right <= window.width + 0.5f && b.bottom <= window.height + 0.5f &&
                        b.width >= 30f && b.height >= 30f,
                )
            }
            compose.onNodeWithContentDescription("Pluma").assertExists()
            if (size.startsWith("360") || size.startsWith("800")) checkPhoneBar("$style $size", size.startsWith("800"))
            val tablet = size.startsWith("1204") || size.startsWith("753")
            if (tablet && style != UiStyle.CLASSIC) {
                compose.onNodeWithContentDescription("Grosor grueso").assertExists()
                val extras = compose.onNodeWithContentDescription("Ayudas e insertar").assertExists()
                runCatching { extras.performScrollTo() } // sin fila deslizable ya está a la vista
                extras.performClick()
                compose.onNodeWithContentDescription("Insertar patrón").assertExists()
                androidx.test.espresso.Espresso.pressBack()
                compose.waitForIdle()
                // Página, zoom y fondo: desde la píldora, la cabecera o el zoom de la barra.
                openSheet()
                for (desc in listOf("Alejar", "Acercar", "Página anterior", "Nueva página")) {
                    compose.onNodeWithContentDescription(desc).assertExists()
                }
                compose.onNodeWithText("Rayado").assertExists()
                androidx.test.espresso.Espresso.pressBack()
                compose.waitForIdle()
            }
        }
    }

    /** La barra del teléfono son dos filas y lo que no se desliza está entero. */
    private fun checkPhoneBar(where: String, landscape: Boolean) {
        var top = 0
        compose.runOnUiThread {
            val canvas = compose.activity.window.decorView.findViewWithTag<InkCanvasView>(InkCanvasView.TAG)
            val xy = IntArray(2).also(canvas::getLocationInWindow)
            top = xy[1]
        }
        // mdpi: 1 px = 1 dp; Robolectric no reserva barra de estado.
        assertTrue("$where: la barra llega a $top", top <= (if (landscape) 96 else 104) + STATUS_BAR)
        val width = compose.activity.window.decorView.width
        for (desc in listOf("Volver", "Pluma", "Deshacer", "Rehacer", "Modo IA", "Páginas", "Más opciones", "Página anterior", "Nueva página")) {
            val b = compose.onNodeWithContentDescription(desc).fetchSemanticsNode().boundsInRoot
            assertTrue("$where: $desc cortado $b", b.left >= 0 && b.right <= width + 0.5f && b.width >= 39f && b.height >= 39f)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun windows(): List<Pair<View, WindowManager.LayoutParams>> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val global = type.getMethod("getInstance").invoke(null)
        fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }.get(global)
        val views = field("mViews") as List<View>
        val params = field("mParams") as List<WindowManager.LayoutParams>
        return views.zip(params)
    }

    private fun hasClickLabel(label: String) = SemanticsMatcher("onClickLabel = $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    private fun shot(name: String) {
        if (System.getProperty("trazo.capturas") != "true") return
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            // Menús y paneles son ventanas aparte: se dibujan encima, donde las puso el sistema.
            for ((root, params) in windows()) {
                if (root === view) continue
                canvas.save()
                if (params.gravity and Gravity.LEFT == Gravity.LEFT) canvas.translate(params.x.toFloat(), params.y.toFloat())
                else canvas.translate((view.width - root.width) / 2f, (view.height - root.height) / 2f)
                root.draw(canvas)
                canvas.restore()
            }
            val dir = File("../build/capturas").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
    }
}
