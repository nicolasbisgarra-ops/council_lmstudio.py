package io.trazo.app.ui

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import io.trazo.core.Match
import io.trazo.core.InkEvent
import io.trazo.ai.TutorRole
import io.trazo.app.data.AiChatMessage
import io.trazo.app.ink.Viewport
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import io.trazo.core.AiNote
import io.trazo.core.Bounds
import io.trazo.core.PageAi
import io.trazo.app.TrazoApp
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Dibuja las pantallas por estilo y tamaño; con -Dtrazo.capturas=true guarda los PNG en build/capturas/. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TrazoApp::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensCaptureTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: TrazoApp get() = RuntimeEnvironment.getApplication() as TrazoApp
    private val capture = System.getProperty("trazo.capturas") == "true"
    private var scene by mutableStateOf<Pair<String, @Composable () -> Unit>>("" to {})
    private var style by mutableStateOf(UiStyle.PAPEL)
    private var host: View? = null

    @Before fun reset() = app.settings.update { TrazoSettings() }

    @After fun restore() = app.settings.update { TrazoSettings() }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun phone() = tour("cel")

    @Test @Config(qualifiers = "w800dp-h360dp-land-xhdpi") fun phoneLandscape() = tour("cel-apaisado", short = true)

    @Test @Config(qualifiers = "w753dp-h1204dp-mdpi") fun tabletPortrait() = tour("tab-vertical", short = true)

    @Test @Config(qualifiers = "w1204dp-h753dp-land-mdpi") fun tablet() = tour("tab")

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun phoneBigLetters() {
        RuntimeEnvironment.setFontScale(1.3f)
        tour("cel-130", short = true)
    }

    private fun tour(size: String, short: Boolean = false) {
        compose.setContent {
            val (name, content) = scene
            val st = style
            host = LocalView.current
            TrazoTheme(style = st) { key(name, st) { content() } }
        }
        show("$size-practica") { PracticeScreen(app.study, errors, onBack = {}) }
        show("$size-examen") { StudySessionScreen(app.study, errors, onBack = {}) }
        show("$size-errores") { ErrorSheetScreen(notebookId = errorBook, onBack = {}, onOpenPage = {}, onPractice = {}) }
        val vm = editor()
        show("$size-grafica", dialog = true) { GraphDialog(vm, darkPaper = false) {} }
        visible("Ajustar", "Poner en la hoja", "Agregar función")
        show("$size-chat") { AiChatPanel(vm, Modifier.width(if (size.startsWith("cel")) 330.dp else 400.dp).fillMaxHeight()) }
        show("$size-chat-angosto") { AiChatPanel(vm, Modifier.width(240.dp).fillMaxHeight()) }
        listOf("Ver en otro dispositivo", "Revisar de nuevo", "Plegar el chat", "Enviar").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        show("$size-ambiguo") { AmbiguityBubble(ambiguous(), 200f to 300f, Viewport(), onChoose = {}) }
        compose.onNodeWithContentDescription("Conservar mi escritura").assertIsDisplayed()
        vm.openImageEditor({ picture() }, darkPaper = false)
        compose.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); vm.imageEdit != null }
        show("$size-recorte", dialog = true) { vm.imageEdit?.let { ImageCropDialog(vm, it, darkPaper = false) } }
        visible("Toda la imagen", "Vista previa", "Cancelar", "Listo")
        vm.cancelImageEdit()
        show("$size-compartir", dialog = true) { WebShareDialog {} }
        val sections = if (short) listOf(null, PreferenceSection.APPEARANCE) else listOf(null) + PreferenceSection.entries
        for (s in sections) show("$size-pref-${s?.name ?: "lista"}") { SettingsScreen(onBack = {}, initialSection = s?.name) }
        if (!short) for (st in UiStyle.entries.filter { it != UiStyle.PAPEL }) {
            app.settings.update { it.copy(uiStyle = st) }
            show("$size-chat-${st.name}", st) { AiChatPanel(vm, Modifier.width(360.dp).fillMaxHeight()) }
            show("$size-examen-${st.name}", st) { StudySessionScreen(app.study, errors, onBack = {}) }
            show("$size-pref-APPEARANCE-${st.name}", st) { SettingsScreen(onBack = {}, initialSection = "APPEARANCE") }
        }
        app.settings.update { TrazoSettings() }
    }

    private val errors = listOf(
        AiNote("n1", line = 1, kind = "CALCULATION", short = "Error de signo al pasar el término", fix = "x = -3", bounds = Bounds(0f, 0f, 10f, 10f)),
    )
    private val errorBook by lazy {
        val book = app.repository.createNotebook("Errores")
        app.repository.saveNotebook(book.copy(pages = listOf(book.pages[0].copy(ai = PageAi(notes = errors)))))
        book.id
    }

    private fun editor(): EditorViewModel {
        val book = app.repository.createNotebook("Capturas")
        val message = "La derivada de \\(x^3\\) es \\(3x^2\\). Revisá el renglón 2: falta un signo.\n\n\\[\\int_0^2 3x^2\\,dx = 8\\]"
        app.aiChats.save(
            book.id, book.pages[0].id,
            listOf(
                AiChatMessage(TutorRole.STUDENT, "¿Está bien lo que hice?", 1L),
                AiChatMessage(TutorRole.TUTOR, message, 2L, line = 2, correct = false, verdict = "Signo cambiado", strokeIds = listOf("x")),
            ),
        )
        var vm: EditorViewModel? = null
        compose.runOnUiThread {
            vm = ViewModelProvider(ViewModelStore(), object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = EditorViewModel(app, book.id) as T
            })[EditorViewModel::class.java]
        }
        compose.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); !vm!!.loading }
        return vm!!
    }

    private fun ambiguous(): InkEvent.Ambiguous {
        val two = app.repository.patterns.value.filter { it.outputInk.isNotEmpty() }.take(2).map { Match(it, 0.9f) }
        return InkEvent.Ambiguous(two, emptyList(), Bounds(0f, 0f, 10f, 10f))
    }

    private fun picture(): ByteArrayInputStream {
        val bmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFDDD5C0.toInt()) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return ByteArrayInputStream(out.toByteArray())
    }

    private fun visible(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertIsDisplayed() }

    private fun show(name: String, st: UiStyle = UiStyle.PAPEL, dialog: Boolean = false, content: @Composable () -> Unit) {
        compose.runOnIdle { style = st; scene = name to content }
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        if (capture) shot(name, dialog)
    }

    // captureToImage se cuelga con el Looper de Robolectric: se dibuja la vista raíz a un bitmap.
    private fun shot(name: String, dialog: Boolean) = compose.runOnUiThread {
        val view = if (dialog) ShadowDialog.getLatestDialog().window!!.decorView else host!!.rootView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val dir = File("../build/capturas").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
