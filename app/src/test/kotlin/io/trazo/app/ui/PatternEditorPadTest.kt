package io.trazo.app.ui

import io.trazo.app.TrazoApp
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.StrokeEdit
import io.trazo.core.bounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** El editor muestra la tinta de un patrón en el medio y a escala del lienzo sin cambiar la guardada. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TrazoApp::class, sdk = [34])
class PatternEditorPadTest {
    private val app get() = RuntimeEnvironment.getApplication() as TrazoApp

    @Test
    fun `la tinta se ve en el medio y entra en el lienzo`() {
        val wide = listOf(InkStroke("s", listOf(InkPoint(5f, 7f), InkPoint(905f, 27f))))
        for (ink in app.repository.patterns.value.flatMap { it.gestureExamples + listOf(it.outputInk) } + listOf(wide)) {
            val b = Pad(ink).strokes.bounds()
            assertEquals(Pad.SIZE / 2, (b.left + b.right) / 2, 0.05f)
            assertEquals(Pad.SIZE / 2, (b.top + b.bottom) / 2, 0.05f)
            assertTrue(maxOf(b.width, b.height) <= Pad.SIZE)
        }
    }

    @Test
    fun `abrir un patron y guardarlo no le cambia la tinta`() {
        for (p in app.repository.patterns.value) {
            val saved = PatternEditorViewModel(app, p.id).draft()!!
            assertEquals(p.name, p.gestureExamples, saved.gestureExamples)
            assertEquals(p.name, p.outputInk, saved.outputInk)
            assertEquals(p.name, p.stretch, saved.stretch)
        }
    }

    @Test
    fun `lo que se agrega queda donde se dibujo respecto de lo demas`() {
        val p = app.repository.patterns.value.first { it.name.startsWith("Integral") }
        val vm = PatternEditorViewModel(app, p.id)
        val shown = vm.output.strokes.bounds()
        val was = p.outputInk.bounds()
        val zoom = shown.height / was.height
        val dot = InkStroke("punto", listOf(InkPoint(shown.right + 10f, shown.top), InkPoint(shown.right + 14f, shown.top + 4f)))
        vm.output.controller.history.perform(vm.output.controller.page, StrokeEdit(emptyList(), listOf(dot), StrokeEdit.Kind.DRAW))
        val out = vm.draft()!!.outputInk
        assertEquals(p.outputInk, out.dropLast(1))
        val b = listOf(out.last()).bounds()
        assertEquals(was.right + 10f / zoom, b.left, 0.05f)
        assertEquals(was.top, b.top, 0.05f)
        vm.output.clear()
        assertTrue(vm.output.ink().isEmpty())
    }
}
