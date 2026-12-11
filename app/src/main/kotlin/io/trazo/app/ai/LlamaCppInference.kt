package io.trazo.app.ai

import kotlinx.coroutines.Dispatchers
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

/**
 * JNI-backed llama.cpp engine. It loads GGUF files directly and never shells out to a CLI/server.
 *
 * Native resources are held by one handle and all operations are serialized because llama contexts
 * are not safe for concurrent decode calls.
 */
class LlamaCppInference(
    private val acquireModelLease: (LocalModel) -> Closeable = { Closeable {} },
    /** Hilos de la CPU para cada respuesta; por defecto según el equipo y su temperatura ([PerfTuning]). */
    private val threads: () -> Int = { io.trazo.app.perf.PerfTuning.llamaThreads() },
    /** Flash attention: apagado salvo que la prueba de rendimiento muestre que conviene. */
    private val flashAttention: Boolean = false,
    /**
     * Núcleos para [threads] hilos: los más rápidos del equipo ([PerfTuning.llamaCpus]); null = los que
     * elija el sistema. Los hilos de la IA quedan en los núcleos grandes, que comparten la caché L3.
     */
    private val cpus: (Int) -> IntArray? = { n -> io.trazo.app.perf.PerfTuning.llamaCpus(n) },
    /** Hilos de cálculo persistentes (no se crean de nuevo en cada token). */
    private val persistentPool: Boolean = true,
    /** Un paso vacío al cargar, para que la primera respuesta no espere a leer los pesos del disco. */
    private val warmup: Boolean = true,
) : LocalInference {
    private val lock = ReentrantLock()
    private val nativeHandleLock = Any()
    @Volatile private var handle = nativeCreate(nativeLibraryDir)
    private var currentThreads = 0
    private var currentCpus: IntArray? = null
    private val closing = AtomicBoolean(false)
    private var loadedId: String? = null
    private var loadedPath: String? = null
    private var loadedProjector: String? = null
    private var modelLease: Closeable? = null

    override val supportsVision: Boolean = true

    init {
        check(handle != 0L) { "No se pudo inicializar llama.cpp." }
    }

    override suspend fun generate(
        model: LocalModel,
        system: String,
        prompt: String,
        imageBytes: ByteArray?,
        onPartial: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        lock.withLock {
            check(!closing.get() && handle != 0L) { "El motor llama.cpp ya se cerró." }
            if (imageBytes != null) {
                require(model.projectorFile?.isFile == true) {
                    "Este modelo GGUF no tiene un proyector de imagen mmproj; quite la imagen o instale el archivo mmproj correspondiente."
                }
            }
            ensureLoadedLocked(model)
            require(model.maxOutputTokens > 0) { "maxOutputTokens debe ser mayor que cero." }
            // Con el equipo caliente se usan menos hilos (ver PerfTuning); sin recargar el modelo.
            val wanted = threads()
            if (wanted > 0) applyThreadsLocked(wanted)
            synchronized(nativeHandleLock) {
                check(!closing.get() && handle != 0L) { "El motor llama.cpp ya se cerró." }
                nativeResetCancel(handle)
            }
            nativeGenerate(
                handle,
                system,
                prompt,
                imageBytes,
                model.maxOutputTokens.coerceIn(1, 8192),
                onPartial,
            )
        }
    }

    /** Hilos con que corre ahora el contexto cargado (0 = sin modelo). */
    val activeThreads: Int get() = currentThreads

    /** Núcleos donde corren ahora esos hilos (vacío = sin fijar). */
    val activeCpus: IntArray get() = currentCpus?.copyOf() ?: IntArray(0)

    /** Cambia hilos y núcleos sin recargar el modelo, solo si cambiaron. Se llama con [lock] tomado. */
    private fun applyThreadsLocked(n: Int) {
        val place = cpus(n)
        if (n == currentThreads && place.contentEquals(currentCpus)) return
        nativeSetThreads(handle, n, place)
        currentThreads = n
        currentCpus = place
    }

    /**
     * Para la prueba de rendimiento: carga [model] (si hace falta) y mide [nPrompt] tokens de lectura y
     * [nGen] de escritura con [threadCount] hilos. Devuelve [ms de lectura, ms de cada token escrito...].
     */
    fun benchmark(model: LocalModel, nPrompt: Int, nGen: Int, threadCount: Int): DoubleArray = lock.withLock {
        check(!closing.get() && handle != 0L) { "El motor llama.cpp ya se cerró." }
        ensureLoadedLocked(model)
        synchronized(nativeHandleLock) { nativeResetCancel(handle) }
        applyThreadsLocked(threadCount)
        nativeBenchmark(handle, nPrompt, nGen, threadCount)
    }

    /** Carga [model] y devuelve cuánto tardó, en ms (0 si ya estaba cargado). */
    fun preload(model: LocalModel): Double = lock.withLock {
        check(!closing.get() && handle != 0L) { "El motor llama.cpp ya se cerró." }
        val start = System.nanoTime()
        val loaded = ensureLoadedLocked(model)
        if (loaded) (System.nanoTime() - start) / 1e6 else 0.0
    }

    /** Devuelve true si tuvo que cargar. Se llama con [lock] tomado. */
    private fun ensureLoadedLocked(model: LocalModel): Boolean {
        require(model.modelFile.isFile) { "No se encuentra el modelo GGUF: ${model.modelFile.name}" }
        val modelPath = model.modelFile.absolutePath
        val projectorPath = model.projectorFile?.absolutePath.orEmpty()
        if (loadedId == model.id && loadedPath == modelPath && loadedProjector == projectorPath) return false
        nativeUnload(handle)
        modelLease?.close()
        modelLease = null
        loadedId = null
        loadedPath = null
        loadedProjector = null
        val lease = acquireModelLease(model)
        try {
            val n = threads()
            val place = cpus(n)
            val error = nativeLoad(
                handle, modelPath, projectorPath, model.maxContextTokens.coerceIn(512, 131072), n, flashAttention,
                place, persistentPool, warmup,
            )
            check(error.isNullOrBlank()) { error ?: "No se pudo cargar el modelo GGUF." }
            currentThreads = n
            currentCpus = place
            modelLease = lease
        } catch (failure: Throwable) {
            runCatching { nativeUnload(handle) }
            runCatching { lease.close() }
            throw failure
        }
        loadedId = model.id
        loadedPath = modelPath
        loadedProjector = projectorPath
        return true
    }

    override fun close() {
        if (!closing.compareAndSet(false, true)) return
        synchronized(nativeHandleLock) {
            if (handle == 0L) return
            nativeCancel(handle)
        }
        // JNI generation can take minutes. Never make a caller (often the UI thread) wait for it.
        Thread({
            lock.withLock {
                synchronized(nativeHandleLock) {
                    if (handle != 0L) {
                        nativeDestroy(handle)
                        handle = 0L
                        modelLease?.close()
                        modelLease = null
                        loadedId = null
                        loadedPath = null
                        loadedProjector = null
                    }
                }
            }
        }, "trazo-llama-close").apply {
            isDaemon = true
            start()
        }
    }

    override fun cancel() {
        synchronized(nativeHandleLock) {
            if (handle != 0L) nativeCancel(handle)
        }
    }

    private external fun nativeCreate(nativeLibDir: String?): Long
    private external fun nativeLoad(
        handle: Long,
        modelPath: String,
        projectorPath: String,
        contextTokens: Int,
        threads: Int,
        flashAttention: Boolean,
        cpus: IntArray?,
        persistentPool: Boolean,
        warmup: Boolean,
    ): String?
    private external fun nativeSetThreads(handle: Long, threads: Int, cpus: IntArray?)
    private external fun nativeBenchmark(handle: Long, nPrompt: Int, nGen: Int, threads: Int): DoubleArray
    private external fun nativeUnload(handle: Long)
    private external fun nativeGenerate(
        handle: Long,
        system: String,
        prompt: String,
        imageBytes: ByteArray?,
        maxTokens: Int,
        onPartial: (String) -> Unit,
    ): String
    private external fun nativeDestroy(handle: Long)
    private external fun nativeResetCancel(handle: Long)
    private external fun nativeCancel(handle: Long)

    companion object {
        /**
         * Carpeta de las bibliotecas nativas de la app: ahí están las variantes del backend de CPU de ggml, y se
         * carga la mejor para el procesador.
         */
        private val nativeLibraryDir: String? get() = io.trazo.app.perf.PerfTuning.nativeLibraryDir

        init {
            System.loadLibrary("trazo_llama")
        }

        /** JSON con los backends cargados y las instrucciones de CPU que usa ggml (dotprod, i8mm, SVE...). */
        fun backendInfo(): String = nativeBackendInfo(nativeLibraryDir)

        @JvmStatic private external fun nativeBackendInfo(nativeLibDir: String?): String
    }
}
