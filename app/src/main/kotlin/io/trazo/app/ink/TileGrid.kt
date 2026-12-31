package io.trazo.app.ink

import io.trazo.core.Brush
import io.trazo.core.InkStroke
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Mosaicos [x0, x1) × [y0, y1) de la rejilla. */
internal data class TileRange(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    val count: Int get() = max(0, x1 - x0) * max(0, y1 - y0)
    fun contains(x: Int, y: Int) = x in x0 until x1 && y in y0 until y1
    fun grow(n: Int) = TileRange(x0 - n, y0 - n, x1 + n, y1 + n)
    fun intersect(o: TileRange) = TileRange(max(x0, o.x0), max(y0, o.y0), min(x1, o.x1), min(y1, o.y1))
}

/**
 * Cuentas de la capa seca por mosaicos (sin Android, para probarlas en la JVM). La rejilla mide [SIZE] píxeles de
 * lado a la escala con que se pinta y está anclada en el origen de la hoja: en reposo cada mosaico cae en píxeles
 * enteros.
 */
internal object TileGrid {
    const val SIZE = 384

    fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

    /** Lo que ocupa el mosaico en la hoja. */
    fun rect(x: Int, y: Int, scale: Float): DocRect {
        val side = SIZE / scale
        return DocRect(x * side, y * side, (x + 1) * side, (y + 1) * side)
    }

    /** Mosaicos que toca [r] a la escala [scale]. */
    fun range(r: DocRect, scale: Float): TileRange {
        if (r.isEmpty || !(scale > 0f)) return TileRange(0, 0, 0, 0)
        val k = scale / SIZE
        return TileRange(floor(r.left * k).toInt(), floor(r.top * k).toInt(), ceil(r.right * k).toInt(), ceil(r.bottom * k).toInt())
    }

    /** Lo más que hace falta para llenar una vista de [viewW]×[viewH] píxeles. */
    fun screenTiles(viewW: Int, viewH: Int): Int = (viewW / SIZE + 2) * (viewH / SIZE + 2)

    /** Claves de [range], del centro hacia afuera. */
    fun centerFirst(range: TileRange): List<Pair<Int, Int>> {
        val cx = (range.x0 + range.x1 - 1) / 2f
        val cy = (range.y0 + range.y1 - 1) / 2f
        val out = ArrayList<Pair<Int, Int>>(range.count)
        for (y in range.y0 until range.y1) for (x in range.x0 until range.x1) out += x to y
        out.sortBy { (x, y) -> (x - cx) * (x - cx) + (y - cy) * (y - cy) }
        return out
    }

    /**
     * Zona de la hoja que puede pintar un trazo, con su grosor (la punta más ancha, la caligráfica, llega a
     * 1,55 × el ancho) y [aa] de margen para el suavizado.
     */
    fun extent(stroke: InkStroke, aa: Float): DocRect {
        val b = stroke.bounds
        val pad = stroke.width * (if (stroke.brush == Brush.HIGHLIGHTER) 0.6f else 1f) + aa
        return DocRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad)
    }

    fun overlaps(a: DocRect, b: DocRect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** Lo que entró y salió entre dos listas de trazos. */
    class Diff(val added: List<InkStroke>, val removed: List<InkStroke>)

    /**
     * Diferencia por identidad (los trazos son inmutables). Un trazo rehecho pero igual (la tinta de una forma se
     * vuelve a generar) no cuenta. Null si los que siguen cambiaron de orden: entonces hay que rehacer todo.
     */
    fun diff(old: Array<InkStroke>, new: List<InkStroke>): Diff? {
        var head = 0
        while (head < old.size && head < new.size && old[head] === new[head]) head++
        var tail = 0
        while (tail < old.size - head && tail < new.size - head && old[old.size - 1 - tail] === new[new.size - 1 - tail]) tail++
        val before = IdentityHashMap<InkStroke, Int>()
        for (i in head until old.size - tail) before[old[i]] = i
        val added = ArrayList<InkStroke>()
        var last = -1
        for (i in head until new.size - tail) {
            val at = before.remove(new[i])
            if (at == null) added += new[i] else if (at < last) return null else last = at
        }
        if (before.isEmpty()) return Diff(added, emptyList())
        val removed = before.keys.toList()
        if (added.isEmpty()) return Diff(added, removed)
        val byId = added.associateByTo(HashMap()) { it.id }
        val gone = removed.filter { s -> (byId[s.id] != s).also { if (!it) byId.remove(s.id) } }
        return Diff(added.filter { byId[it.id] === it }, gone)
    }

    /** Presupuesto de un cuadro: al menos un mosaico, y para al pasar [maxNanos] o [maxTiles]. */
    class Budget(private val maxNanos: Long, private val maxTiles: Int, private val clock: () -> Long = System::nanoTime) {
        private var start = 0L
        private var used = 0
        fun reset() { used = 0; start = clock() }
        fun take(): Boolean {
            if (used > 0 && (used >= maxTiles || clock() - start >= maxNanos)) return false
            used++
            return true
        }
    }
}
