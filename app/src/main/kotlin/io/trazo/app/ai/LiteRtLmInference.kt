package io.trazo.app.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend as LiteRtBackend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import io.trazo.app.perf.BackendGuard
import io.trazo.app.perf.DeviceProfile
import io.trazo.app.perf.PerfTuning
import io.trazo.app.perf.SocFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Modelos `.litertlm` con LiteRT-LM, el motor de Google que puede usar el NPU además de la GPU y la CPU.
 *
 * Orden: NPU → GPU → CPU. El NPU solo se intenta si el modelo fue compilado para este chip y las bibliotecas del
 * fabricante (Qualcomm QNN en el S24 Ultra, MediaTek NeuroPilot en la Tab S11) están en la carpeta de
 * bibliotecas de la app; si no, falla al iniciar y se pasa a la GPU. Un backend que cerró la app de golpe queda
 * marcado en [BackendGuard] y no se vuelve a intentar. [forcedBackend] lo usa la prueba de rendimiento.
 */
class LiteRtLmInference(
    context: Context,
    private val forcedBackend: Backend? = null,
    private val acquireModelLease: (LocalModel) -> Closeable = { Closeable {} },
) : LocalInference {
    enum class Backend { NPU, GPU, CPU }

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val lock = Any()
    private var engine: Engine? = null
    private var loadedPath: String? = null
    private var loadedBackend: Backend? = null
    private var lease: Closeable? = null
    @Volatile private var activeJob: Job? = null

    override val supportsVision: Boolean = false

    val activeBackend: Backend? get() = synchronized(lock) { loadedBackend }

    @Volatile var lastLoadNote: String = ""
        private set

    @Volatile var lastLoadMs: Double = Double.NaN
        private set

    suspend fun preload(model: LocalModel) {
        mutex.withLock { withContext(Dispatchers.IO) { ensureLoaded(model) } }
    }

    override suspend fun generate(
        model: LocalModel,
        system: String,
        prompt: String,
        imageBytes: ByteArray?,
        onPartial: (String) -> Unit,
    ): String {
        if (imageBytes != null) {
            throw IllegalArgumentException("Este modelo LiteRT-LM está configurado solo para texto; no se envió la imagen.")
        }
        require(model.modelFile.isFile && model.modelFile.extension.equals("litertlm", ignoreCase = true)) {
            "LiteRT-LM necesita un modelo local .litertlm válido."
        }
        // Las instrucciones van como instrucción de sistema de la conversación (la plantilla del modelo las ubica).
        val config = ConversationConfig(systemInstruction = system.trim().takeIf { it.isNotEmpty() }?.let { Contents.of(it) })
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val loaded = ensureLoaded(model)
                val backend = activeBackend
                val guard = BackendGuard.get(appContext)
                val key = guardKey(backend)
                val watching = backend != Backend.CPU && guard.begin(key, "LiteRT-LM $backend ${model.modelFile.name}")
                var ok = false
                activeJob = currentCoroutineContext()[Job]
                try {
                    val out = StringBuilder()
                    loaded.createConversation(config).use { conversation ->
                        conversation.sendMessageAsync(prompt.trim(), maxOutputToken = model.maxOutputTokens).collect { message ->
                            val piece = message.toString()
                            out.append(piece)
                            onPartial(piece)
                            if (out.length > model.maxOutputTokens * MAX_CHARS_PER_TOKEN) {
                                throw IllegalStateException("La respuesta superó el límite de salida.")
                            }
                        }
                    }
                    ok = true
                    out.toString()
                } finally {
                    activeJob = null
                    guard.end(key, watching, ok)
                }
            }
        }
    }

    private fun order(): List<Backend> {
        forcedBackend?.let { return listOf(it) }
        val guard = BackendGuard.get(appContext)
        val family = DeviceProfile.current().family
        val npuPossible = family != SocFamily.OTHER && npuLibrariesPresent()
        return buildList {
            if (npuPossible && !guard.isBroken(guardKey(Backend.NPU))) add(Backend.NPU)
            if (!guard.isBroken(guardKey(Backend.GPU))) add(Backend.GPU)
            add(Backend.CPU)
        }
    }

    private fun ensureLoaded(model: LocalModel): Engine {
        val canonical = model.modelFile.canonicalPath
        synchronized(lock) {
            engine?.takeIf { loadedPath == canonical }?.let { return it }
            releaseLocked()
            val newLease = acquireModelLease(model)
            val notes = mutableListOf<String>()
            var lastFailure: Throwable? = null
            val started = System.nanoTime()
            for (backend in order()) {
                val created = try {
                    BackendGuard.get(appContext).attempt(guardKey(backend), "LiteRT-LM init $backend ${model.modelFile.name}") {
                        val config = EngineConfig(
                            modelPath = canonical,
                            backend = toLiteRt(backend),
                            cacheDir = File(appContext.cacheDir, "litertlm").apply { mkdirs() }.absolutePath,
                        )
                        Engine(config).also { candidate ->
                            try {
                                candidate.initialize()
                            } catch (failure: Throwable) {
                                runCatching { candidate.close() }
                                throw failure
                            }
                        }
                    }
                } catch (failure: Throwable) {
                    lastFailure = failure
                    notes += "$backend falló: ${failure.message ?: failure.javaClass.simpleName}"
                    continue
                }
                engine = created
                loadedPath = canonical
                loadedBackend = backend
                lease = newLease
                lastLoadMs = (System.nanoTime() - started) / 1e6
                lastLoadNote = (notes + "corre en $backend").joinToString("; ")
                return created
            }
            runCatching { newLease.close() }
            lastLoadNote = notes.joinToString("; ")
            throw IllegalStateException("No se pudo cargar el modelo LiteRT-LM en este equipo.", lastFailure)
        }
    }

    private fun toLiteRt(backend: Backend): LiteRtBackend = when (backend) {
        Backend.NPU -> LiteRtBackend.NPU(nativeLibraryDir = appContext.applicationInfo.nativeLibraryDir)
        Backend.GPU -> LiteRtBackend.GPU()
        // En CPU, los mismos hilos que llama.cpp: los núcleos grandes, menos si el equipo está caliente.
        Backend.CPU -> LiteRtBackend.CPU(threadCount = PerfTuning.llamaThreads())
    }

    private fun releaseLocked() {
        runCatching { engine?.close() }
        engine = null
        loadedPath = null
        loadedBackend = null
        runCatching { lease?.close() }
        lease = null
    }

    override fun cancel() {
        activeJob?.cancel()
    }

    override fun close() {
        cancel()
        synchronized(lock) { releaseLocked() }
    }

    /** ¿Están las bibliotecas del NPU de este chip en la app? Sin ellas el NPU no puede arrancar. */
    fun npuLibrariesPresent(): Boolean = npuLibraries(appContext.applicationInfo.nativeLibraryDir).isNotEmpty()

    companion object {
        private const val MAX_CHARS_PER_TOKEN = 16

        private fun guardKey(backend: Backend?): String = "litertlm-" + (backend?.name?.lowercase() ?: "none")

        /**
         * Bibliotecas del fabricante para el NPU que hay en [dir]: QNN (`libQnnHtp*.so`) o NeuroPilot
         * (`libneuron*`, `libapuwareutils*`, `libLiteRtDispatch_Mediatek*`).
         */
        fun npuLibraries(dir: String?): List<String> {
            val names = dir?.let { File(it).list() }.orEmpty()
            return names.filter { name ->
                name.startsWith("libQnnHtp") || name.startsWith("libQnnSystem") ||
                    name.startsWith("libneuron") || name.startsWith("libapuware") ||
                    name.startsWith("libLiteRtDispatch")
            }.sorted()
        }
    }
}
