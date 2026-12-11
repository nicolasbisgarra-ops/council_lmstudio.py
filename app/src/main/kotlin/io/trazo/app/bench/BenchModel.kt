package io.trazo.app.bench

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** Resumen de una serie de mediciones (milisegundos, MB/s, tokens/s…). */
data class Stats(
    val count: Int,
    val min: Double,
    val max: Double,
    val mean: Double,
    val stddev: Double,
    val p50: Double,
    val p90: Double,
    val p95: Double,
    val p99: Double,
) {
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "count" to count, "min" to min, "max" to max, "mean" to mean, "stddev" to stddev,
        "p50" to p50, "p90" to p90, "p95" to p95, "p99" to p99,
    )

    companion object {
        fun of(samples: DoubleArray): Stats? {
            val values = samples.filter { !it.isNaN() && !it.isInfinite() }.sorted()
            if (values.isEmpty()) return null
            val mean = values.average()
            val variance = if (values.size > 1) values.sumOf { (it - mean) * (it - mean) } / (values.size - 1) else 0.0
            return Stats(
                count = values.size, min = values.first(), max = values.last(), mean = mean, stddev = sqrt(variance),
                p50 = percentile(values, 0.50), p90 = percentile(values, 0.90),
                p95 = percentile(values, 0.95), p99 = percentile(values, 0.99),
            )
        }

        /** Percentil con interpolación lineal sobre valores ya ordenados (p entre 0 y 1). */
        fun percentile(sorted: List<Double>, p: Double): Double {
            if (sorted.isEmpty()) return Double.NaN
            if (sorted.size == 1) return sorted[0]
            val rank = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
            val lo = floor(rank).toInt()
            val hi = ceil(rank).toInt()
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo)
        }
    }
}

/** Escritor de JSON mínimo y sin dependencias: mapas, listas, textos, números, booleanos y arreglos. */
object BenchJson {
    fun write(value: Any?, out: StringBuilder = StringBuilder(), indent: String? = null, level: Int = 0): StringBuilder {
        fun nl(l: Int) { if (indent != null) { out.append('\n'); repeat(l) { out.append(indent) } } }
        when (value) {
            null -> out.append("null")
            is RawJson -> out.append(value.text)
            is String -> string(value, out)
            is Boolean -> out.append(value)
            is Double -> number(value, out)
            is Float -> number(value.toDouble(), out)
            is Number -> out.append(value.toString())
            is Stats -> write(value.toJson(), out, indent, level)
            is DoubleArray -> {
                out.append('[')
                value.forEachIndexed { i, d -> if (i > 0) out.append(','); number(d, out) }
                out.append(']')
            }
            is LongArray -> { out.append('['); value.forEachIndexed { i, d -> if (i > 0) out.append(','); out.append(d) }; out.append(']') }
            is IntArray -> { out.append('['); value.forEachIndexed { i, d -> if (i > 0) out.append(','); out.append(d) }; out.append(']') }
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    nl(level + 1)
                    string(k.toString(), out)
                    out.append(if (indent != null) ": " else ":")
                    write(v, out, indent, level + 1)
                }
                if (!first) nl(level)
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (v in value) {
                    if (!first) out.append(',')
                    first = false
                    nl(level + 1)
                    write(v, out, indent, level + 1)
                }
                if (!first) nl(level)
                out.append(']')
            }
            is Array<*> -> write(value.asList(), out, indent, level)
            is Enum<*> -> string(value.name, out)
            else -> string(value.toString(), out)
        }
        return out
    }

    fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (ch in s) when {
            ch == '"' -> out.append("\\\"")
            ch == '\\' -> out.append("\\\\")
            ch == '\n' -> out.append("\\n")
            ch == '\r' -> out.append("\\r")
            ch == '\t' -> out.append("\\t")
            ch < ' ' -> out.append(String.format("\\u%04x", ch.code))
            else -> out.append(ch)
        }
        out.append('"')
    }

    private fun number(d: Double, out: StringBuilder) {
        if (d.isNaN() || d.isInfinite()) { out.append("null"); return }
        if (d == floor(d) && kotlin.math.abs(d) < 1e15) out.append(d.toLong()) else out.append(String.format(java.util.Locale.ROOT, "%.4f", d).trimEnd('0').trimEnd('.'))
    }
}

/** Texto que ya es JSON (un resultado guardado en disco) y va tal cual dentro de otro. */
class RawJson(val text: String)

enum class TestStatus { OK, SKIPPED, FAILED, CRASHED }

/**
 * Resultado de una prueba: parámetros, métricas resumidas (con percentiles), muestras crudas y notas.
 * Se arma mientras la prueba corre y se guarda en disco apenas termina.
 */
class TestResult(val id: String, val title: String) {
    var status: TestStatus = TestStatus.OK
    var durationMs: Double = 0.0
    val params = linkedMapOf<String, Any?>()
    /** nombre → [Stats] (con su unidad en el nombre: `_ms`, `_mbps`, `_tps`) o un valor suelto. */
    val metrics = linkedMapOf<String, Any?>()
    val samples = linkedMapOf<String, DoubleArray>()
    val notes = mutableListOf<String>()
    var error: String? = null

    /** Guarda las muestras crudas y su resumen con el mismo nombre. */
    fun series(name: String, values: DoubleArray): Stats? {
        samples[name] = values
        val stats = Stats.of(values)
        metrics[name] = stats
        return stats
    }

    fun series(name: String, values: List<Double>): Stats? = series(name, values.toDoubleArray())

    fun note(text: String) { notes += text }

    fun toJson(): Map<String, Any?> = linkedMapOf(
        "id" to id, "title" to title, "status" to status.name.lowercase(), "duration_ms" to durationMs,
        "params" to params, "metrics" to metrics, "notes" to notes, "error" to error, "samples" to samples,
    )
}
