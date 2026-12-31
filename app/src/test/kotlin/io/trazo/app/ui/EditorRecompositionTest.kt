package io.trazo.app.ui

import android.os.Looper
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.trazo.app.MainActivity
import io.trazo.app.TrazoApp
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
import io.trazo.app.ink.InkCanvasView
import io.trazo.core.PointerKind
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Escribir no recompone la pantalla, la barra ni el lienzo, tampoco cuando se autoguarda. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TrazoApp::class, sdk = [34])
class EditorRecompositionTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app: TrazoApp
        get() = compose.activity.application as TrazoApp

    private var notebookId: String? = null
    private val counts = HashMap<String, Int>()

    @Before
    fun reset() {
        compose.runOnIdle { app.settings.update { TrazoSettings(gesturesEnabled = false) } }
    }

    @After
    fun cleanUp() {
        EditorProbe.onRecompose = null
        notebookId?.let(app.repository::deleteNotebook)
        compose.runOnIdle { app.settings.update { TrazoSettings() } }
    }

    @Test
    fun aNewStrokeRecomposesNeitherScreenNorBarNorCanvas() {
        openNotebook()
        assertWritingRecomposesNothing(listOf("screen", "content", "bar", "canvas"))
    }

    /** Las barras, el riel, la tarjeta, las islas y la píldora de cada estilo tampoco. */
    @Test
    @Config(qualifiers = "w1204dp-h753dp-land-mdpi")
    fun styledTabletBarsStayStillWhileWriting() {
        openNotebook()
        for (style in UiStyle.entries - UiStyle.CLASSIC) {
            counts.clear()
            compose.runOnIdle { app.settings.update { it.copy(uiStyle = style) } }
            settle()
            val own = when (style) {
                UiStyle.GRAFITO -> listOf("rail")
                UiStyle.PASTEL -> listOf("card")
                UiStyle.FLOTANTE -> listOf("island", "pill")
                else -> listOf("pill")
            }
            assertWritingRecomposesNothing(listOf("bar") + own)
        }
    }

    private fun openNotebook() {
        val name = "Recomposición ${System.currentTimeMillis()}"
        notebookId = app.repository.createNotebook(name).id
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        EditorProbe.onRecompose = { counts.merge(it, 1, Int::plus) }
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Pluma").fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    private fun assertWritingRecomposesNothing(present: List<String>) {
        present.forEach { assertTrue("sin contar $it: $counts", (counts[it] ?: 0) > 0) }

        stroke(200f)
        settle()
        compose.onNodeWithContentDescription("Deshacer").assertIsEnabled()

        counts.clear()
        stroke(300f)
        stroke(400f)
        settle()
        assertEquals("$counts", emptyMap<String, Int>(), counts.toMap())
    }

    private fun stroke(y: Float) = compose.runOnUiThread {
        val canvas = compose.activity.window.decorView.findViewWithTag<InkCanvasView>(InkCanvasView.TAG)
        val controller = requireNotNull(canvas.controller)
        val t = android.os.SystemClock.uptimeMillis()
        controller.penDown(200f, y, 0.7f, t, PointerKind.STYLUS)
        controller.penMove(300f, y + 30f, 0.7f, t + 30)
        controller.penUp(360f, y, 0.7f, t + 60)
    }

    /** Deja pasar el autoguardado (700 ms) y la recomposición que dispare. */
    private fun settle() {
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        compose.waitForIdle()
    }
}
