package io.trazo.app.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dónde y a qué escala se pinta la textura de la tinta ya escrita, y cuándo se repinta. */
class DryLayerTest {
    // Hoja de 1000 × 1414 unidades, área de escritura de 3×3 hojas.
    private val limit = DocRect(-1008f, -1422f, 2008f, 2836f)

    @Test fun `cubre lo visible con margen, en pixeles enteros y sin pasar el lado maximo`() {
        // Tab S11: 1600 px de ancho, la hoja a lo ancho (1,6 px por unidad).
        val visible = DocRect(0f, 0f, 1000f, 1600f)
        val plan = DryLayer.plan(visible, 1.6f, 1600, 2560, limit)
        assertTrue(plan.rect.covers(visible, 1.6f))
        assertEquals(1.6f, plan.scale, 0f)
        assertTrue(plan.pxW <= DryLayer.MAX_SIDE && plan.pxH <= DryLayer.MAX_SIDE)
        // Hasta 2×2 pantallas de píxeles.
        assertTrue(plan.pxW.toLong() * plan.pxH <= 4L * 1600 * 2560 + 4 * (1600 + 2560))
        // Borde en múltiplo de un píxel de la textura.
        val px = plan.rect.left * plan.scale
        assertEquals(Math.round(px).toFloat(), px, 1e-2f)
    }

    @Test fun `con zoom lejano en pantalla grande baja la escala para entrar`() {
        val visible = DocRect(-1000f, -1400f, 2000f, 2800f)
        val plan = DryLayer.plan(visible, 3f, 9000, 12600, limit)
        assertTrue(plan.scale < 3f)
        assertTrue(plan.pxW <= DryLayer.MAX_SIDE && plan.pxH <= DryLayer.MAX_SIDE)
        assertTrue(plan.rect.covers(visible.intersect(limit), plan.scale))
    }

    @Test fun `no se repinta al mover dentro del margen ni durante un zoom chico`() {
        val visible = DocRect(0f, 0f, 1000f, 1600f)
        val plan = DryLayer.plan(visible, 1.6f, 1600, 2560, limit)
        val moved = DocRect(200f, 300f, 1200f, 1900f)
        assertFalse(DryLayer.needsRebuild(plan.rect, plan.scale, moved, limit, 1.6f, 1000L, gesturing = false))
        // Zoom de 1,5× todavía en curso: se estira la textura, no se repinta.
        val zoomed = DocRect(200f, 300f, 866f, 1366f)
        assertFalse(DryLayer.needsRebuild(plan.rect, plan.scale, zoomed, limit, 2.4f, 10L, gesturing = true))
        assertFalse(DryLayer.needsRebuild(plan.rect, plan.scale, zoomed, limit, 2.4f, 10L, gesturing = false))
    }

    @Test fun `se repinta al salir del margen, con mucho zoom o al quedar quieto con otra escala`() {
        val visible = DocRect(0f, 0f, 1000f, 1600f)
        val plan = DryLayer.plan(visible, 1.6f, 1600, 2560, limit)
        val far = DocRect(1000f, 1300f, 2000f, 2836f)
        assertTrue(DryLayer.needsRebuild(plan.rect, plan.scale, far, limit, 1.6f, 1000L, gesturing = true))
        val zoomed = DocRect(400f, 600f, 600f, 900f)
        assertTrue(DryLayer.needsRebuild(plan.rect, plan.scale, zoomed, limit, 1.6f * 3f, 10L, gesturing = true))
        val settled = DocRect(200f, 300f, 866f, 1366f)
        assertTrue(DryLayer.needsRebuild(plan.rect, plan.scale, settled, limit, 2.4f, DryLayer.SETTLE_MS, gesturing = false))
        assertFalse(DryLayer.needsRebuild(plan.rect, plan.scale, settled, limit, 2.4f, DryLayer.SETTLE_MS, gesturing = true))
    }

    @Test fun `la escala exacta se dibuja 1 a 1`() {
        assertTrue(DryLayer.exact(1.6f, 1.6f))
        assertFalse(DryLayer.exact(1.62f, 1.6f))
        assertFalse(DryLayer.exact(1.6f, 0f))
        assertFalse(DryLayer.blurry(1.61f, 1.6f))
        assertTrue(DryLayer.blurry(1.7f, 1.6f))
        assertFalse(DryLayer.blurry(1.7f, 0f))
    }
}
