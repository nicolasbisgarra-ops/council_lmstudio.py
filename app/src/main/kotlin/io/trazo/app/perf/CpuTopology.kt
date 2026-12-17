package io.trazo.app.perf

import java.io.File

/** Una caché del procesador tal como la informa el kernel. [sharedCpus] son los núcleos que la comparten. */
data class CacheInfo(
    val level: Int,
    val type: String,
    val sizeBytes: Long,
    val lineBytes: Int?,
    val sharedCpus: List<Int>,
) {
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "level" to level, "type" to type, "kb" to sizeBytes / 1024, "line_bytes" to lineBytes, "shared_cpus" to sharedCpus,
    )
}

/** Datos de un núcleo: su modelo (por el número de pieza de ARM) y su frecuencia máxima. */
data class CoreInfo(val cpu: Int, val partHex: String?, val name: String?, val maxKhz: Long?)

/**
 * Lo que se puede saber de la arquitectura en el equipo mismo: modelo de cada núcleo y cachés. Lo que el
 * kernel no informe se completa con la tabla de referencia de [ChipReference], y el informe dice de dónde
 * salió cada dato. La prueba de rendimiento mide las cachés de verdad (latencia por tamaño).
 */
data class CpuTopology(val cores: List<CoreInfo>, val caches: List<CacheInfo>) {
    /** Cachés distintas (una por grupo de núcleos que la comparten), de L1 a la última. */
    val uniqueCaches: List<CacheInfo>
        get() = caches.distinctBy { Triple(it.level, it.type, it.sharedCpus) }.sortedWith(compareBy({ it.level }, { it.type }, { it.sharedCpus.firstOrNull() ?: 0 }))

    /** Caché de último nivel compartida por todos (L3 del clúster DSU), en bytes; null si el kernel no la informa. */
    val lastLevelBytes: Long?
        get() = caches.filter { it.type != "Instruction" }.maxByOrNull { it.level }?.sizeBytes

