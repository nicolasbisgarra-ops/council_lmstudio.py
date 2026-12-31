package io.trazo.app.ink

import io.trazo.core.Brush
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rejilla de mosaicos, diferencia por identidad y presupuesto por cuadro. */
class TileGridTest {
    private fun stroke(id: String, x: Float = 0f, brush: Brush = Brush.PEN, width: Float = 4f) =
        InkStroke(id, listOf(InkPoint(x, 0f), InkPoint(x + 10f, 10f)), brush = brush, width = width)

    @Test fun `un rectangulo toca solo sus mosaicos, tambien en negativo`() {
        // A 2 px por unidad cada mosaico mide 192 unidades.
        assertEquals(TileRange(0, 0, 1, 1), TileGrid.range(DocRect(1f, 1f, 191f, 191f), 2f))
        assertEquals(TileRange(-1, -1, 2, 1), TileGrid.range(DocRect(-1f, -5f, 193f, 10f), 2f))
        assertEquals(0, TileGrid.range(DocRect(5f, 5f, 5f, 5f), 2f).count)
        assertEquals(DocRect(-192f, 192f, 0f, 384f), TileGrid.rect(-1, 1, 2f))
        // Claves distintas con coordenadas negativas.
        assertTrue(TileGrid.key(-1, 0) != TileGrid.key(0, -1))
        assertEquals(0 to 0, TileGrid.centerFirst(TileRange(-2, -2, 3, 3)).first())
        assertEquals(25, TileGrid.centerFirst(TileRange(-2, -2, 3, 3)).size)
    }

    @Test fun `la zona de un trazo incluye el grosor de la punta`() {
        val e = TileGrid.extent(stroke("a", brush = Brush.CALLIGRAPHY, width = 10f), 2f)
        assertTrue(e.left <= -0.775f * 10f && e.bottom >= 10f + 0.775f * 10f)
    }

    @Test fun `la diferencia es por identidad`() {
        val a = stroke("a"); val b = stroke("b"); val c = stroke("c")
        val old = arrayOf(a, b)
        TileGrid.diff(old, listOf(a, b, c))!!.let { assertEquals(listOf(c), it.added); assertTrue(it.removed.isEmpty()) }
        TileGrid.diff(old, listOf(b))!!.let { assertTrue(it.added.isEmpty()); assertEquals(listOf(a), it.removed) }
        val moved = stroke("a", x = 50f)
        TileGrid.diff(old, listOf(moved, b))!!.let { assertEquals(listOf(moved), it.added); assertEquals(listOf(a), it.removed) }
        // Rehecho pero igual (tinta de una forma): no cuenta.
        TileGrid.diff(old, listOf(a, b.copy()))!!.let { assertTrue(it.added.isEmpty() && it.removed.isEmpty()) }
        assertNull(TileGrid.diff(arrayOf(a, b, c), listOf(b, a, c)))
    }

    @Test fun `el presupuesto deja pasar al menos uno y corta por tiempo o cantidad`() {
        var now = 0L
        val budget = TileGrid.Budget(maxNanos = 10L, maxTiles = 3) { now }
        budget.reset()
        assertTrue(budget.take()); assertTrue(budget.take()); assertTrue(budget.take())
        assertFalse(budget.take())
        budget.reset()
        now += 100L
        assertTrue(budget.take())
        assertFalse(budget.take())
    }
}
