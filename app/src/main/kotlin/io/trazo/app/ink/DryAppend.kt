package io.trazo.app.ink

import io.trazo.core.Brush
import io.trazo.core.InkStroke

/**
 * Cuándo la capa seca puede agregar solo los trazos nuevos en vez de regrabar toda la hoja: los trazos ya
 * grabados siguen iguales y en el mismo orden (mismos objetos), y lo nuevo es tinta común al final. Un resaltador
 * nuevo va debajo de toda la tinta, así que obliga a regrabar; borrar, deshacer o mover también.
 */
internal object DryAppend {
    /** Más trazos que esto en la cola y se regraba la hoja entera (la cola se vuelve a grabar con cada trazo). */
    const val TAIL_MAX = 48

    /**
     * true si [current] empieza con los primeros [baseCount] trazos de [base] (los mismos objetos) y lo que sigue
     * —como mucho [TAIL_MAX] trazos— no tiene resaltador.
     */
    fun canAppend(base: Array<InkStroke?>, baseCount: Int, current: List<InkStroke>): Boolean {
        if (baseCount < 0 || baseCount > base.size || current.size < baseCount) return false
        if (current.size - baseCount > TAIL_MAX) return false
        for (i in 0 until baseCount) if (current[i] !== base[i]) return false
        for (i in baseCount until current.size) if (current[i].brush == Brush.HIGHLIGHTER) return false
        return true
    }
}

/** Para la prueba de rendimiento: cuánto tarda cada cuadro y cada grabado de la hoja. */
interface InkPerfListener {
    fun onDrawNanos(nanos: Long)
    /** [full]: toda la hoja (true) o solo los trazos nuevos (false); [strokes]: cuántos se grabaron. */
    fun onDryRecorded(nanos: Long, full: Boolean, strokes: Int)
}
