package io.trazo.app.bench

import java.util.Locale

/** Resumen del equipo durante una prueba, a partir de las muestras del [SystemSampler]. */
object SystemSummary {
    fun of(rows: List<Map<String, Any?>>): Map<String, Any?> {
        if (rows.isEmpty()) return emptyMap()
        fun nums(key: String) = rows.mapNotNull { (it[key] as? Number)?.toDouble() }
        val out = linkedMapOf<String, Any?>()
        out["samples"] = rows.size
        nums("thermal_status").let { if (it.isNotEmpty()) { out["thermal_status_start"] = it.first(); out["thermal_status_max"] = it.max(); out["thermal_status_end"] = it.last() } }
        nums("thermal_headroom_10s").let { if (it.isNotEmpty()) { out["headroom_start"] = it.first(); out["headroom_max"] = it.max(); out["headroom_end"] = it.last() } }
        nums("battery_temp_c").let { if (it.isNotEmpty()) { out["battery_temp_start_c"] = it.first(); out["battery_temp_max_c"] = it.max(); out["battery_temp_end_c"] = it.last() } }
        val plugged = rows.any { ((it["plugged"] as? Number)?.toInt() ?: 0) != 0 }
        out["plugged"] = plugged
        // La corriente: negativa al descargar en la mayoría de los Samsung (en µA). Potencia = V × I.
        val power = rows.mapNotNull { row ->
            val ua = (row["battery_current_ua"] as? Number)?.toDouble() ?: return@mapNotNull null
            val mv = (row["battery_voltage_mv"] as? Number)?.toDouble()?.takeIf { it > 0 } ?: return@mapNotNull null
            kotlin.math.abs(ua) / 1000.0 * mv / 1000.0 // mW
        }
        if (power.isNotEmpty()) {
            out["power_mw"] = Stats.of(power.toDoubleArray())
            if (plugged) out["power_note"] = "enchufado: la corriente no refleja el consumo"
        }
        nums("battery_level").let { if (it.size >= 2) out["battery_level_drop"] = it.first() - it.last() }
        // Frecuencia del núcleo más rápido y promedio de todos.
        val freqs = rows.mapNotNull { it["cpu_khz"] as? LongArray }.filter { it.isNotEmpty() }
        if (freqs.isNotEmpty()) {
            out["cpu_max_core_mhz"] = Stats.of(freqs.map { f -> f.max() / 1000.0 }.toDoubleArray())
            out["cpu_avg_mhz"] = Stats.of(freqs.map { f -> f.filter { it > 0 }.average() / 1000.0 }.toDoubleArray())
        }
        // Zonas térmicas: la máxima de cada una.
        val zoneMax = linkedMapOf<String, Double>()
        rows.forEach { row ->
            (row["zones_c"] as? Map<*, *>)?.forEach { (k, v) ->
                val t = (v as? Number)?.toDouble() ?: return@forEach
                val name = k.toString()
                if (t > (zoneMax[name] ?: Double.NEGATIVE_INFINITY)) zoneMax[name] = t
            }
        }
        if (zoneMax.isNotEmpty()) out["zones_max_c"] = zoneMax.entries.sortedByDescending { it.value }.take(12).associate { it.key to it.value }
        nums("pss_mb").let { if (it.isNotEmpty()) out["pss_max_mb"] = it.max() }
        nums("native_heap_mb").let { if (it.isNotEmpty()) out["native_heap_max_mb"] = it.max() }
        nums("java_heap_mb").let { if (it.isNotEmpty()) out["java_heap_max_mb"] = it.max() }
        nums("avail_mem_mb").let { if (it.isNotEmpty()) out["avail_mem_min_mb"] = it.min() }
        return out
    }
}

/** Texto legible de un resultado, para el resumen que acompaña al JSON. */
object BenchText {
    fun of(r: TestResult, system: Map<String, Any?>): String = buildString {
        val status = when (r.status) {
            TestStatus.OK -> "ok"
            TestStatus.SKIPPED -> "salteada"
            TestStatus.FAILED -> "falló"
            TestStatus.CRASHED -> "se cerró la app"
        }
        append("■ ").append(r.title).append(" — ").append(status).append(" (").append(fmt(r.durationMs / 1000)).append(" s)\n")
        r.error?.let { append("  Error: ").append(it).append('\n') }
        for ((k, v) in r.metrics) {
            val line = when (v) {
                is Stats -> "p50 ${fmt(v.p50)} · p95 ${fmt(v.p95)} · p99 ${fmt(v.p99)} · mín ${fmt(v.min)} · máx ${fmt(v.max)} (n=${v.count})"
                is Number -> fmt(v.toDouble())
                is String -> v.take(160)
                is Boolean -> if (v) "sí" else "no"
                null -> continue
                is Map<*, *> -> mapLine(v) ?: continue
                is List<*> -> if (v.size <= 12) v.joinToString(", ") { plain(it) } else "${v.size} elementos"
                is RawJson -> continue
                else -> plain(v).take(160)
            }
            append("  ").append(k).append(": ").append(line).append('\n')
        }
        r.notes.forEach { append("  Nota: ").append(it).append('\n') }
        if (system.isNotEmpty()) {
            val parts = ArrayList<String>()
            system["thermal_status_max"]?.let { parts += "estado térmico máx ${fmt((it as Number).toDouble())}" }
            system["battery_temp_max_c"]?.let { parts += "batería máx ${fmt((it as Number).toDouble())} °C" }
            (system["power_mw"] as? Stats)?.let { parts += "consumo ${fmt(it.p50)} mW (p50)" }
            (system["cpu_max_core_mhz"] as? Stats)?.let { parts += "núcleo rápido ${fmt(it.p50)} MHz (p50)" }
            system["pss_max_mb"]?.let { parts += "memoria máx ${fmt((it as Number).toDouble())} MB" }
            if (parts.isNotEmpty()) append("  Equipo: ").append(parts.joinToString(" · ")).append('\n')
        }
    }

    private fun mapLine(m: Map<*, *>): String? {
        if (m.isEmpty() || m.size > 12) return null
        return m.entries.joinToString("; ") { (k, v) ->
            val value = when (v) {
                is Stats -> "p50 ${fmt(v.p50)}"
                is Number -> fmt(v.toDouble())
                is Map<*, *> -> v.entries.joinToString(", ") { (k2, v2) ->
                    "$k2=" + when (v2) { is Stats -> fmt(v2.p50); is Number -> fmt(v2.toDouble()); else -> plain(v2) }
                }
                else -> plain(v)
            }
            "$k: $value"
        }
    }

    /** Texto legible de un valor suelto: los arreglos salen como lista y no como «[I@1a2b3c». */
    internal fun plain(v: Any?): String = when (v) {
        null -> "—"
        is IntArray -> v.joinToString(", ", "[", "]")
        is LongArray -> v.joinToString(", ", "[", "]")
        is DoubleArray -> v.joinToString(", ", "[", "]") { fmt(it) }
        is FloatArray -> v.joinToString(", ", "[", "]") { fmt(it.toDouble()) }
        is Array<*> -> v.joinToString(", ", "[", "]") { plain(it) }
        else -> v.toString()
    }

    fun fmt(d: Double): String = when {
        d.isNaN() -> "—"
        kotlin.math.abs(d) >= 100 -> String.format(Locale.ROOT, "%.0f", d)
        kotlin.math.abs(d) >= 10 -> String.format(Locale.ROOT, "%.1f", d)
        else -> String.format(Locale.ROOT, "%.2f", d)
    }
}
