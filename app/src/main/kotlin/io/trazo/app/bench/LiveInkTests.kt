package io.trazo.app.bench

import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import io.trazo.app.ink.InkCanvasView
import io.trazo.app.ink.InkPerfListener
import io.trazo.core.Brush
import io.trazo.core.InkController
import io.trazo.core.PageState
import io.trazo.core.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.sin

/** Junta lo que mide la vista de tinta: tiempo de cada onDraw y de cada grabado de la hoja. */
internal class InkPerfCollector : InkPerfListener {
    val drawMs = ArrayList<Double>()
    val recordFullMs = ArrayList<Double>()
    val recordAppendMs = ArrayList<Double>()
    override fun onDrawNanos(nanos: Long) { drawMs += nanos / 1e6 }
    override fun onDryRecorded(nanos: Long, full: Boolean, strokes: Int) {
        (if (full) recordFullMs else recordAppendMs) += nanos / 1e6
    }
    fun clear() { drawMs.clear(); recordFullMs.clear(); recordAppendMs.clear() }
    fun writeTo(r: TestResult, prefix: String) {
        r.series("${prefix}_ondraw_ms", drawMs)
        r.series("${prefix}_dry_record_full_ms", recordFullMs)
        r.series("${prefix}_dry_record_append_ms", recordAppendMs)
    }
}

/** Espera [n] cuadros de pantalla. */
internal suspend fun awaitFrames(n: Int) = withContext(Dispatchers.Main) {
    repeat(n) {
        suspendCancellableCoroutine { cont ->
            Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) }
        }
    }
}

/**
 * Corre [onFrame] una vez por cuadro (sincronizado con la pantalla) durante [frames] cuadros, en el hilo principal.
 * Así los eventos sintéticos llegan al mismo ritmo que el S Pen.
 */
internal suspend fun perFrame(frames: Int, onFrame: (Int, Long) -> Unit) = withContext(Dispatchers.Main) {
    var i = 0
    suspendCancellableCoroutine { cont ->
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!cont.isActive) return
                if (i >= frames) { cont.resume(Unit); return }
                onFrame(i++, frameTimeNanos)
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        Choreographer.getInstance().postFrameCallback(cb)
    }
}

/**
 * Escribir con un lápiz sintético en la vista de tinta real, con una hoja de [baseStrokes] trazos, y después
 * mover con el dedo y hacer zoom. Mide cada cuadro (FrameMetrics), cada onDraw y cada grabado de la hoja.
 * Los eventos se entregan directo a la vista (no pasan por el sistema de entrada).
 */
