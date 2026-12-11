package io.trazo.app.bench

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import io.trazo.app.ink.PaperColors
import io.trazo.app.ink.PaperPainter
import io.trazo.app.ink.StrokePainter
import io.trazo.core.Notebook
import io.trazo.core.Paper
import java.util.concurrent.TimeUnit

/**
 * Dibujar una hoja entera fuera de pantalla, sin la interfaz: en la CPU (bitmap), grabar la lista de dibujo de la
 * GPU (lo que hace la app al soltar un trazo) y pintarla en la GPU de verdad (HardwareRenderer a una imagen).
 * Separa el costo de la tinta del resto de la app.
 */
class InkOffscreenTest : BenchTest("ink_offscreen", "Tinta fuera de pantalla: CPU, grabado y GPU") {
    override val approxSeconds = 90

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val counts = ctx.pick(listOf(200, 1000, 3000), listOf(200, 1500))
        val mixes = ctx.pick(InkMix.entries.toList(), listOf(InkMix.PEN, InkMix.MIXED))
        val w = 1440
        val h = (w * Notebook.PAGE_HEIGHT / Notebook.PAGE_WIDTH).toInt()
        val scale = w / Notebook.PAGE_WIDTH
        r.params["bitmap"] = "${w}x$h"
        r.params["counts"] = counts
        r.params["mixes"] = mixes.map { it.name }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val reps = ctx.pick(8, 4)
        try {
            for (mix in mixes) for (n in counts) {
                ctx.checkActive()
                ctx.progress("Tinta fuera de pantalla: $n trazos, ${mix.label}")
                val strokes = BenchPages.strokes(n, mix)
                val key = "${mix.name.lowercase()}_$n"
                val canvas = Canvas(bitmap)
                r.series("cpu_raster_${key}_ms", DoubleArray(reps) {
                    timeMs {
                        canvas.save()
                        canvas.scale(scale, scale)
                        PaperPainter.draw(canvas, Paper.LINES, colors = PaperColors.LIGHT)
                        StrokePainter.drawAll(canvas, strokes)
                        canvas.restore()
                    }
                })
                if (Build.VERSION.SDK_INT >= 29) gpu(ctx, r, key, strokes, w, h, scale, reps)
            }
        } finally {
            bitmap.recycle()
        }
        if (Build.VERSION.SDK_INT < 29) r.note("Android 9 o anterior: sin medición de GPU.")
    }

    @androidx.annotation.RequiresApi(29)
    private fun gpu(ctx: BenchContext, r: TestResult, key: String, strokes: List<io.trazo.core.InkStroke>, w: Int, h: Int, scale: Float, reps: Int) {
        val page = RenderNode("bench-page").apply { setPosition(0, 0, w, h) }
        r.series("record_${key}_ms", DoubleArray(reps) {
            timeMs {
                val c = page.beginRecording()
                try {
                    c.scale(scale, scale)
                    PaperPainter.draw(c, Paper.LINES, colors = PaperColors.LIGHT)
                    StrokePainter.drawAll(c, strokes)
                } finally {
                    page.endRecording()
                }
            }
        })
        val thread = HandlerThread("bench-gpu").apply { start() }
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3,
            HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(thread.looper))
        val root = RenderNode("bench-root").apply { setPosition(0, 0, w, h) }
        val renderer = HardwareRenderer().apply {
            setContentRoot(root)
            setSurface(reader.surface)
        }
        try {
            val frames = DoubleArray(reps * 3) { i ->
                // Cada cuadro cambia un poco la raíz: la GPU vuelve a pintar toda la hoja.
                val rc = root.beginRecording()
                try {
                    rc.translate((i % 2).toFloat(), 0f)
                    rc.drawRenderNode(page)
                } finally {
                    root.endRecording()
                }
                timeMs {
                    renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                }
            }
            r.series("gpu_frame_${key}_ms", frames)
        } catch (failure: Throwable) {
            r.note("GPU $key: ${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            renderer.destroy()
            reader.close()
            page.discardDisplayList()
            root.discardDisplayList()
            thread.quitSafely()
            thread.join(TimeUnit.SECONDS.toMillis(2))
        }
    }
}
