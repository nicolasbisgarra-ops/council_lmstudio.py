package io.trazo.app

import android.os.Bundle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.trazo.app.ui.EditorScreen
import io.trazo.app.ui.LocalDarkTheme
import io.trazo.app.ui.NotebookListScreen
import io.trazo.app.ui.PatternEditorScreen
import io.trazo.app.ui.PatternLibraryScreen
import io.trazo.app.ui.SettingsScreen
import io.trazo.app.ui.TrazoTheme
import io.trazo.core.InkStroke

sealed interface Screen {
    data object Notebooks : Screen
    /** @param page hoja a abrir (un resultado de búsqueda); null = la última abierta. */
    data class Editor(val notebookId: String, val page: Int? = null) : Screen
    data object Patterns : Screen
    /** @param seedGesture gesto de la hoja para empezar un patrón nuevo ("enseñar este gesto"). */
    data class PatternEdit(val patternId: String?, val seedGesture: List<InkStroke>? = null) : Screen
    /** @param section página de preferencias a abrir (nombre de [io.trazo.app.ui.PreferenceSection]); null = la lista. */
    data class Settings(val section: String? = null) : Screen
    data class Study(val notebookId: String, val exam: Boolean) : Screen
    data class Errors(val notebookId: String) : Screen
}

/** Entrada de la pila: cada pantalla tiene su propio almacén de ViewModels, que se limpia al salir. */
class NavEntry(val screen: Screen, val id: Int) : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

/** Pila de pantallas; sobrevive a rotaciones. */
class NavViewModel : ViewModel() {
    // Arranca en la hora para no heredar el estado guardado de una ejecución anterior (la pila no se guarda).
    private var nextId = (System.currentTimeMillis() / 1000).toInt()
    val stack = mutableStateListOf(NavEntry(Screen.Notebooks, 0))
    fun push(s: Screen) { stack += NavEntry(s, nextId++) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex).viewModelStore.clear() }
    override fun onCleared() { stack.forEach { it.viewModelStore.clear() } }
}

class MainActivity : ComponentActivity() {
    private val nav: NavViewModel by viewModels()

    /**
     * Pide el modo de pantalla más rápido (120 Hz en tabletas y teléfonos que lo tienen) con la misma
     * resolución. Sin esto muchos equipos bajan a 60 Hz en apps que no lo piden y la tinta se siente atrasada.
     */
    @Suppress("DEPRECATION")
    private fun preferHighestRefreshRate() {
        runCatching {
            val display = windowManager.defaultDisplay ?: return
            val current = display.mode
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            if (best.modeId != window.attributes.preferredDisplayModeId) {
                window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        preferHighestRefreshRate()
        if (savedInstanceState == null && nav.stack.size == 1) {
            intent.getStringExtra(EXTRA_NOTEBOOK_ID)?.let { nav.push(Screen.Editor(it)) }
        }
        val banner = intent.getStringExtra(EXTRA_DEMO_BANNER)
        setContent {
            val settings by trazo.settings.settings.collectAsState()
            TrazoTheme(settings.themeMode, settings.accent, settings.accent2, settings.uiStyle) {
                // Íconos de las barras del sistema según el tema elegido en la app, no el del sistema.
                val dark = LocalDarkTheme.current
                DisposableEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                    )
                    onDispose {}
                }
                TrazoRoot(nav, banner)
            }
        }
    }

    // La sincronización busca a los otros dispositivos y sincroniza solo con Trazo en primer plano.
    override fun onStart() {
        super.onStart()
        // Armar la sincronización lee el repositorio: fuera del hilo principal para no demorar el inicio.
        val app = trazo
        app.background.execute {
            app.sync.setForeground(true)
            app.web.resume()
        }
        val log = trazo.settings.settings.value.deviceLog
        io.trazo.app.data.InkProbe.enabled = log
        if (log) trazo.deviceLog.start(window)
    }

    private var touchDownAt = 0L

