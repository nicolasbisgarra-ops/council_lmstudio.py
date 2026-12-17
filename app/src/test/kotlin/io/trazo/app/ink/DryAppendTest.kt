package io.trazo.app.ink

import io.trazo.core.Brush
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DryAppendTest {
    private fun stroke(id: String, brush: Brush = Brush.PEN) =
        InkStroke(id, listOf(InkPoint(0f, 0f), InkPoint(1f, 1f)), brush = brush)

    private val a = stroke("a")
    private val b = stroke("b", Brush.HIGHLIGHTER)
    private val c = stroke("c")
    private val base: Array<InkStroke?> = arrayOf(a, b, c)

    @Test fun newInkAtTheEndOnlyNeedsTheTail() {
        assertTrue(DryAppend.canAppend(base, 3, listOf(a, b, c, stroke("d"))))
        assertTrue(DryAppend.canAppend(base, 3, listOf(a, b, c)))
    }

    @Test fun aNewHighlighterGoesUnderAllInkSoTheWholePageIsRecorded() {
        assertFalse(DryAppend.canAppend(base, 3, listOf(a, b, c, stroke("d", Brush.HIGHLIGHTER))))
    }

    @Test fun erasingUndoingOrReplacingAStrokeRecordsTheWholePage() {
        assertFalse(DryAppend.canAppend(base, 3, listOf(a, c)))
        assertFalse(DryAppend.canAppend(base, 3, listOf(a, b, c.copy(color = 1))))
        assertFalse(DryAppend.canAppend(base, 3, listOf(a, c, b, stroke("d"))))
    }

    @Test fun aLongTailFallsBackToAFullRecord() {
        val tail = (0..DryAppend.TAIL_MAX).map { stroke("t$it") }
        assertFalse(DryAppend.canAppend(base, 3, listOf(a, b, c) + tail))
        assertTrue(DryAppend.canAppend(base, 3, listOf(a, b, c) + tail.drop(1)))
    }

    @Test fun badCountsAreRejected() {
        assertFalse(DryAppend.canAppend(base, 4, listOf(a, b, c, c)))
        assertFalse(DryAppend.canAppend(base, -1, listOf(a)))
    }
}
