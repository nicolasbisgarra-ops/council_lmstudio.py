package io.trazo.app.bench

import io.trazo.core.Brush
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.Notebook
import io.trazo.core.Page
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Mezcla de puntas en una hoja de prueba. */
enum class InkMix(val label: String) {
    PEN("solo pluma"),
    MIXED("mezcla: pluma, bolígrafo, 20 % lápiz, 10 % resaltador"),
    PENCIL("solo lápiz");

    fun brushFor(i: Int, random: Random): Brush = when (this) {
        PEN -> Brush.PEN
        PENCIL -> Brush.PENCIL
        MIXED -> {
            val r = random.nextFloat()
            when {
                r < 0.10f -> Brush.HIGHLIGHTER
                r < 0.30f -> Brush.PENCIL
                r < 0.65f -> Brush.BALLPOINT
                else -> Brush.PEN
            }
        }
    }
}

/**
 * Hojas sintéticas parecidas a letra a mano: trazos cortos y curvos de 30 a 90 puntos, renglón por renglón,
 * siempre iguales para la misma semilla (así los informes de dos equipos se pueden comparar).
 */
object BenchPages {
    fun strokes(count: Int, mix: InkMix = InkMix.PEN, seed: Int = 7, idPrefix: String = "b"): List<InkStroke> {
        val random = Random(seed)
        val out = ArrayList<InkStroke>(count)
        val lineHeight = 34f
        val perLine = 22
        for (i in 0 until count) {
            val row = (i / perLine) % 38
            val col = i % perLine
            val x0 = 40f + col * 42f + random.nextFloat() * 6f
            val y0 = 60f + row * lineHeight + random.nextFloat() * 4f
            val brush = mix.brushFor(i, random)
            val n = 30 + random.nextInt(61)
            val w = 14f + random.nextFloat() * 18f
            val h = 12f + random.nextFloat() * 14f
            val turns = 1.0 + random.nextDouble() * 2.0
            val pts = ArrayList<InkPoint>(n)
            for (k in 0 until n) {
                val t = k / (n - 1).toFloat()
                val a = t * turns * 2 * PI
                val x = x0 + t * w + (cos(a) * w * 0.25).toFloat()
                val y = y0 + (sin(a) * h * 0.5).toFloat()
                val p = (0.45f + 0.4f * sin(t * PI).toFloat()).coerceIn(0.05f, 1f)
                pts += InkPoint(x, y, p, (k * 4).toLong())
            }
            val width = if (brush == Brush.HIGHLIGHTER) 16f else 2.2f + random.nextFloat()
            val color = if (brush == Brush.HIGHLIGHTER) 0x66FFD54F else 0xFF1A237E.toInt()
            out += InkStroke("$idPrefix$i", pts, color = color, width = width, startTime = i * 900L, brush = brush)
        }
        return out
    }

    /** Cuaderno de [pages] hojas con [strokesPerPage] trazos cada una. */
    fun notebook(id: String, pages: Int, strokesPerPage: Int, mix: InkMix = InkMix.MIXED): Notebook =
        Notebook(
            id = id,
            name = "Prueba $id",
            pages = (0 until pages).map { p -> Page("$id-p$p", strokes(strokesPerPage, mix, seed = 100 + p, idPrefix = "$id-$p-")) },
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
        )
}
