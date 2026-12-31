package io.trazo.app.perf

import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

/** Familia de chip con un ajuste propio. Los dos equipos de referencia de Trazo son los primeros. */
enum class SocFamily(val label: String) {
    /** Galaxy S24 Ultra: 1×Cortex-X4, 5×A720, 2×A520; GPU Adreno 750; NPU Hexagon (QNN). */
    SNAPDRAGON_8_GEN_3("Snapdragon 8 Gen 3 (SM8650)"),
    /** Galaxy Tab S11: solo núcleos grandes (X925, X4, A720); GPU Mali-G925; NPU de MediaTek (NeuroPilot). */
    DIMENSITY_9400("Dimensity 9400 / 9400+ (MT6991)"),
    OTHER_SNAPDRAGON("Snapdragon"),
    OTHER_MEDIATEK("MediaTek"),
    OTHER("Otro");

    val npuRuntime: String
        get() = when (this) {
            SNAPDRAGON_8_GEN_3, OTHER_SNAPDRAGON -> "Qualcomm QNN (Hexagon)"
            DIMENSITY_9400, OTHER_MEDIATEK -> "MediaTek NeuroPilot"
            OTHER -> "ninguno conocido"
        }

    /** GPU que los motores de IA ya probaron como camino común (LiteRT y MediaPipe por OpenCL). */
    val knownGoodGpu: Boolean get() = this == SNAPDRAGON_8_GEN_3 || this == DIMENSITY_9400

    companion object {
        /** Desde `Build.SOC_MODEL` (Android 12+), `Build.HARDWARE` y `Build.BOARD`. */
        fun detect(socModel: String, hardware: String, board: String): SocFamily {
            val all = listOf(socModel, hardware, board).joinToString(" ").uppercase()
            return when {
                "SM8650" in all || "PINEAPPLE" in all -> SNAPDRAGON_8_GEN_3
                "MT6991" in all -> DIMENSITY_9400
                Regex("\\bSM\\d{4}").containsMatchIn(all) || "QCOM" in all -> OTHER_SNAPDRAGON
                Regex("\\bMT\\d{4}").containsMatchIn(all) -> OTHER_MEDIATEK
                else -> OTHER
            }
        }
    }
}

/** Un grupo de núcleos con la misma frecuencia máxima (un «clúster»). */
data class CpuCluster(val cores: List<Int>, val maxKhz: Long, val capacity: Int?) {
    val size: Int get() = cores.size
}

/**
 * El equipo, tal como lo ve Trazo: chip, núcleos y cuántos hilos conviene usar para la IA en la CPU.
 * Se lee una vez ([current]); lo que cambia con el uso (temperatura) se consulta aparte ([PerfTuning]).
 */
