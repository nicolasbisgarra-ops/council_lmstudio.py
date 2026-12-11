package io.trazo.app.ink

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Rectángulo en coordenadas de la hoja (sin Android, para poder probarlo en la JVM). */
internal data class DocRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isEmpty: Boolean get() = !(right > left && bottom > top)

    fun intersect(o: DocRect) = DocRect(max(left, o.left), max(top, o.top), min(right, o.right), min(bottom, o.bottom))

    /** true si [o] queda adentro (con medio píxel de tolerancia a la escala [scale]). */
    fun covers(o: DocRect, scale: Float): Boolean {
        val eps = 0.5f / scale
        return o.left >= left - eps && o.top >= top - eps && o.right <= right + eps && o.bottom <= bottom + eps
    }
}

/** Dónde y a qué escala se pinta la capa seca: [rect] en la hoja, [scale] píxeles por unidad, [pxW]×[pxH] píxeles. */
internal data class DryLayerPlan(val rect: DocRect, val scale: Float, val pxW: Int, val pxH: Int)

/**
 * La capa seca como textura (API 29+): la tinta ya escrita se pinta una vez en una textura de la GPU y en cada
 * cuadro se dibuja esa textura, no los miles de trazos. Con 2.500 trazos, la prueba de la Tab S11 mostró que
 * volver a mandar la lista de dibujo completa costaba ~55 ms por cuadro en el hilo de render (y ~15 ms de GPU),
 * también al mover o hacer zoom. Con la textura, mover la hoja es copiar una imagen.
 *
 * La textura cubre lo visible más medio ancho/alto de margen a cada lado (hasta 4 pantallas de píxeles), a la
 * escala actual: nítida en reposo. Se vuelve a pintar solo cuando lo visible sale de ella, cuando el zoom se
 * alejó mucho de su escala, o al quedar quieto un momento con otra escala (para que quede nítida).
 */
internal object DryLayer {
    /** Lado máximo de la textura: 8192 lo aceptan las GPU de gama alta desde hace años. */
    const val MAX_SIDE = 8192
    /** Más que esto de zoom sobre la escala de la textura y se repinta aunque el gesto siga (si no, se ve borrosa). */
    const val MAX_STRETCH = 2.5f
    /** Menos que esto y se repinta aunque el gesto siga (la textura sería mucho más grande de lo que hace falta). */
    const val MIN_SHRINK = 0.4f
    /** Quieto este tiempo con otra escala: se repinta a la escala exacta. */
    const val SETTLE_MS = 150L
    /** Diferencia de escala que se tolera en reposo sin repintar. */
    const val SHARP_TOLERANCE = 1.02f

    /**
     * Textura para lo visible [visible] a [scale] píxeles por unidad, en una vista de [viewW]×[viewH], dentro de
     * [limit] (el área de escritura). Los bordes caen en píxeles enteros: en reposo se dibuja 1:1, sin filtrar.
     */
    fun plan(visible: DocRect, scale: Float, viewW: Int, viewH: Int, limit: DocRect): DryLayerPlan {
        val s = if (scale.isFinite() && scale > 0f) scale else 1f
        // Lo visible que cae en el área; si no cae nada (vista vacía), el área entera.
        val seen = visible.intersect(limit).takeUnless { it.isEmpty } ?: limit
        // Si lo visible no entra en una textura, baja la escala (zoom muy lejos en una pantalla enorme).
        // (2 píxeles de reserva para el redondeo de los bordes).
        val needSide = max(seen.width, seen.height) * s
        val sc = if (needSide > MAX_SIDE - 2) (MAX_SIDE - 2) / max(seen.width, seen.height) else s
        // Margen: medio de lo visible a cada lado → hasta 2×2 = 4 pantallas de píxeles.
        val mx = max(visible.width, 1f / sc) * 0.5f
        val my = max(visible.height, 1f / sc) * 0.5f
        var r = DocRect(seen.left - mx, seen.top - my, seen.right + mx, seen.bottom + my).intersect(limit)
        if (r.isEmpty) r = seen
        r = capSide(r, seen, sc, limit, horizontal = true)
        r = capSide(r, seen, sc, limit, horizontal = false)
        // Bordes en múltiplos de un píxel de la textura.
        val left = floor(r.left * sc) / sc
        val top = floor(r.top * sc) / sc
        val pxW = max(1, ceil((r.right - left) * sc).toInt()).coerceAtMost(MAX_SIDE)
        val pxH = max(1, ceil((r.bottom - top) * sc).toInt()).coerceAtMost(MAX_SIDE)
        return DryLayerPlan(DocRect(left, top, left + pxW / sc, top + pxH / sc), sc, pxW, pxH)
    }

    /** Recorta el margen de [r] para que no pase de [MAX_SIDE] píxeles, centrado en lo visible. */
    private fun capSide(r: DocRect, seen: DocRect, s: Float, limit: DocRect, horizontal: Boolean): DocRect {
        val maxLen = (MAX_SIDE - 2) / s
        val len = if (horizontal) r.width else r.height
        if (len <= maxLen) return r
        val center = if (horizontal) (seen.left + seen.right) / 2f else (seen.top + seen.bottom) / 2f
        var a = center - maxLen / 2f
        var b = center + maxLen / 2f
        val lo = if (horizontal) limit.left else limit.top
        val hi = if (horizontal) limit.right else limit.bottom
        if (a < lo) { b += lo - a; a = lo }
        if (b > hi) { a -= b - hi; b = hi }
        a = max(a, lo)
        return if (horizontal) DocRect(a, r.top, b, r.bottom) else DocRect(r.left, a, r.right, b)
    }

    /**
     * true si hay que repintar la textura: lo visible (dentro del área) ya no entra, el zoom se alejó demasiado de su
     * escala, o la vista está quieta hace [SETTLE_MS] con otra escala.
     */
    fun needsRebuild(
        layer: DocRect, layerScale: Float, visible: DocRect, limit: DocRect,
        scale: Float, msSinceScaleChange: Long, gesturing: Boolean,
    ): Boolean {
        if (layerScale <= 0f) return true
        val seen = visible.intersect(limit)
        if (!seen.isEmpty && !layer.covers(seen, scale)) return true
        val ratio = scale / layerScale
        if (ratio > MAX_STRETCH || ratio < MIN_SHRINK) return true
        return blurry(scale, layerScale) && !gesturing && msSinceScaleChange >= SETTLE_MS
    }

    /** true si la escala se alejó de la de la textura más de lo que se tolera en reposo. */
    fun blurry(scale: Float, layerScale: Float): Boolean {
        if (layerScale <= 0f) return false
        val ratio = scale / layerScale
        return ratio > SHARP_TOLERANCE || ratio < 1f / SHARP_TOLERANCE
    }

    /** true si la escala es la de la textura (se dibuja 1:1, en píxeles enteros). */
    fun exact(scale: Float, layerScale: Float): Boolean = layerScale > 0f && kotlin.math.abs(scale / layerScale - 1f) < 1e-4f
}
