package io.trazo.app.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RenderNode
import android.os.Build
import android.util.LongSparseArray
import androidx.annotation.RequiresApi
import io.trazo.app.image.ImagePainter
import io.trazo.core.InkStroke
import io.trazo.core.PageImage
import io.trazo.core.Paper
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** Lo que va en la tinta seca: sombra, papel, imágenes y trazos, en coordenadas de la hoja. */
internal data class DryStyle(val paper: Paper, val colors: PaperColors, val shadow: Boolean, val pageW: Float, val pageH: Float)

/**
 * La tinta ya escrita en mosaicos de [TileGrid.SIZE] píxeles (API 29+), cada uno un [RenderNode] con su textura,
 * dentro de un nodo padre. Escribir o borrar regraba solo los mosaicos que toca; mover y hacer zoom transforma los
 * ya pintados. Al quedar quieto con otra escala se arma un juego nuevo de a pocos mosaicos por cuadro, y el
 * anterior se sigue dibujando hasta que el nuevo tiene todo lo visible.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class TileLayer(private val onRecorded: (nanos: Long, full: Boolean, strokes: Int) -> Unit) {

    /** [node] null: mosaico sin nada que dibujar. */
    private class Tile(val x: Int, val y: Int) {
        var node: RenderNode? = null
        var stale = false
    }

    private class TileSet(val scale: Float) {
        val tiles = LongSparseArray<Tile>()
        val parent = RenderNode("trazo-tiles").apply { setClipToBounds(false) }
        var membershipChanged = true
        var recordNanos = 0L
    }

    private var current: TileSet? = null
    private var next: TileSet? = null
    private val budget = TileGrid.Budget(BUDGET_NANOS, BUDGET_TILES)

    private var strokes: Array<InkStroke> = emptyArray()
    private var extents = IdentityHashMap<InkStroke, DocRect>()
    private var images: List<PageImage> = emptyList()
    private var missingImages: Set<PageImage> = emptySet()
    private var style: DryStyle? = null
    /** Trazos agregados que todavía no se informaron a [onRecorded]. */
    private var addedSinceReport = 0

    /** Escala del juego que se está mostrando (0 = ninguno). */
    val scale: Float get() = current?.scale ?: 0f
    val rebuilding: Boolean get() = next != null

    /** Cambió lo que hay en la hoja: marca los mosaicos tocados. Con [incremental] apagado, todos. */
    fun setContent(ink: List<InkStroke>, pageImages: List<PageImage>, newStyle: DryStyle, incremental: Boolean) {
        val styleChanged = newStyle != style
        val dirty = ArrayList<DocRect>()
        var all = !incremental
        val diff = if (styleChanged) null else TileGrid.diff(strokes, ink)
        if (diff == null) {
            all = true
        } else {
            diff.removed.forEach { dirty += extentOf(it) }
            diff.added.forEach { dirty += extentOf(it) }
            addedSinceReport += diff.added.size
        }
        // Solo se miran las imágenes nuevas y las que faltaban: leer todas cada vez podría volver a decodificarlas.
        val missing = pageImages.filterTo(HashSet()) { img ->
            (styleChanged || img in missingImages || images.none { it === img }) && ImagePainter.bitmap(img.asset) == null
        }
        if (!sameImages(pageImages) || missing != missingImages) {
            (images + pageImages).forEach { dirty += DocRect(it.left, it.top, it.right, it.bottom) }
        }
        if (all || dirty.isNotEmpty()) {
            strokes = ink.toTypedArray()
            val old = extents
            extents = IdentityHashMap(strokes.size)
            for (s in strokes) old[s]?.let { extents[s] = it }
        }
        images = pageImages.toList()
        missingImages = missing
        style = newStyle
        if (styleChanged) release() else {
            markStale(current, all, dirty)
            markStale(next, all, dirty)
        }
    }

    private fun sameImages(list: List<PageImage>) = list.size == images.size && list.indices.all { list[it] === images[it] }

    private fun extentOf(s: InkStroke) = extents[s] ?: TileGrid.extent(s, AA_DOC).also { extents[s] = it }

    private fun markStale(set: TileSet?, all: Boolean, dirty: List<DocRect>) {
        set ?: return
        if (all || dirty.size > MANY_RECTS) {
            for (i in 0 until set.tiles.size()) set.tiles.valueAt(i).stale = true
            return
        }
        for (i in 0 until set.tiles.size()) {
            val tile = set.tiles.valueAt(i)
            val r = TileGrid.rect(tile.x, tile.y, set.scale)
            if (dirty.any { TileGrid.overlaps(it, r) }) tile.stale = true
        }
    }

    /**
     * Dibuja los mosaicos con la vista en [scale] píxeles por unidad y desplazada ([tx], [ty]), grabando antes los
     * que falten: los visibles del juego en pantalla en el acto, el resto de a poco. [settled]: la vista está quieta;
     * [idle]: no hay un contacto escribiendo.
     *
     * @return true si queda trabajo para el cuadro siguiente.
     */
    fun draw(
        canvas: Canvas, visible: DocRect, limit: DocRect, scale: Float, tx: Float, ty: Float,
        viewW: Int, viewH: Int, settled: Boolean, idle: Boolean,
    ): Boolean {
        if (style == null) return false
        val screen = TileGrid.screenTiles(viewW, viewH)
        val seen = visible.intersect(limit)
        budget.reset()
        var set = current
        // Muy alejado respecto del juego en pantalla: completarlo costaría más que hacerlo de nuevo.
        if (set != null && TileGrid.range(seen, set.scale).count > screen * 5 / 2) {
            release()
            set = null
        }
        val fresh = set == null
        if (set == null) set = TileSet(scale).also { current = it }

        // Lo visible del juego en pantalla, sin huecos.
        val shown = TileGrid.range(seen, set.scale)
        val started = System.nanoTime()
        var recorded = 0
        for (y in shown.y0 until shown.y1) for (x in shown.x0 until shown.x1) {
            val tile = set.tiles.get(TileGrid.key(x, y))
            if (tile == null || tile.stale) {
                record(set, x, y)
                if (fresh || tile != null) recorded++
            }
        }
        if (recorded > 0) report(System.nanoTime() - started, fresh, if (fresh) strokes.size else addedSinceReport)

        var pending = updateNext(set, seen, scale, screen, settled)
        val building = next
        if (building != null) {
            if (build(building, seen)) {
                set.release()
                current = building
                next = null
                set = building
                building.parent.alpha = 1f
                report(building.recordNanos, true, strokes.size)
            } else {
                pending = true
            }
        }

        // Un anillo de margen para desplazar sin grabar en el momento; lo demás se suelta.
        val margin = TileGrid.range(seen, set.scale).grow(MARGIN).intersect(TileGrid.range(limit, set.scale))
        trim(set, margin)
        if (next == null && idle) {
            for (y in margin.y0 until margin.y1) for (x in margin.x0 until margin.x1) {
                val tile = set.tiles.get(TileGrid.key(x, y))
                if (tile != null && !tile.stale) continue
                if (budget.take()) record(set, x, y) else pending = true
            }
        }

        // El juego en armado va en el árbol, invisible: la GPU pinta sus texturas de a poco.
        next?.let { drawSet(canvas, it, scale, tx, ty) }
        drawSet(canvas, set, scale, tx, ty)
        return pending
    }

    /** Arranca, mantiene o descarta el juego a otra escala. */
    private fun updateNext(set: TileSet, seen: DocRect, scale: Float, screen: Int, settled: Boolean): Boolean {
        fun farFrom(s: TileSet) = scale / s.scale > DryLayer.MAX_STRETCH || scale / s.scale < DryLayer.MIN_SHRINK ||
            (settled && DryLayer.blurry(scale, s.scale))
        next?.let { building ->
            if (!DryLayer.blurry(scale, set.scale)) { building.release(); next = null }
            else if (farFrom(building)) { building.release(); next = hiddenSet(scale) }
        }
        val tooMany = TileGrid.range(seen, set.scale).count > screen * 3 / 2 && scale < set.scale
        if (next == null && DryLayer.blurry(scale, set.scale) && (farFrom(set) || tooMany)) {
            next = hiddenSet(scale)
        }
        return next != null
    }

    /** Un juego que no se ve hasta estar completo. */
    private fun hiddenSet(scale: Float) = TileSet(scale).also { it.parent.alpha = 0f }

    /** Graba dentro del presupuesto lo visible que le falta a [set]. @return true si ya está todo. */
    private fun build(set: TileSet, seen: DocRect): Boolean {
        val range = TileGrid.range(seen, set.scale)
        trim(set, range.grow(MARGIN))
        var complete = true
        for ((x, y) in TileGrid.centerFirst(range)) {
            val tile = set.tiles.get(TileGrid.key(x, y))
            if (tile != null && !tile.stale) continue
            if (!budget.take()) { complete = false; break }
            val t = System.nanoTime()
            record(set, x, y)
            set.recordNanos += System.nanoTime() - t
        }
        return complete
    }

    private fun report(nanos: Long, full: Boolean, count: Int) {
        addedSinceReport = 0
        onRecorded(nanos, full, count)
    }

    private fun drawSet(canvas: Canvas, set: TileSet, scale: Float, tx: Float, ty: Float) {
        if (set.membershipChanged) {
            set.parent.setPosition(0, 0, TileGrid.SIZE, TileGrid.SIZE)
            val c = set.parent.beginRecording()
            try {
                for (i in 0 until set.tiles.size()) set.tiles.valueAt(i).node?.let { c.drawRenderNode(it) }
            } finally {
                set.parent.endRecording()
            }
            set.membershipChanged = false
        }
        canvas.save()
        if (DryLayer.exact(scale, set.scale)) {
            // En reposo, 1:1 y en píxeles enteros: las texturas se copian sin filtrar y sin costuras.
            canvas.translate(tx.roundToInt().toFloat(), ty.roundToInt().toFloat())
        } else {
            canvas.translate(tx, ty)
            canvas.scale(scale / set.scale, scale / set.scale)
        }
        canvas.drawRenderNode(set.parent)
        canvas.restore()
    }

    private fun trim(set: TileSet, keep: TileRange) {
        for (i in set.tiles.size() - 1 downTo 0) {
            val tile = set.tiles.valueAt(i)
            if (keep.contains(tile.x, tile.y)) continue
            tile.node?.let { it.discardDisplayList(); set.membershipChanged = true }
            set.tiles.removeAt(i)
        }
    }

    private fun record(set: TileSet, x: Int, y: Int) {
        val st = style ?: return
        val s = set.scale
        val r = TileGrid.rect(x, y, s)
        val aa = 2f / s
        val area = DocRect(r.left - aa, r.top - aa, r.right + aa, r.bottom + aa)
        val hits = ArrayList<InkStroke>()
        for (stroke in strokes) if (TileGrid.overlaps(extentOf(stroke), area)) hits += stroke
        val pictures = images.filter { TileGrid.overlaps(DocRect(it.left, it.top, it.right, it.bottom), area) }
        // La sombra sobresale unos puntos de la hoja.
        val sheet = TileGrid.overlaps(DocRect(0f, 0f, st.pageW + 4f, st.pageH + 6f), area)
        val key = TileGrid.key(x, y)
        val tile = set.tiles.get(key) ?: Tile(x, y).also { set.tiles.put(key, it) }
        tile.stale = false
        if (!sheet && hits.isEmpty() && pictures.isEmpty()) {
            tile.node?.let { it.discardDisplayList(); tile.node = null; set.membershipChanged = true }
            return
        }
        val node = tile.node ?: RenderNode("trazo-tile").also {
            val size = TileGrid.SIZE
            it.setPosition(x * size, y * size, (x + 1) * size, (y + 1) * size)
            it.setUseCompositingLayer(true, null)
            tile.node = it
            set.membershipChanged = true
        }
        val c = node.beginRecording()
        try {
            c.translate(-x.toFloat() * TileGrid.SIZE, -y.toFloat() * TileGrid.SIZE)
            c.scale(s, s)
            if (sheet) {
                if (st.shadow) c.drawRect(4f, 6f, st.pageW + 4f, st.pageH + 6f, shadowPaint.apply { color = st.colors.shadow })
                PaperPainter.draw(c, st.paper, st.pageW, st.pageH, st.colors, area)
            }
            if (pictures.isNotEmpty()) ImagePainter.draw(c, pictures, st.colors.dark)
            if (hits.isNotEmpty()) StrokePainter.drawAll(c, hits, st.colors.dark)
        } finally {
            node.endRecording()
        }
    }

    private val shadowPaint = Paint()

    private fun TileSet.release() {
        for (i in 0 until tiles.size()) tiles.valueAt(i).node?.discardDisplayList()
        tiles.clear()
        parent.discardDisplayList()
    }

    /** Suelta las texturas (la hoja se conserva: el próximo [draw] las vuelve a armar). */
    fun release() {
        current?.release(); current = null
        next?.release(); next = null
    }

    private companion object {
        /** Anillos de mosaicos fuera de lo visible que se conservan. */
        const val MARGIN = 1
        const val BUDGET_NANOS = 4_000_000L
        const val BUDGET_TILES = 8
        /** Margen del suavizado al guardar la zona de un trazo, en unidades de la hoja. */
        const val AA_DOC = 2f
        /** Con más cambios que esto no se cruza rectángulo por rectángulo: se rehace todo. */
        const val MANY_RECTS = 200
    }
}
