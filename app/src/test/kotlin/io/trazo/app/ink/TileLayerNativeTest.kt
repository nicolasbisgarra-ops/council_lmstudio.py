package io.trazo.app.ink

import android.app.Application
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import io.trazo.app.image.ImagePainter
import io.trazo.core.Brush
import io.trazo.core.IdGenerator
import io.trazo.core.InkController
import io.trazo.core.InkPoint
import io.trazo.core.InkStroke
import io.trazo.core.PageImage
import io.trazo.core.PageState
import io.trazo.core.Paper
import io.trazo.core.PointerKind
import io.trazo.core.Tool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlin.math.sin

/** La hoja por mosaicos se ve igual que grabada entera (dibujadas por la GPU de Robolectric, píxel a píxel). */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TileLayerNativeTest {
    private val w = 1000
    private val h = 900
    private val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
    private val renderer = HardwareRenderer().apply { setSurface(reader.surface) }
    private val root = RenderNode("root").apply { setPosition(0, 0, w, h) }

    @After fun close() {
        renderer.destroy()
        reader.close()
        ImagePainter.dir = null
    }

    private fun render(view: InkCanvasView): Bitmap {
        val canvas = root.beginRecording()
        assertTrue(canvas.isHardwareAccelerated)
        view.draw(canvas)
        root.endRecording()
        renderer.setContentRoot(root)
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = checkNotNull(reader.acquireNextImage())
        val plane = image.planes[0]
        val wide = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
        wide.copyPixelsFromBuffer(plane.buffer)
        image.close()
        return Bitmap.createBitmap(wide, 0, 0, w, h)
    }

    /** Píxeles con algún canal distinto en más de [TOLERANCE]. */
    private fun different(a: Bitmap, b: Bitmap): Int {
        val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }
        val pb = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        return pa.indices.count { i ->
            (0..24 step 8).any { abs((pa[i] ushr it and 0xFF) - (pb[i] ushr it and 0xFF)) > TOLERANCE }
        }
    }

    private fun strokes(): List<InkStroke> = (0 until 60).map { i ->
        val brush = Brush.entries[i % Brush.entries.size]
        val x = (i % 6) * 150f + 20f
        val y = (i / 6) * 85f + 30f
        InkStroke(
            "s$i", (0..30).map { InkPoint(x + it * 7f, y + sin(it / 3f) * 25f, 0.2f + it / 40f) },
            color = if (brush == Brush.HIGHLIGHTER) 0x66FFD54F else 0xFF203050.toInt(),
            width = if (brush == Brush.HIGHLIGHTER) 22f else 5f, brush = brush,
        )
    }

    private fun image(): PageImage {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "img").apply { mkdirs() }
        val name = "a".repeat(64) + ".png"
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF66AA66.toInt()) }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ImagePainter.dir = dir
        return PageImage("img", name, 180f, 180f, 520f, 520f)
    }

    private fun view(c: InkController) = InkCanvasView(RuntimeEnvironment.getApplication()).apply {
        controller = c
        paper = Paper.GRID
        hapticsEnabled = false
        layout(0, 0, w, h)
    }

    private fun InkCanvasView.look(scale: Float, tx: Float, ty: Float) {
        viewport.scale = scale; viewport.tx = tx; viewport.ty = ty
        viewport = viewport
    }

    private fun controller(extra: List<PageImage> = emptyList()) = InkController(
        page = PageState(strokes(), initialImages = extra), ids = IdGenerator.sequential("t"),
    ).apply { mathEnabled = false; recognitionEnabled = false; scratchToErase = false }

    /** Dibuja hasta que no quede trabajo de fondo y compara con la hoja grabada entera. */
    private fun assertSameAsWholePage(view: InkCanvasView, what: String) {
        repeat(3) { render(view) }
        val tiled = render(view)
        view.rasterDryLayer = false
        val whole = render(view)
        view.rasterDryLayer = true
        val n = different(tiled, whole)
        assertTrue("$what: $n píxeles distintos", n <= w * h / 2000)
    }

    @Test fun `mosaicos y hoja entera coinciden con zoom 1 y con zoom no entero`() {
        val view = view(controller(listOf(image())))
        view.look(1f, 0f, 0f)
        assertSameAsWholePage(view, "zoom 1")
        view.rasterDryLayer = false
        view.rasterDryLayer = true
        view.look(1.6180339f, -137f, -61f)
        assertSameAsWholePage(view, "zoom 1,618")
    }

    @Test fun `tras hacer zoom y quedar quieto los mosaicos quedan nitidos`() {
        val view = view(controller())
        var full = 0
        view.perfListener = object : InkPerfListener {
            override fun onDrawNanos(nanos: Long) = Unit
            override fun onDryRecorded(nanos: Long, full_: Boolean, strokes: Int) { if (full_) full++ }
        }
        view.look(1f, 0f, 0f)
        render(view)
        view.look(1.37f, -40f, -20f)
        val stretched = render(view)
        assertEquals("mover o hacer zoom no regraba", 1, full)
        ShadowSystemClock.advanceBy(Duration.ofMillis(DryLayer.SETTLE_MS + 10))
        // De a pocos mosaicos por cuadro.
        repeat(20) { render(view) }
        assertEquals(2, full)
        assertTrue(different(stretched, render(view)) > 0)
        view.perfListener = null
        assertSameAsWholePage(view, "después del zoom")
    }

    @Test fun `al alejar de golpe no aparecen huecos en la hoja`() {
        val view = view(controller())
        view.look(1.5f, 0f, 0f)
        render(view)
        // Alejado hasta ver zonas que no tenían mosaicos: el primer cuadro ya muestra la hoja entera.
        for (scale in floatArrayOf(1.1f, 0.6f, 0.35f)) {
            view.look(scale, 100f, 20f)
            val shot = render(view)
            val desk = view.paperColors.desk
            for (y in 40 until minOf(h, (20 + 1400 * scale).toInt()) step 37) {
                for (x in 120 until minOf(w, (100 + 980 * scale).toInt()) step 41) {
                    assertTrue("hueco en $x,$y a $scale", shot.getPixel(x, y) != desk)
                }
            }
        }
    }

    @Test fun `escribir borrar y arrastrar regraban solo lo tocado y se ven igual`() {
        val c = controller()
        val view = view(c)
        var partial = 0
        var full = 0
        view.perfListener = object : InkPerfListener {
            override fun onDrawNanos(nanos: Long) = Unit
            override fun onDryRecorded(nanos: Long, full_: Boolean, strokes: Int) { if (full_) full++ else partial++ }
        }
        view.look(1f, 0f, 0f)
        render(view)
        c.penDown(300f, 600f, 0.6f, 0L, PointerKind.STYLUS)
        c.penMove(520f, 700f, 0.6f, 20L)
        c.penUp(700f, 620f, 0.6f, 40L)
        render(view)
        assertEquals(1, full)
        assertEquals(1, partial)
        assertSameAsWholePage(view, "trazo nuevo")
        c.undo()
        assertSameAsWholePage(view, "deshacer")

        c.tool = Tool.LASSO
        c.select(listOf("s0", "s1", "s4", "s7"))
        val b = c.selectionBounds!!
        c.penDown(b.left + 30f, b.top + 30f, 0.6f, 1000L, PointerKind.STYLUS)
        c.penMove(b.left + 230f, b.top + 130f, 0.6f, 1020L)
        assertEquals(4, c.draggingIds.size)
        // La selección arrastrada (matriz sobre los originales) contra los trazos ya movidos.
        assertSameAsWholePage(view, "arrastrando")
        c.penUp(b.left + 230f, b.top + 130f, 0.6f, 1040L)
        assertEquals(b.left + 200f, c.selectionBounds!!.left, 0.01f)
        assertSameAsWholePage(view, "soltado")
    }

    private companion object {
        const val TOLERANCE = 12
    }
}
