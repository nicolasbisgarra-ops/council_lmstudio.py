package io.trazo.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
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
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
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

    private fun everyStyle(size: String) {
        val name = "Álgebra lineal"
        notebookId = app.repository.createNotebook(name).id
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Pluma").fetchSemanticsNodes().isNotEmpty() }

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
                compose.onAllNodes(hasContentDescription("Hoja y zoom", substring = true).or(hasClickLabel("Hoja y zoom")))
                    .onFirst().performClick()
                for (desc in listOf("Alejar", "Acercar", "Página anterior", "Nueva página")) {
                    compose.onNodeWithContentDescription(desc).assertExists()
                }
                compose.onNodeWithText("Rayado").assertExists()
                androidx.test.espresso.Espresso.pressBack()
                compose.waitForIdle()
            }
        }
    }

    private fun hasClickLabel(label: String) = SemanticsMatcher("onClickLabel = $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    private fun shot(name: String) {
        if (System.getProperty("trazo.capturas") != "true") return
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            val dir = File("../build/capturas").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
    }
}
