package io.trazo.app.bench

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import io.trazo.app.trazo
import io.trazo.app.ui.TrazoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pantalla de la prueba de rendimiento (Ajustes › General › Prueba de rendimiento). Corre todo dentro de la
 * app, guarda cada parte apenas termina y al final deja un informe para compartir o guardar en Descargas.
 */
class BenchmarkActivity : ComponentActivity(), BenchHost {
    private sealed interface UiState {
        data class Idle(val interrupted: Interrupted?) : UiState
        data class Running(val progress: BenchProgress) : UiState
        data class Done(val files: BenchReportFiles, val summary: String) : UiState
        data class Error(val message: String) : UiState
    }

    private val state = MutableStateFlow<UiState>(UiState.Idle(null))
    private val withPen = MutableStateFlow(true)
    private val savedNote = MutableStateFlow<String?>(null)
    private lateinit var runner: BenchRunner
    private lateinit var inkHost: FrameLayout
    private lateinit var banner: TextView
    private val skip = AtomicBoolean(false)
    private var job: Job? = null

    override val hostWindow: Window get() = window

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runner = BenchRunner(applicationContext)
        state.value = UiState.Idle(runner.interrupted())

        val root = FrameLayout(this)
        val compose = ComposeView(this).apply {
            setContent {
                val settings by trazo.settings.settings.collectAsState()
                TrazoTheme(settings.themeMode, settings.accent, settings.accent2, settings.uiStyle) {
                    Surface(Modifier.fillMaxSize()) { Screen() }
                }
            }
        }
        root.addView(compose, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        inkHost = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(Color.WHITE) }
        root.addView(inkHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        banner = TextView(this).apply {
            visibility = View.GONE
            setBackgroundColor(0xCC000000.toInt())
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(32, 48, 32, 24)
            setOnClickListener { skip.set(true) }
        }
        root.addView(banner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        setContentView(root)
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    // --- BenchHost ---------------------------------------------------------------------------------------------

    override suspend fun showView(view: View, widthPx: Int?, heightPx: Int?) = withContext(Dispatchers.Main) {
        inkHost.removeAllViews()
        val lp = FrameLayout.LayoutParams(
            widthPx ?: ViewGroup.LayoutParams.MATCH_PARENT,
            heightPx ?: ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER,
        )
        inkHost.addView(view, lp)
        inkHost.visibility = View.VISIBLE
    }

    override suspend fun hideView() = withContext(Dispatchers.Main) {
        inkHost.removeAllViews()
        inkHost.visibility = View.GONE
    }

    override fun setBanner(text: String?) {
        runOnUiThread {
            banner.text = text.orEmpty()
            banner.visibility = if (text == null) View.GONE else View.VISIBLE
        }
    }

    override fun consumeSkip(): Boolean = skip.getAndSet(false)

    // --- Corrida -----------------------------------------------------------------------------------------------

    private fun start(quick: Boolean, resume: Boolean) {
        if (job?.isActive == true) return
        skip.set(false)
        savedNote.value = null
        val interrupted = (state.value as? UiState.Idle)?.interrupted
        val pen = if (resume && interrupted != null) interrupted.withPen else withPen.value
        val mode = if (resume && interrupted != null) interrupted.quick else quick
        state.value = UiState.Running(BenchProgress(title = "Preparando…"))
        job = lifecycleScope.launch {
            try {
                val files = runner.run(mode, pen, resume, this@BenchmarkActivity) { p -> state.value = UiState.Running(p) }
                val text = withContext(Dispatchers.IO) { files.text.readText() }
                state.value = UiState.Done(files, text)
            } catch (e: CancellationException) {
                hideView()
                setBanner(null)
                state.value = UiState.Idle(runner.interrupted())
            } catch (e: Throwable) {
                hideView()
                setBanner(null)
                state.value = UiState.Error("${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun share(files: BenchReportFiles) {
        val uris = arrayListOf(files.json, files.text).map {
            FileProvider.getUriForFile(this, "$packageName.files", it)
        }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_SUBJECT, "Prueba de rendimiento de Trazo · ${files.json.nameWithoutExtension}")
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Compartir informe"))
    }

    private fun saveToDownloads(files: BenchReportFiles) {
        lifecycleScope.launch {
            val note = withContext(Dispatchers.IO) {
                runCatching {
                    listOf(files.json to "application/json", files.text to "text/plain").forEach { (f, mime) -> copyToDownloads(this@BenchmarkActivity, f, mime) }
                    "Guardado en Descargas › Trazo: ${files.json.name} y ${files.text.name}"
                }.getOrElse { "No se pudo guardar en Descargas (${it.message}). Usá Compartir." }
            }
            savedNote.value = note
        }
    }

    // --- Pantalla ----------------------------------------------------------------------------------------------

    @Composable
    private fun Screen() {
        val s by state.collectAsState()
        val pen by withPen.collectAsState()
        val note by savedNote.collectAsState()
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Prueba de rendimiento", style = MaterialTheme.typography.headlineSmall)
            when (val st = s) {
                is UiState.Idle -> Idle(st.interrupted, pen)
                is UiState.Running -> Running(st.progress)
                is UiState.Done -> Done(st, note)
                is UiState.Error -> {
                    Text("La prueba se detuvo: ${st.message}", color = MaterialTheme.colorScheme.error)
                    Button(onClick = { state.value = UiState.Idle(runner.interrupted()) }) { Text("Volver") }
                }
            }
        }
    }

    @Composable
    private fun Idle(interrupted: Interrupted?, pen: Boolean) {
        Text(
            "Mide el procesador, la memoria, el guardado, la tinta en pantalla, la IA instalada en cada motor (CPU, GPU) y " +
                "cómo baja el rendimiento con la temperatura. Todo queda en este equipo hasta que compartas el informe.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Antes de empezar: desenchufá el cargador (así se mide la batería), cerrá otras apps, dejá el equipo apoyado " +
                "sin funda si podés y no salgas de esta pantalla. La pantalla parpadea mientras se dibuja tinta de prueba.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (interrupted != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La prueba anterior quedó a medias", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Hay ${interrupted.done} partes guardadas" +
                            (interrupted.crashedTest?.let { ". La app se cerró en «$it»: se anota así en el informe y se sigue con la siguiente." } ?: "."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { start(interrupted.quick, resume = true) }) { Text("Seguir") }
                        TextButton(onClick = { runner.discardInterrupted(); state.value = UiState.Idle(null) }) { Text("Descartar") }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = pen, onCheckedChange = { withPen.value = it })
            Text("Incluir 20 segundos escribiendo con el S Pen (prueba completa)", style = MaterialTheme.typography.bodyMedium)
        }
        Button(onClick = { start(quick = false, resume = false) }, Modifier.fillMaxWidth()) {
            Text("Prueba completa (unos 25 a 40 minutos)")
        }
        OutlinedButton(onClick = { start(quick = true, resume = false) }, Modifier.fillMaxWidth()) {
            Text("Prueba rápida (unos 8 minutos)")
        }
        Text(
            "Para medir la IA, instalá antes los modelos en Ajustes › Modo IA › Modelos en la tableta. Cada modelo instalado se prueba en todos los motores que el equipo tiene.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    @Composable
    private fun Running(p: BenchProgress) {
        val fraction = if (p.total > 0) p.index.toFloat() / p.total else 0f
        Text("Parte ${minOf(p.index + 1, p.total.coerceAtLeast(1))} de ${p.total.coerceAtLeast(1)}: ${p.title}", style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        if (p.detail.isNotBlank()) Text(p.detail, style = MaterialTheme.typography.bodyMedium)
        Text(
            p.log.joinToString("\n"),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { skip.set(true) }) { Text("Saltar esta parte") }
            TextButton(onClick = { job?.cancel() }) { Text("Detener") }
        }
        Text(
            "Si la app se cierra sola, abrila otra vez y volvé acá: la prueba sigue desde donde quedó.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    @Composable
    private fun Done(st: UiState.Done, note: String?) {
        Text("Listo. Mandá los dos archivos (el .json y el .txt).", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { share(st.files) }) { Text("Compartir") }
            OutlinedButton(onClick = { saveToDownloads(st.files) }) { Text("Guardar en Descargas") }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = { state.value = UiState.Idle(runner.interrupted()) }) { Text("Correr otra vez") }
        Text(st.summary, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }

    companion object {
        fun intent(context: Context) = Intent(context, BenchmarkActivity::class.java)

        internal fun copyToDownloads(context: Context, file: File, mime: String) {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/Trazo")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("sin acceso a Descargas")
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("sin acceso a Descargas")
            } else {
                error("en Android 9 o anterior usá Compartir")
            }
        }
    }
}
