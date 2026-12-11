package io.trazo.app.bench

import io.trazo.app.perf.DeviceProfile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Núcleo de cálculo: mezcla enteros y coma flotante sobre un bloque chico (cabe en la caché L1/L2). */
internal object CpuKernel {
    fun work(rounds: Int, buf: FloatArray): Long {
        var h = 0x9E3779B97F4A7C15uL.toLong()
        var acc = 0f
        repeat(rounds) { r ->
            for (i in buf.indices) {
                h = (h xor (h ushr 31)) * -0x40a7b892e31b1a47L + i
                val v = buf[i] * 1.0001f + 0.5f
                buf[i] = if (v > 1e6f) v * 1e-6f else v
                acc += buf[i] * 0.999f
            }
            h += r
        }
        return h xor acc.toRawBits().toLong()
    }

    /** Multiplicación de matrices float n×n en filas [from, to): FLOPs = 2·n³ en total. */
    fun matmul(a: FloatArray, b: FloatArray, c: FloatArray, n: Int, from: Int = 0, to: Int = n) {
        for (i in from until to) {
            val ci = i * n
            for (k in 0 until n) {
                val aik = a[i * n + k]
                val bk = k * n
                for (j in 0 until n) c[ci + j] += aik * b[bk + j]
            }
        }
    }
}

@Volatile private var sink: Long = 0

/** CPU: un hilo, escalado de 1 a todos los hilos, multiplicación de matrices y memoria (ancho de banda y latencia). */
class CpuTest : BenchTest("cpu", "Procesador y memoria") {
    override val approxSeconds = 60

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val profile = DeviceProfile.current()
        val cores = Runtime.getRuntime().availableProcessors()
        val buf = FloatArray(16 * 1024) { it * 0.001f }
        // Calentar el JIT antes de medir.
        repeat(5) { sink += CpuKernel.work(4, buf) }

        ctx.progress("CPU: un hilo")
        val rounds = 40
        val single = DoubleArray(ctx.pick(12, 6)) {
            val ms = timeMs { sink += CpuKernel.work(rounds, buf) }
            rounds * buf.size / ms / 1000.0 // millones de elementos por segundo
        }
        r.series("single_thread_melem_s", single)
        ctx.checkActive()

        ctx.progress("CPU: escalado por hilos")
        val threadCounts = (listOf(1, 2, 3, 4, 6, 8, cores) + profile.recommendedLlamaThreads()).filter { it in 1..cores }.distinct().sorted()
        val windowMs = ctx.pick(2000L, 900L)
        val scaling = linkedMapOf<String, Any?>()
        var oneThread = Double.NaN
        for (t in threadCounts) {
            ctx.checkActive()
            val rate = parallelRate(t, windowMs)
            if (t == 1) oneThread = rate
            scaling["$t"] = linkedMapOf("melem_s" to rate, "per_thread" to rate / t, "speedup" to rate / oneThread)
        }
        r.metrics["thread_scaling"] = scaling
        r.params["thread_counts"] = threadCounts

        ctx.progress("CPU: matrices")
        val n = 256
        val rndA = Random(1)
        val a = FloatArray(n * n) { rndA.nextFloat() }
        val b = FloatArray(n * n) { (it % 7) * 0.1f }
        val gflops1 = DoubleArray(ctx.pick(6, 3)) {
            val c = FloatArray(n * n)
            val ms = timeMs { CpuKernel.matmul(a, b, c, n) }
            sink += c[it].toRawBits()
            2.0 * n * n * n / (ms / 1000.0) / 1e9
        }
        r.series("matmul256_1t_gflops", gflops1)
        val all = profile.recommendedLlamaThreads()
        val gflopsN = DoubleArray(ctx.pick(6, 3)) {
            val c = FloatArray(n * n)
            val ms = timeMs {
                val latch = CountDownLatch(all)
                val chunk = (n + all - 1) / all
                repeat(all) { t -> Thread { CpuKernel.matmul(a, b, c, n, t * chunk, minOf(n, (t + 1) * chunk)); latch.countDown() }.start() }
                latch.await()
            }
            2.0 * n * n * n / (ms / 1000.0) / 1e9
        }
        r.series("matmul256_${all}t_gflops", gflopsN)
        ctx.checkActive()

        ctx.progress("Memoria: ancho de banda")
        val words = 8 * 1024 * 1024 // 64 MB
        val src = LongArray(words) { it.toLong() }
        val dst = LongArray(words)
        val copy = DoubleArray(ctx.pick(10, 5)) {
            val ms = timeMs { System.arraycopy(src, 0, dst, 0, words) }
            // Lee 64 MB y escribe 64 MB.
            2.0 * words * 8 / (ms / 1000.0) / 1e9
        }
        r.series("memcopy_64mb_gbs", copy)
        ctx.checkActive()

        ctx.progress("Memoria: latencia")
        val chase = IntArray(words) // 32 MB de índices: más grande que la caché
        val order = IntArray(words) { it }
        val rnd = Random(3)
        for (i in words - 1 downTo 1) { val j = rnd.nextInt(i + 1); val tmp = order[i]; order[i] = order[j]; order[j] = tmp }
        for (i in 0 until words - 1) chase[order[i]] = order[i + 1]
        chase[order[words - 1]] = order[0]
        val steps = 2_000_000
        val latency = DoubleArray(ctx.pick(5, 3)) {
            var p = order[0]
            val ms = timeMs { repeat(steps) { p = chase[p] } }
            sink += p
            ms * 1e6 / steps
        }
        r.series("random_access_ns", latency)
        sink += dst[words / 2]
    }

    private fun parallelRate(threads: Int, windowMs: Long): Double {
        val total = AtomicLong()
        val latch = CountDownLatch(threads)
        val stopAt = System.nanoTime() + windowMs * 1_000_000
        val started = System.nanoTime()
        repeat(threads) {
            Thread {
                val buf = FloatArray(16 * 1024) { i -> i * 0.001f }
                var done = 0L
                while (System.nanoTime() < stopAt) {
                    sink += CpuKernel.work(4, buf)
                    done += 4L * buf.size
                }
                total.addAndGet(done)
                latch.countDown()
            }.apply { priority = Thread.MAX_PRIORITY }.start()
        }
        latch.await()
        val ms = (System.nanoTime() - started) / 1e6
        return total.get() / ms / 1000.0
    }

    companion object {
        /** Carga sostenida en todos los núcleos durante [ms]; devuelve millones de elementos/s cada [windowMs]. */
        fun sustained(threads: Int, ms: Long, windowMs: Long, isActive: () -> Boolean): DoubleArray {
            val counters = Array(threads) { AtomicLong() }
            val stopAt = System.nanoTime() + ms * 1_000_000
            val workers = List(threads) { t ->
                Thread {
                    val buf = FloatArray(16 * 1024) { i -> i * 0.001f }
                    while (System.nanoTime() < stopAt && isActive()) {
                        sink += CpuKernel.work(4, buf)
                        counters[t].addAndGet(4L * buf.size)
                    }
                }.apply { start() }
            }
            val windows = ArrayList<Double>()
            var last = 0L
            var lastAt = System.nanoTime()
            while (System.nanoTime() < stopAt && isActive()) {
                Thread.sleep(windowMs)
                val now = counters.sumOf { it.get() }
                val at = System.nanoTime()
                windows += (now - last) / ((at - lastAt) / 1e6) / 1000.0
                last = now
                lastAt = at
            }
            workers.forEach { it.join() }
            return windows.toDoubleArray()
        }
    }
}