data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val device: String,
    val socManufacturer: String,
    val socModel: String,
    val hardware: String,
    val board: String,
    val sdk: Int,
    val release: String,
    val abis: List<String>,
    val clusters: List<CpuCluster>,
    val family: SocFamily,
) {
    val cores: Int get() = clusters.sumOf { it.size }.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors()

    /** Núcleos chicos (de bajo consumo): los del clúster más lento si rinden claramente menos que el más rápido. */
    val littleCores: Int get() = littleCluster()?.size ?: 0

    private fun littleCluster(): CpuCluster? {
        if (clusters.size < 2) return null
        val slowest = clusters.minByOrNull { it.capacity ?: it.maxKhz.toInt() } ?: return null
        val maxCapacity = clusters.mapNotNull { it.capacity }.maxOrNull()
        val isLittle = if (slowest.capacity != null && maxCapacity != null && maxCapacity > 0) {
            slowest.capacity < maxCapacity * LITTLE_CAPACITY_RATIO
        } else {
            val maxKhz = clusters.maxOf { it.maxKhz }
            maxKhz > 0 && slowest.maxKhz < maxKhz * LITTLE_FREQ_RATIO
        }
        return slowest.takeIf { isLittle }
    }

    /**
     * Hilos para llama.cpp sin calor: los núcleos grandes y medianos, nunca los chicos (frenan a los demás:
     * cada paso espera al hilo más lento).
     * - S24 Ultra: 6 (X4 + 5×A720; los 2×A520 quedan libres para la interfaz).
     * - Tab S11: 8 (todos sus núcleos son grandes).
     */
    fun recommendedLlamaThreads(): Int {
        val byFamily = when (family) {
            SocFamily.SNAPDRAGON_8_GEN_3 -> 6
            SocFamily.DIMENSITY_9400 -> 8
            else -> null
        }
        val generic = (cores - littleCores).coerceAtLeast(2)
        return (byFamily ?: generic).coerceIn(1, MAX_THREADS).coerceAtMost(cores.coerceAtLeast(1))
    }

    /**
     * Núcleos donde conviene poner [threads] hilos de cálculo pesado: los más rápidos primero y nunca los
     * chicos mientras alcancen los demás. Así los hilos de la IA comparten la caché L3 de los núcleos grandes
     * y no esperan a un núcleo lento. null si no se conocen los núcleos (entonces no se fija nada).
     * - S24 Ultra, 6 hilos: X4 + 5×A720 (los 2×A520 quedan para la interfaz).
     * - Tab S11, 4 hilos (con calor): X925 + 3×X4.
     */
    fun cpusForThreads(threads: Int): IntArray? {
        if (clusters.isEmpty() || threads <= 0) return null
        val little = littleCluster()
        val ordered = clusters.sortedByDescending { it.capacity ?: (it.maxKhz / 1000).toInt() }
        val big = ordered.filter { it !== little }.flatMap { it.cores }
        val all = big + (little?.cores ?: emptyList())
        val chosen = if (threads <= big.size) big.take(threads) else all.take(threads)
        return chosen.sorted().toIntArray()
    }

    /** Núcleos de bajo consumo (vacío si no hay): donde conviene el trabajo de fondo que no apura. */
    fun littleCpus(): IntArray = littleCluster()?.cores?.sorted()?.toIntArray() ?: IntArray(0)

    companion object {
        private const val LITTLE_CAPACITY_RATIO = 0.5f
        private const val LITTLE_FREQ_RATIO = 0.75f
        const val MAX_THREADS = 8

        @Volatile private var cached: DeviceProfile? = null

        fun current(): DeviceProfile = cached ?: read().also { cached = it }

        fun read(cpuRoot: File = File("/sys/devices/system/cpu")): DeviceProfile {
            val socManufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.orEmpty() else ""
            val socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.orEmpty() else ""
            val hardware = Build.HARDWARE.orEmpty()
            val board = Build.BOARD.orEmpty()
            return DeviceProfile(
                manufacturer = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                device = Build.DEVICE.orEmpty(),
                socManufacturer = socManufacturer,
                socModel = socModel,
                hardware = hardware,
                board = board,
                sdk = Build.VERSION.SDK_INT,
                release = Build.VERSION.RELEASE.orEmpty(),
                abis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
                clusters = readClusters(cpuRoot),
                family = SocFamily.detect(socModel, hardware, board),
            )
        }

        /** Agrupa los núcleos por frecuencia máxima, del más rápido al más lento. Vacío si no se puede leer. */
        fun readClusters(cpuRoot: File): List<CpuCluster> {
            val cores = cpuRoot.listFiles { f -> f.name.matches(Regex("cpu\\d+")) }.orEmpty()
                .mapNotNull { dir ->
                    val id = dir.name.removePrefix("cpu").toIntOrNull() ?: return@mapNotNull null
                    val khz = readLong(File(dir, "cpufreq/cpuinfo_max_freq")) ?: return@mapNotNull null
                    Triple(id, khz, readLong(File(dir, "cpu_capacity"))?.toInt())
                }
            return clustersOf(cores)
        }

        /** (núcleo, kHz máximos, capacidad) → clústeres por frecuencia, de mayor a menor. */
        fun clustersOf(cores: List<Triple<Int, Long, Int?>>): List<CpuCluster> =
            cores.groupBy { it.second }
                .map { (khz, list) -> CpuCluster(list.map { it.first }.sorted(), khz, list.mapNotNull { it.third }.maxOrNull()) }
                .sortedByDescending { it.maxKhz }

        private fun readLong(f: File): Long? = runCatching { f.readText().trim().toLong() }.getOrNull()
    }
}

/**
 * Ajustes que dependen del momento: cuántos hilos usar según el calor. Los consulta el motor de IA antes de
 * cada respuesta. [appContext] lo pone la app al arrancar.
 */
object PerfTuning {
    @Volatile var appContext: Context? = null

    /** `applicationInfo.nativeLibraryDir`: ahí están las variantes de CPU de llama.cpp y las bibliotecas del NPU. */
    @Volatile var nativeLibraryDir: String? = null

    /** La app la llama al arrancar (no carga nada nativo: solo guarda dónde están las cosas). */
    fun init(context: Context) {
        appContext = context.applicationContext
        nativeLibraryDir = context.applicationInfo?.nativeLibraryDir
    }

    /** Estado térmico de Android (0 = normal … 6 = apagado); -1 si no se sabe. */
    fun thermalStatus(): Int {
        val pm = appContext?.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return -1
        return if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else -1
    }

    /** Margen térmico previsto a [seconds] (1,0 = al límite); NaN si el equipo no lo informa. */
    fun thermalHeadroom(seconds: Int = 10): Float {
        val pm = appContext?.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return Float.NaN
        return if (Build.VERSION.SDK_INT >= 30) runCatching { pm.getThermalHeadroom(seconds) }.getOrDefault(Float.NaN) else Float.NaN
    }

    /** Hilos de llama.cpp ahora: los recomendados, menos si el equipo está caliente. */
    fun llamaThreads(): Int = threadsFor(DeviceProfile.current().recommendedLlamaThreads(), thermalStatus(), thermalHeadroom())

    /**
     * Núcleos para los hilos de la IA en la CPU ahora (los más rápidos, según [llamaThreads]); null si no se
     * conocen o si [placeThreads] está apagado.
     */
    fun llamaCpus(threads: Int = llamaThreads()): IntArray? = if (placeThreads) DeviceProfile.current().cpusForThreads(threads) else null

    /** Ubicar los hilos de cálculo en los núcleos grandes. La prueba de rendimiento lo compara apagado. */
    @Volatile var placeThreads: Boolean = true

    /** Pura, para probarla: baja los hilos con el calor (menos hilos = menos consumo, el equipo no se frena tanto). */
    fun threadsFor(recommended: Int, thermalStatus: Int, headroom: Float): Int {
        var n = recommended
        if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) n = n / 2
        else if (thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE || (!headroom.isNaN() && headroom >= 0.95f)) n -= 2
        return n.coerceAtLeast(2).coerceAtMost(recommended.coerceAtLeast(2))
    }
}