class LiveInkTest(
    private val layout: Layout,
    private val baseStrokes: Int,
    private val mix: InkMix,
    private val incremental: Boolean,
    /** Informarle al sistema el trabajo de tinta de cada cuadro (ADPF). Apagado solo para comparar. */
    private val boost: Boolean = true,
    /** Tinta ya escrita como textura de la GPU ([InkCanvasView.rasterDryLayer]). Apagado solo para comparar. */
    private val layer: Boolean = true,
) : BenchTest(
    "ink_live_${layout.name.lowercase()}_${baseStrokes}_${mix.name.lowercase()}_${if (incremental) "inc" else "full"}" +
        (if (boost) "" else "_noboost") + (if (layer) "" else "_nolayer"),
    "Escribir en pantalla: ${layout.label}, $baseStrokes trazos, ${mix.label}, grabado ${if (incremental) "incremental" else "completo"}" +
        (if (boost) "" else ", sin aviso de CPU") + (if (layer) "" else ", sin textura (como antes)"),
) {
    enum class Layout(val label: String) { FULL("ventana completa"), PHONE("ancho de teléfono (412 dp)") }

    override val approxSeconds = 35

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val host = ctx.host ?: run { r.status = TestStatus.SKIPPED; r.note("Sin pantalla."); return }
        val strokesToWrite = ctx.pick(40, 20)
        val framesPerStroke = 48
        val samplesPerFrame = 2 // el S Pen informa a ~240 Hz; la pantalla va a 120 Hz
        val perf = InkPerfCollector()
        val frames = FrameCollector(host.hostWindow)
        lateinit var view: InkCanvasView
        lateinit var controller: InkController
        val dm = host.hostWindow.context.resources.displayMetrics
        val phone = minOf(dm.widthPixels, dm.heightPixels) / dm.density < 600
        withContext(Dispatchers.Main) {
            controller = InkController(page = PageState(BenchPages.strokes(baseStrokes, if (mix == InkMix.PENCIL) InkMix.PENCIL else InkMix.MIXED))).apply {
                recognitionEnabled = false
                mathEnabled = false
                scratchToErase = false
                tool = Tool.PEN
                brush = if (mix == InkMix.PENCIL) Brush.PENCIL else Brush.PEN
            }
            view = InkCanvasView(host.hostWindow.context).apply {
                this.controller = controller
                perfListener = perf
                incrementalDryLayer = incremental
                frameBoost = boost
                rasterDryLayer = layer
            }
            val (w, h) = when (layout) {
                Layout.FULL -> null to null
                Layout.PHONE -> (412 * dm.density).toInt() to (if (phone) dm.heightPixels / 2 else null)
            }
            host.showView(view, w, h)
        }
        try {
            awaitFrames(15)
            r.params["view_px"] = withContext(Dispatchers.Main) { "${view.width}x${view.height}" }
            r.params["density"] = dm.density
            r.params["refresh_hz"] = withContext(Dispatchers.Main) { view.display?.refreshRate }
            r.params["strokes_written"] = strokesToWrite
            r.params["samples_per_frame"] = samplesPerFrame
            r.params["dry_layer_texture"] = layer
            r.params["cpu_boost_requested"] = boost
            r.params["cpu_boost_supported"] = withContext(Dispatchers.Main) { view.inkBoost?.supported ?: false }

            // 1) Escribir.
            ctx.progress("${title}: escribiendo")
            val dispatchMs = ArrayList<Double>()
            val strokeEndMs = ArrayList<Double>()
            perf.clear()
            frames.start()
            for (s in 0 until strokesToWrite) {
                ctx.checkActive()
                val row = s % 14
                val x0 = 80f + (s / 14) * 280f
                val y0 = 260f + row * 68f
                var downTime = 0L
                perFrame(framesPerStroke + 1) { i, _ ->
                    val now = SystemClock.uptimeMillis()
                    val action = when (i) {
                        0 -> MotionEvent.ACTION_DOWN
                        framesPerStroke -> MotionEvent.ACTION_UP
                        else -> MotionEvent.ACTION_MOVE
                    }
                    if (i == 0) downTime = now
                    val points = (0 until if (action == MotionEvent.ACTION_MOVE) samplesPerFrame else 1).map { k ->
                        val t = ((i - 1 + (k + 1f) / samplesPerFrame) / (framesPerStroke - 1)).coerceIn(0f, 1f)
                        val dx = x0 + t * 220f
                        val dy = y0 + (sin(t * 6 * PI) * 18).toFloat()
                        view.documentToScreen(dx, dy)
                    }
                    val event = stylusEvent(downTime, now, action, points, pressure = 0.6f + 0.2f * sin(i / 6f))
                    val ms = timeMs { view.dispatchTouchEvent(event) }
                    event.recycle()
                    if (action == MotionEvent.ACTION_UP) strokeEndMs += ms else dispatchMs += ms
                }
            }
            awaitFrames(5)
            frames.stop()
            frames.writeTo(r, "write")
            perf.writeTo(r, "write")
            r.series("write_dispatch_ms", dispatchMs)
            r.series("write_pen_up_ms", strokeEndMs)
            r.metrics["page_strokes_after"] = withContext(Dispatchers.Main) { controller.page.strokes.size }
            ctx.checkActive()

            // 2) Mover con el dedo (después de que el sistema deje de ver el lápiz cerca).
            delay(700)
            ctx.progress("${title}: moviendo con el dedo")
            perf.clear()
            frames.start()
            val panFrames = ctx.pick(240, 120)
            var panDown = 0L
            val cx = withContext(Dispatchers.Main) { view.width / 2f }
            val cy = withContext(Dispatchers.Main) { view.height / 2f }
            perFrame(panFrames + 1) { i, _ ->
                val now = SystemClock.uptimeMillis()
                val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; panFrames -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
                if (i == 0) panDown = now
                val y = cy + (sin(i * 2 * PI / 120) * cy * 0.6).toFloat()
                val e = fingerEvent(panDown, now, action, cx, y)
                view.dispatchTouchEvent(e)
                e.recycle()
            }
            awaitFrames(5)
            frames.stop()
            frames.writeTo(r, "pan")
            perf.writeTo(r, "pan")
            ctx.checkActive()

            // 3) Zoom con los botones (acercar y alejar).
            ctx.progress("${title}: zoom")
            perf.clear()
            frames.start()
            val zoomFrames = ctx.pick(120, 60)
            perFrame(zoomFrames) { i, _ -> view.zoomStep(if (i < zoomFrames / 2) 1.03f else 1f / 1.03f) }
            awaitFrames(5)
            frames.stop()
            frames.writeTo(r, "zoom")
            perf.writeTo(r, "zoom")
        } finally {
            frames.stop()
            withContext(Dispatchers.Main) {
                r.metrics["cpu_boost_reports"] = view.inkBoost?.reports ?: 0
                r.metrics["cpu_boost_budget_ms"] = view.inkBoost?.budgetMs
                view.perfListener = null
                host.hideView()
            }
        }
    }

    companion object {
        fun stylusEvent(downTime: Long, eventTime: Long, action: Int, points: List<Pair<Float, Float>>, pressure: Float): MotionEvent {
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
            fun coords(p: Pair<Float, Float>) = arrayOf(MotionEvent.PointerCoords().apply {
                x = p.first; y = p.second; this.pressure = pressure; size = 0.01f
            })
            val step = 4L
            val first = points.first()
            val event = MotionEvent.obtain(
                downTime, eventTime - step * (points.size - 1), action, 1, props, coords(first),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0,
            )
            for (k in 1 until points.size) event.addBatch(eventTime - step * (points.size - 1 - k), coords(points[k]), 0)
            return event
        }

        fun fingerEvent(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float): MotionEvent {
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.05f; touchMajor = 8f; touchMinor = 8f })
            return MotionEvent.obtain(downTime, eventTime, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
    }
}

