package io.trazo.app.perf

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import android.view.Display

/**
 * Sesión ADPF (Android 12+) para el trabajo de tinta del hilo de la interfaz mientras el lápiz o el dedo
 * están apoyados: en cada cuadro le informa al sistema cuánto tardaron el toque y el dibujo, contra un
 * presupuesto de un tercio del cuadro (el resto es del hilo que pinta y de la pantalla). Si se pasa, el
 * sistema sube la frecuencia o lo lleva a un núcleo grande; si sobra, puede ahorrar. Sin contacto no informa
 * nada y la sesión queda quieta. Se crea en el hilo de la interfaz.
 */
class InkFrameBoost(context: Context, display: Display?) {
    private val budgetNs: Long = budgetFor(display)
    private val session: PerformanceHintManager.Session? = create(context, budgetNs)
    private var active = false
    private var pendingTouchNs = 0L

    /** ¿El equipo aceptó la sesión? (La prueba de rendimiento lo informa.) */
    val supported: Boolean get() = session != null

    /** Cuadros informados al sistema (para la prueba de rendimiento). */
    var reports = 0
        private set

    val budgetMs: Double get() = budgetNs / 1e6

    fun contactStarted() { active = true }

    fun contactEnded() { active = false }

    /** Tiempo que llevó atender un evento de toque. */
    fun touchHandled(nanos: Long) {
        if (active || pendingTouchNs > 0) pendingTouchNs += nanos
    }

    /** Tiempo de onDraw: se suma al toque pendiente y se informa como el trabajo de este cuadro. */
    fun frameDrawn(drawNanos: Long) {
        val s = session ?: return
        if (!active && pendingTouchNs == 0L) return
        val total = drawNanos + pendingTouchNs
        pendingTouchNs = 0L
        if (total <= 0 || Build.VERSION.SDK_INT < 31) return
        runCatching { s.reportActualWorkDuration(total) }.onSuccess { reports++ }
    }

    fun close() {
        if (Build.VERSION.SDK_INT >= 31) runCatching { session?.close() }
    }

    private companion object {
        fun budgetFor(display: Display?): Long {
            val hz = display?.refreshRate?.takeIf { it > 1f } ?: 60f
            return (1_000_000_000L / hz / 3f).toLong()
        }

        fun create(context: Context, budgetNs: Long): PerformanceHintManager.Session? {
            if (Build.VERSION.SDK_INT < 31) return null
            return runCatching {
                val manager = context.getSystemService(PerformanceHintManager::class.java) ?: return null
                manager.createHintSession(intArrayOf(Process.myTid()), budgetNs)
            }.getOrNull()
        }
    }
}
