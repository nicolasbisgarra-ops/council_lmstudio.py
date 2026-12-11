package io.trazo.app.bench

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window

/**
 * Tiempos de cada cuadro que informa Android (FrameMetrics): total, entrada, dibujo, sincronización,
 * envío a la GPU, intercambio y, en Android 12+, cuánto tardó la GPU y el plazo del cuadro (para contar tirones).
 */
class FrameCollector(private val window: Window) : Window.OnFrameMetricsAvailableListener {
    private val lock = Any()
    private val cols = linkedMapOf<String, ArrayList<Double>>()
    private var thread: HandlerThread? = null
    private var missed = 0
    private var jank = 0
    @Volatile private var active = false

    fun start() {
        synchronized(lock) { cols.clear(); missed = 0; jank = 0 }
        val t = HandlerThread("bench-frames").apply { start() }
        thread = t
        active = true
        window.addOnFrameMetricsAvailableListener(this, Handler(t.looper))
    }

    fun stop() {
        active = false
        runCatching { window.removeOnFrameMetricsAvailableListener(this) }
        thread?.quitSafely()
        thread = null
    }

    override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropCount: Int) {
        if (!active) return
        fun ms(id: Int) = metrics.getMetric(id) / 1e6
        synchronized(lock) {
            missed += dropCount
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return
            add("total", ms(FrameMetrics.TOTAL_DURATION))
            add("input", ms(FrameMetrics.INPUT_HANDLING_DURATION))
            add("animation", ms(FrameMetrics.ANIMATION_DURATION))
            add("layout", ms(FrameMetrics.LAYOUT_MEASURE_DURATION))
            add("draw", ms(FrameMetrics.DRAW_DURATION))
            add("sync", ms(FrameMetrics.SYNC_DURATION))
            add("command_issue", ms(FrameMetrics.COMMAND_ISSUE_DURATION))
            add("swap", ms(FrameMetrics.SWAP_BUFFERS_DURATION))
            if (Build.VERSION.SDK_INT >= 31) {
                add("gpu", ms(FrameMetrics.GPU_DURATION))
                val deadline = ms(FrameMetrics.DEADLINE)
                add("deadline", deadline)
                if (ms(FrameMetrics.TOTAL_DURATION) > deadline && deadline > 0) jank++
            }
        }
    }

    private fun add(name: String, v: Double) { cols.getOrPut(name) { ArrayList() } += v }

    /** Guarda las series con el prefijo dado y la cuenta de cuadros tarde. */
    fun writeTo(r: TestResult, prefix: String) {
        synchronized(lock) {
            for ((name, values) in cols) {
                // El plazo es casi constante: solo su resumen, sin muestras crudas.
                if (name == "deadline") r.metrics["${prefix}_frame_deadline_ms"] = Stats.of(values.toDoubleArray())
                else r.series("${prefix}_frame_${name}_ms", values)
            }
            val frames = cols["total"]?.size ?: 0
            r.metrics["${prefix}_frames"] = frames
            r.metrics["${prefix}_frames_late"] = if (Build.VERSION.SDK_INT >= 31) jank else null
            r.metrics["${prefix}_frames_late_pct"] = if (Build.VERSION.SDK_INT >= 31 && frames > 0) jank * 100.0 / frames else null
            r.metrics["${prefix}_metrics_dropped"] = missed
        }
    }
}
