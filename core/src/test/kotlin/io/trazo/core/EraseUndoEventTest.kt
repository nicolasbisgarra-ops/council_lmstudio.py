package io.trazo.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** El editor relee «Deshacer» con cada evento: el último tiene que llegar con el paso ya registrado. */
class EraseUndoEventTest {
    private val line = InkStroke("a", (0..20).map { InkPoint(it * 10f, 50f) })

    private fun check(tool: Tool) {
        val c = InkController(PageState(listOf(line)))
        c.tool = tool
        val canUndo = mutableListOf<Boolean>()
        c.addListener { if (it === InkEvent.PageChanged) canUndo += c.history.canUndo }
        c.penDown(100f, 0f, 0.6f, 0L, PointerKind.STYLUS)
        c.batch { c.penMove(100f, 50f, 0.6f, 20L) }
        canUndo.clear()
        c.penUp(100f, 100f, 0.6f, 40L)
        assertEquals("un solo aviso al soltar, con el paso registrado ($tool)", listOf(true), canUndo)
    }

    @Test fun `al terminar un borrado el aviso llega despues de registrarlo`() {
        check(Tool.ERASER)
        check(Tool.STROKE_ERASER)
    }

    @Test fun `al soltar una seleccion arrastrada hay un solo aviso con el paso registrado`() {
        val c = InkController(PageState(listOf(line)))
        c.tool = Tool.LASSO
        c.select(listOf("a"))
        val canUndo = mutableListOf<Boolean>()
        c.addListener { if (it === InkEvent.PageChanged) canUndo += c.history.canUndo }
        c.penDown(100f, 50f, 0.6f, 0L, PointerKind.STYLUS)
        c.penMove(120f, 60f, 0.6f, 20L)
        canUndo.clear()
        c.penUp(130f, 70f, 0.6f, 40L)
        assertEquals(listOf(true), canUndo)
    }
}
