package io.trazo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Límites de la selección (guardados por cambio de la hoja) y lo que el lienzo usa para arrastrarla. */
class SelectionDragTest {
    private fun stroke(id: String, x: Float) = InkStroke(id, listOf(InkPoint(x, 0f), InkPoint(x + 10f, 10f)))

    @Test fun `los limites siguen a la hoja y el arrastre informa originales y transformacion`() {
        val c = InkController(PageState(listOf(stroke("a", 0f), stroke("b", 100f))))
        assertNull(c.selectionBounds)
        c.tool = Tool.LASSO
        c.select(listOf("b", "a"))
        assertEquals(Bounds(0f, 0f, 110f, 10f), c.selectionBounds)
        c.penDown(50f, 5f, 0.6f, 0L, PointerKind.STYLUS)
        assertNull(c.dragTransform)
        c.penMove(70f, 35f, 0.6f, 20L)
        assertEquals(Affine.translate(20f, 30f), c.dragTransform)
        assertEquals(listOf("a", "b"), c.dragOriginalStrokes.map { it.id })
        assertEquals(Bounds(20f, 30f, 130f, 40f), c.selectionBounds)
        c.penUp(70f, 35f, 0.6f, 40L)
        assertNull(c.dragTransform)
        assertEquals(Bounds(20f, 30f, 130f, 40f), c.selectionBounds)
        // Deshacer quita la selección; al volver a elegir, los límites son los de la hoja actual.
        c.undo()
        c.select(listOf("a", "b"))
        assertEquals(Bounds(0f, 0f, 110f, 10f), c.selectionBounds)
        c.select(listOf("a"))
        assertEquals(Bounds(0f, 0f, 10f, 10f), c.selectionBounds)
    }
}
