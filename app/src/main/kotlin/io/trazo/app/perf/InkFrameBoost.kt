package io.trazo.app.perf

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import android.view.Display

/**
 * Aviso al sistema (ADPF, Android 13+) de que empieza a llegar trabajo al hilo de la interfaz: al apoyar el
 * lápiz o el dedo, el sistema sube la frecuencia o pasa el hilo a un núcleo grande antes de que se note en
 * el trazo. No informa tiempos (onDraw es solo una parte del cuadro y el sistema podría bajar la
 * frecuencia); solo pide el empujón al empezar el contacto. Se crea en el hilo de la interfaz.
 */
class InkFrameBoost(context: Context, display: Display?) {
    private val session: PerformanceHintManager.Session? = create(context, display)

    /** ¿El equipo aceptó la sesión? (La prueba de rendimiento lo informa.) */
    val supported: Boolean get() = session != null

    var hintsSent = 0
        private set

    fun contactStarted() {
        val s = session ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { s.sendHint(PerformanceHintManager.Session.CPU_LOAD_UP) }.onSuccess { hintsSent++ }
        }
    }

    fun close() {
        if (Build.VERSION.SDK_INT >= 31) runCatching { session?.close() }
    }

    private companion object {
        fun create(context: Context, display: Display?): PerformanceHintManager.Session? {
            if (Build.VERSION.SDK_INT < 33) return null
            return runCatching {
                val manager = context.getSystemService(PerformanceHintManager::class.java) ?: return null
                val hz = display?.refreshRate?.takeIf { it > 1f } ?: 60f
                manager.createHintSession(intArrayOf(Process.myTid()), (1_000_000_000L / hz).toLong())
            }.getOrNull()
        }
    }
}
