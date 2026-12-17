package io.trazo.app.bench

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

/**
 * Mira el equipo cada [periodMs] mientras corre la prueba: temperatura y estado térmico, batería (corriente,
 * voltaje, temperatura), frecuencia de cada núcleo, GPU (si el sistema deja leerla) y memoria. Cada muestra lleva
 * la prueba que estaba corriendo, así el informe muestra cómo se calienta y frena el equipo con cada parte.
 */
class SystemSampler(private val context: Context, private val periodMs: Long = 500L) {
    private val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val t0 = SystemClock.elapsedRealtime()
    private val cpuFreqFiles: List<File> = (0 until 16).map { File("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }
        .filter { it.canRead() }
    private val thermalZones: List<Pair<String, File>> = readThermalZones()
    private val gpuFiles: List<Pair<String, File>> = GPU_CANDIDATES.map { (k, p) -> k to File(p) }.filter { it.second.canRead() }

    @Volatile var currentTest: String = ""
    private val lock = Any()
    private val rows = ArrayList<Map<String, Any?>>()
    @Volatile private var thread: Thread? = null
    private var memTick = 0

    val sampleCount: Int get() = synchronized(lock) { rows.size }

    /** Qué fuentes se pudieron leer en este equipo (para el informe). */
    fun sources(): Map<String, Any?> = linkedMapOf(
        "cpu_freq_files" to cpuFreqFiles.size,
        "thermal_zones" to thermalZones.map { it.first },
        "gpu_files" to gpuFiles.map { it.first },
        "thermal_headroom" to (Build.VERSION.SDK_INT >= 30),
    )

    fun start() {
        if (thread != null) return
        thread = Thread({
            while (!Thread.currentThread().isInterrupted) {
                runCatching { sample() }
                try { Thread.sleep(periodMs) } catch (_: InterruptedException) { break }
            }
        }, "trazo-bench-sampler").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    fun stop() {
        thread?.interrupt()
        thread = null
    }

    /** Las muestras tomadas desde [fromIndex] (para guardarlas por partes). */
    fun drain(fromIndex: Int): List<Map<String, Any?>> = synchronized(lock) { rows.subList(fromIndex.coerceAtMost(rows.size), rows.size).toList() }

    /** Una muestra ahora mismo (también la usan las pruebas para anotar el estado al empezar y al terminar). */
    fun snapshot(): Map<String, Any?> {
        val row = linkedMapOf<String, Any?>()
        row["t_ms"] = SystemClock.elapsedRealtime() - t0
        row["test"] = currentTest
        row["thermal_status"] = if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else null
        row["thermal_headroom_10s"] = if (Build.VERSION.SDK_INT >= 30) runCatching { pm.getThermalHeadroom(10).toDouble() }.getOrNull() else null
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        row["battery_current_ua"] = runCatching { bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrNull()
            ?.takeIf { it != Long.MIN_VALUE && it != 0L }
        row["battery_level"] = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        row["battery_voltage_mv"] = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        row["battery_temp_c"] = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.let { it / 10.0 }
        row["plugged"] = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        row["cpu_khz"] = LongArray(cpuFreqFiles.size) { readLong(cpuFreqFiles[it]) ?: -1L }
        if (thermalZones.isNotEmpty()) {
            row["zones_c"] = thermalZones.associate { (name, f) -> name to (readLong(f)?.let { if (it > 1000) it / 1000.0 else it.toDouble() }) }
        }
        if (gpuFiles.isNotEmpty()) row["gpu"] = gpuFiles.associate { (name, f) -> name to readText(f) }
        val rt = Runtime.getRuntime()
        row["java_heap_mb"] = (rt.totalMemory() - rt.freeMemory()) / MB
        row["native_heap_mb"] = Debug.getNativeHeapAllocatedSize() / MB
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        row["avail_mem_mb"] = mi.availMem / MB
        row["low_memory"] = mi.lowMemory
        return row
    }

    private fun sample() {
        val row = snapshot().toMutableMap()
        // La memoria total del proceso (PSS) es cara de leer: cada 10 muestras.
        if (memTick++ % 10 == 0) {
            val info = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            row["pss_mb"] = info.totalPss / 1024.0
        }
        synchronized(lock) { rows += row }
    }

    private fun readThermalZones(): List<Pair<String, File>> {
        val root = File("/sys/class/thermal")
        val zones = root.listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty().sortedBy { it.name.removePrefix("thermal_zone").toIntOrNull() ?: 0 }
        val out = ArrayList<Pair<String, File>>()
        val seen = HashMap<String, Int>()
        for (z in zones) {
            val temp = File(z, "temp")
            if (!temp.canRead() || readLong(temp) == null) continue
            val type = readText(File(z, "type"))?.trim().orEmpty().ifBlank { z.name }
            // Solo las útiles: CPU, GPU, NPU, batería, piel del equipo; como mucho 40.
            if (!INTERESTING.any { type.contains(it, ignoreCase = true) }) continue
            val n = (seen[type] ?: 0) + 1
            seen[type] = n
            out += (if (n > 1) "$type#$n" else type) to temp
            if (out.size >= 40) break
        }
        return out
    }

    companion object {
        private const val MB = 1024.0 * 1024.0
        private val INTERESTING = listOf("cpu", "gpu", "npu", "nsp", "apu", "mdla", "vpu", "skin", "batt", "soc", "ddr", "modem", "pa", "board", "tsens")
        private val GPU_CANDIDATES = listOf(
            "adreno_gpuclk_hz" to "/sys/class/kgsl/kgsl-3d0/gpuclk",
            "adreno_busy_pct" to "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "adreno_temp" to "/sys/class/kgsl/kgsl-3d0/temp",
            "mali_cur_freq" to "/sys/class/misc/mali0/device/cur_freq",
            "mali_utilization" to "/sys/class/misc/mali0/device/utilization",
            "mtk_gpufreq" to "/proc/gpufreqv2/gpufreq_status",
            "mtk_gpu_loading" to "/sys/kernel/ged/hal/gpu_utilization",
            "devfreq_gpu_cur" to "/sys/class/devfreq/13000000.mali/cur_freq",
        )

        fun readLong(f: File): Long? = runCatching { f.readText().trim().toLong() }.getOrNull()
        fun readText(f: File): String? = runCatching { f.readText().trim().take(200) }.getOrNull()
    }
}
