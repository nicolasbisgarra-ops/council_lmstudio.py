package io.trazo.app.perf

/**
 * Acceso nativo a la ubicación de hilos (qué núcleos puede usar el hilo actual) y a mediciones finas de
 * caché y memoria para la prueba de rendimiento. Si `libtrazo_perf.so` no carga, [available] es false y
 * todo devuelve un valor neutro: la app sigue igual, sin fijar hilos.
 */
object NativePerf {
    val available: Boolean = runCatching { System.loadLibrary("trazo_perf") }.isSuccess

    /** Limita el hilo actual a [cpus]. false si no se pudo (núcleo fuera del cpuset de la app, por ejemplo). */
    fun pin(cpus: IntArray): Boolean = available && cpus.isNotEmpty() && nativePin(cpus)

    /** Núcleos que puede usar el hilo actual (vacío si no se sabe). */
    fun affinity(): IntArray = if (available) nativeAffinity() ?: IntArray(0) else IntArray(0)

    /** Núcleo donde corre el hilo actual ahora (-1 si no se sabe). */
    fun currentCpu(): Int = if (available) nativeCurrentCpu() else -1

    /**
     * Corre [block] con el hilo actual limitado a [cpus] y después deja el hilo como estaba. Si [cpus] está
     * vacío o no se puede fijar, corre igual, sin fijar.
     */
    inline fun <T> pinned(cpus: IntArray?, block: () -> T): T {
        val before = if (cpus != null && cpus.isNotEmpty()) affinity() else IntArray(0)
        val ok = cpus != null && before.isNotEmpty() && pin(cpus)
        try {
            return block()
        } finally {
            if (ok) pin(before)
        }
    }

    /** ns por acceso recorriendo [bytes] en orden aleatorio (-1 si falla). */
    fun chaseNs(bytes: Long, steps: Long): Double = if (available) nativeChaseNs(bytes, steps) else -1.0

    /** GB/s con un hilo fijado en cada núcleo de [cpus] (un hilo sin fijar si está vacío). */
    fun bandwidthGBs(cpus: IntArray, bytesPerThread: Long, reps: Int, kind: Kind): Double =
        if (available) nativeBandwidthGBs(cpus, bytesPerThread, reps, kind.ordinal) else -1.0

    /** ns de un viaje de ida entre [a] y [b] por una línea de caché compartida (-1 si no se pudo fijar). */
    fun pingPongNs(a: Int, b: Int, iterations: Int): Double = if (available) nativePingPongNs(a, b, iterations) else -1.0

    enum class Kind { READ, WRITE, COPY }

    @JvmStatic private external fun nativePin(cpus: IntArray): Boolean
    @JvmStatic private external fun nativeAffinity(): IntArray?
    @JvmStatic private external fun nativeCurrentCpu(): Int
    @JvmStatic private external fun nativeChaseNs(bytes: Long, steps: Long): Double
    @JvmStatic private external fun nativeBandwidthGBs(cpus: IntArray, bytesPerThread: Long, reps: Int, kind: Int): Double
    @JvmStatic private external fun nativePingPongNs(a: Int, b: Int, iterations: Int): Double
}