    companion object {
        fun read(cpuRoot: File = File("/sys/devices/system/cpu"), cpuinfo: File = File("/proc/cpuinfo")): CpuTopology {
            val parts = runCatching { parseCpuinfoParts(cpuinfo.readText()) }.getOrDefault(emptyMap())
            val dirs = cpuRoot.listFiles { f -> f.name.matches(Regex("cpu\\d+")) }.orEmpty().sortedBy { it.name.removePrefix("cpu").toInt() }
            val cores = dirs.map { dir ->
                val id = dir.name.removePrefix("cpu").toInt()
                val part = parts[id]
                CoreInfo(id, part, part?.let { ARM_PARTS[it.lowercase()] }, readText(File(dir, "cpufreq/cpuinfo_max_freq"))?.toLongOrNull())
            }
            val caches = dirs.flatMap { dir ->
                File(dir, "cache").listFiles { f -> f.name.startsWith("index") }.orEmpty().mapNotNull { idx ->
                    val level = readText(File(idx, "level"))?.toIntOrNull() ?: return@mapNotNull null
                    val size = parseSize(readText(File(idx, "size"))) ?: return@mapNotNull null
                    CacheInfo(
                        level = level,
                        type = readText(File(idx, "type")) ?: "Unified",
                        sizeBytes = size,
                        lineBytes = readText(File(idx, "coherency_line_size"))?.toIntOrNull(),
                        sharedCpus = parseCpuList(readText(File(idx, "shared_cpu_list")) ?: dir.name.removePrefix("cpu")),
                    )
                }
            }
            return CpuTopology(cores, caches)
        }

        /** "64K", "2048K", "12M", "1G" o bytes sueltos → bytes. */
        fun parseSize(text: String?): Long? {
            val t = text?.trim()?.uppercase() ?: return null
            val m = Regex("^(\\d+)\\s*([KMG]?)B?$").find(t) ?: return null
            val n = m.groupValues[1].toLong()
            return when (m.groupValues[2]) { "K" -> n * 1024; "M" -> n * 1024 * 1024; "G" -> n * 1024 * 1024 * 1024; else -> n }
        }

        /** "0-3,6,8-9" → [0,1,2,3,6,8,9]. */
        fun parseCpuList(text: String): List<Int> = text.trim().split(',').filter { it.isNotBlank() }.flatMap { part ->
            val bounds = part.trim().split('-').mapNotNull { it.trim().toIntOrNull() }
            when (bounds.size) { 1 -> listOf(bounds[0]); 2 -> (bounds[0]..bounds[1]).toList(); else -> emptyList() }
        }.distinct().sorted()

        /** De /proc/cpuinfo: núcleo → número de pieza ("0xd82"). */
        fun parseCpuinfoParts(text: String): Map<Int, String> {
            val out = linkedMapOf<Int, String>()
            var cpu: Int? = null
            text.lineSequence().forEach { line ->
                val key = line.substringBefore(':').trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                when (key) {
                    "processor" -> cpu = value.toIntOrNull()
                    "cpu part" -> cpu?.let { out[it] = value.lowercase() }
                }
            }
            return out
        }

        /** Números de pieza de ARM de los núcleos de los dos equipos de referencia (y vecinos). */
        val ARM_PARTS = mapOf(
            "0xd05" to "Cortex-A55", "0xd46" to "Cortex-A510", "0xd80" to "Cortex-A520", "0xd8a" to "Cortex-A520AE",
            "0xd41" to "Cortex-A78", "0xd44" to "Cortex-X1", "0xd47" to "Cortex-A710", "0xd48" to "Cortex-X2",
            "0xd4d" to "Cortex-A715", "0xd4e" to "Cortex-X3", "0xd81" to "Cortex-A720", "0xd82" to "Cortex-X4",
            "0xd87" to "Cortex-A725", "0xd85" to "Cortex-X925",
        )

        private fun readText(f: File): String? = runCatching { f.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * Datos públicos de los dos chips de referencia, para el informe y para cuando el kernel no informa las
 * cachés. Lo medido en el equipo manda sobre esta tabla.
 */
object ChipReference {
    data class Chip(
        val cores: String,
        val l2PerCore: String,
        val l3Kb: Int,
        val slcKb: Int?,
        val ram: String,
        val gpu: String,
        val npu: String,
        val notes: String,
    )

    fun of(family: SocFamily): Chip? = when (family) {
        // MediaTek (página del Dimensity 9400+), Notebookcheck.
        SocFamily.DIMENSITY_9400 -> Chip(
            cores = "1×Cortex-X925 3,73 GHz + 3×Cortex-X4 3,3 GHz + 4×Cortex-A720 2,4 GHz",
            l2PerCore = "X925 2 MB, X4 1 MB, A720 512 KB",
            l3Kb = 12 * 1024,
            slcKb = 10 * 1024,
            ram = "LPDDR5X hasta 10.667 Mbps",
            gpu = "Immortalis-G925 MC12",
            npu = "MediaTek NPU 890",
            notes = "Sin núcleos chicos: todos sirven para cálculo pesado.",
        )
        // Qualcomm, Android Authority, Notebookcheck (las fuentes no coinciden en la L3: 8 o 12 MB; se mide).
        SocFamily.SNAPDRAGON_8_GEN_3 -> Chip(
            cores = "1×Cortex-X4 3,39 GHz + 3×Cortex-A720 3,1 GHz + 2×Cortex-A720 2,9 GHz + 2×Cortex-A520 2,2 GHz",
            l2PerCore = "X4 hasta 2 MB, A720 512 KB, A520 sin dato público claro (lo mide la prueba)",
            l3Kb = 12 * 1024,
            slcKb = null,
            ram = "LPDDR5X 4800 MHz (76,8 GB/s teóricos)",
            gpu = "Adreno 750",
            npu = "Hexagon (QNN, HTP v75)",
            notes = "Los 2×A520 son de bajo consumo: frenan a los hilos grandes en la IA y quedan para la interfaz.",
        )
        else -> null
    }
}