    /** Cada toque en cualquier parte de la app queda en el registro (qué herramienta y cuánto duró). */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                touchDownAt = ev.eventTime
                val tool = when (ev.getToolType(0)) {
                    android.view.MotionEvent.TOOL_TYPE_STYLUS -> "stylus"
                    android.view.MotionEvent.TOOL_TYPE_ERASER -> "eraser"
                    android.view.MotionEvent.TOOL_TYPE_FINGER -> "finger"
                    else -> "other"
                }
                io.trazo.app.data.ActionTrace.act("touch:$tool")
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> io.trazo.app.data.ActionTrace.act("touch:+${ev.pointerCount}")
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                io.trazo.app.data.ActionTrace.act(
                    if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) "release" else "cancel",
                    (ev.eventTime - touchDownAt).toFloat(),
                )
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onStop() {
        if (trazo.settings.settings.value.deviceLog) trazo.deviceLog.stop()
        val app = trazo
        app.background.execute { app.sync.setForeground(false) }
        super.onStop()
    }

    companion object {
        // Velos de la barra de navegación con botones: los mismos que usa enableEdgeToEdge por defecto.
        private val LIGHT_SCRIM = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)

        /** Abre directamente un cuaderno (atajos y pruebas instrumentadas). */
        const val EXTRA_NOTEBOOK_ID = "io.trazo.extra.NOTEBOOK_ID"
        /** Cartel de interfaz que identifica una demo automatizada (no aparece sobre la hoja). */
        const val EXTRA_DEMO_BANNER = "io.trazo.extra.DEMO_BANNER"
    }
}

private const val TRANSITION_MS = 140

@Composable
private fun TrazoRoot(nav: NavViewModel, banner: String?) {
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }
    val entry = nav.stack.last()
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.SideEffect { context.trazo.deviceLog.screen = entry.screen::class.simpleName ?: "" }
    // Guarda el estado (desplazamiento, campos) de las pantallas que quedan debajo.
    val saved = rememberSaveableStateHolder()
    val first = remember { entry }
    var navigated by remember { mutableStateOf(false) }
    if (entry !== first) navigated = true
    // El estado de las pantallas que salieron de la pila se descarta.
    val visited = remember { mutableSetOf<Int>() }
    LaunchedEffect(entry) {
        visited += entry.id
        val live = nav.stack.map { it.id }
        visited.filterNot { it in live }.forEach { saved.removeState(it); visited -= it }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        key(entry) {
            // Entrada corta: solo la pantalla nueva aparece, sin componer las dos a la vez.
            val enter = remember { Animatable(if (navigated) 0.3f else 1f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(TRANSITION_MS)) }
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    alpha = enter.value
                    translationY = (1f - enter.value) * 16.dp.toPx()
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            ) {
                saved.SaveableStateProvider(entry.id) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides entry) {
                        ScreenContent(entry.screen, nav)
                    }
                }
            }
        }
        if (banner != null) {
            Text(
                banner,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0xCC2B2F2E))
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ScreenContent(screen: Screen, nav: NavViewModel) {
    when (screen) {
        Screen.Notebooks -> NotebookListScreen(
            onOpen = { id, page -> nav.push(Screen.Editor(id, page)) },
            onPatterns = { nav.push(Screen.Patterns) },
            onSettings = { nav.push(Screen.Settings()) },
        )
        is Screen.Editor -> EditorScreen(
            notebookId = screen.notebookId,
            startPage = screen.page,
            onBack = nav::pop,
            onPatterns = { nav.push(Screen.Patterns) },
            onSettings = { nav.push(Screen.Settings()) },
            onTeachNewPattern = { gesture -> nav.push(Screen.PatternEdit(null, gesture)) },
            onAiSettings = { nav.push(Screen.Settings("AI")) },
            onPractice = { nav.push(Screen.Study(screen.notebookId, false)) },
            onExam = { nav.push(Screen.Study(screen.notebookId, true)) },
            onErrors = { nav.push(Screen.Errors(screen.notebookId)) },
        )
        Screen.Patterns -> PatternLibraryScreen(
            onBack = nav::pop,
            onEdit = { nav.push(Screen.PatternEdit(it)) },
        )
        is Screen.PatternEdit -> PatternEditorScreen(patternId = screen.patternId, seedGesture = screen.seedGesture, onDone = nav::pop)
        is Screen.Settings -> SettingsScreen(onBack = nav::pop, initialSection = screen.section)
        is Screen.Study -> io.trazo.app.ui.StudyDestination(screen.notebookId, screen.exam, nav::pop)
        is Screen.Errors -> io.trazo.app.ui.ErrorSheetScreen(
            notebookId = screen.notebookId,
            onBack = nav::pop,
            // Cierra la hoja de errores y el editor de abajo, y vuelve a abrir el cuaderno en esa hoja.
            onOpenPage = { page ->
                nav.pop()
                if ((nav.stack.lastOrNull()?.screen as? Screen.Editor)?.notebookId == screen.notebookId) nav.pop()
                nav.push(Screen.Editor(screen.notebookId, page))
            },
            onPractice = { nav.pop(); nav.push(Screen.Study(screen.notebookId, false)) },
        )
    }
}