/**
 * Prueba con el S Pen de verdad: la persona escribe libremente unos segundos. Mide cuántas muestras manda el
 * lápiz por segundo, cuántas llegan juntas en cada evento, cuánto tarda el evento en llegar a la app y los cuadros.
 */
class ManualPenTest : BenchTest("pen_manual", "S Pen real: escribir 20 segundos") {
    override val approxSeconds = 30

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val host = ctx.host ?: run { r.status = TestStatus.SKIPPED; return }
        val seconds = 20
        val perf = InkPerfCollector()
        val frames = FrameCollector(host.hostWindow)
        val deliveryMs = ArrayList<Double>()
        val perEvent = ArrayList<Double>()
        val gapsMs = ArrayList<Double>()
        val pressure = ArrayList<Double>()
        var samples = 0
        var contactMs = 0L
        var downAt = 0L
        var lastEvent = 0L
        val tools = HashMap<Int, Int>()
        lateinit var view: InkCanvasView
        withContext(Dispatchers.Main) {
            val controller = InkController(page = PageState(BenchPages.strokes(400, InkMix.MIXED))).apply {
                recognitionEnabled = false
                mathEnabled = false
                scratchToErase = false
            }
            view = InkCanvasView(host.hostWindow.context).apply {
                this.controller = controller
                perfListener = perf
            }
            view.setOnTouchListener { _: View, e: MotionEvent ->
                val now = SystemClock.uptimeMillis()
                val tool = e.getToolType(0)
                tools[tool] = (tools[tool] ?: 0) + 1
                if (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER) {
                    deliveryMs += (now - e.eventTime).toDouble()
                    perEvent += (e.historySize + 1).toDouble()
                    samples += e.historySize + 1
                    pressure += e.pressure.toDouble()
                    if (lastEvent != 0L && e.actionMasked == MotionEvent.ACTION_MOVE) gapsMs += (e.eventTime - lastEvent).toDouble()
                    lastEvent = e.eventTime
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> downAt = e.eventTime
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { contactMs += e.eventTime - downAt; downAt = 0L; lastEvent = 0L }
                    }
                }
                false
            }
            host.showView(view)
        }
        try {
            awaitFrames(10)
            frames.start()
            ctx.progress("Escribí con el S Pen en la hoja (o tocá «Saltar»)")
            for (left in seconds downTo 1) {
                host.setBanner("Escribí con el S Pen sobre la hoja: quedan $left s. «Saltar» si no tenés el lápiz a mano.")
                delay(1000)
                if (host.consumeSkip()) break
                ctx.checkActive()
            }
            host.setBanner(null)
            frames.stop()
        } finally {
            frames.stop()
            withContext(Dispatchers.Main) { view.perfListener = null; host.hideView() }
        }
        if (samples == 0) {
            r.status = TestStatus.SKIPPED
            r.note("No se escribió con el lápiz.")
            return
        }
        r.series("delivery_latency_ms", deliveryMs)
        r.series("samples_per_event", perEvent)
        r.series("event_interval_ms", gapsMs)
        r.series("pressure", pressure)
        r.metrics["stylus_samples"] = samples
        r.metrics["contact_ms"] = contactMs
        r.metrics["sample_rate_hz"] = if (contactMs > 0) samples * 1000.0 / contactMs else null
        r.metrics["events_by_tool"] = tools.mapKeys { (k, _) -> toolName(k) }
        frames.writeTo(r, "pen")
        perf.writeTo(r, "pen")
        r.note("La latencia de entrega es desde que el sistema fechó el evento hasta que llegó a la app (no incluye el digitalizador ni la pantalla).")
    }

    private fun toolName(t: Int) = when (t) {
        MotionEvent.TOOL_TYPE_STYLUS -> "stylus"
        MotionEvent.TOOL_TYPE_ERASER -> "eraser"
        MotionEvent.TOOL_TYPE_FINGER -> "finger"
        MotionEvent.TOOL_TYPE_MOUSE -> "mouse"
        else -> "other$t"
    }
}
