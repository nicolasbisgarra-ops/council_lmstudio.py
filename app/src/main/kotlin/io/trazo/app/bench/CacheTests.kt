package io.trazo.app.bench

import io.trazo.app.perf.ChipReference
import io.trazo.app.perf.CpuTopology
import io.trazo.app.perf.DeviceProfile
import io.trazo.app.perf.NativePerf
import java.io.File
import kotlin.random.Random

@Volatile private var cacheSink: Long = 0

/**
 * Arquitectura medida en el equipo: qué núcleo es cada uno, qué cachés informa el kernel, la latencia de la
 * memoria por tamaño en cada clúster (muestra los escalones de L1, L2, L3, la caché del sistema y la RAM),
 * el ancho de banda por clúster y con todos los núcleos, la latencia entre núcleos y el cálculo de un hilo
 * fijado en cada clúster. Sirve para decidir dónde poner cada hilo y qué tamaños de datos convienen.
 */
class CacheTopologyTest : BenchTest("cpu_topology", "Núcleos, cachés y memoria") {
    override val approxSeconds = 70

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val profile = DeviceProfile.current()
        val topo = CpuTopology.read()
        r.metrics["native_probe"] = NativePerf.available
        r.metrics["cores"] = topo.cores.map { linkedMapOf("cpu" to it.cpu, "part" to it.partHex, "name" to it.name, "max_khz" to it.maxKhz) }
        r.metrics["caches_kernel"] = topo.uniqueCaches.map { it.toJson() }
        r.metrics["last_level_cache_kb_kernel"] = topo.lastLevelBytes?.let { it / 1024 }
        r.metrics["reference"] = ChipReference.of(profile.family)?.let {
            linkedMapOf(
                "cores" to it.cores, "l2_per_core" to it.l2PerCore, "l3_kb" to it.l3Kb, "slc_kb" to it.slcKb,
                "ram" to it.ram, "gpu" to it.gpu, "npu" to it.npu, "notes" to it.notes,
            )
        }
        r.metrics["app_affinity"] = NativePerf.affinity()
        r.metrics["app_cpuset"] = runCatching { File("/proc/self/cpuset").readText().trim() }.getOrNull()
        r.metrics["placement_for_ai"] = (1..profile.cores).associate { "$it" to profile.cpusForThreads(it) }
        if (!NativePerf.available) {
            r.status = TestStatus.SKIPPED
            r.error = "No cargó libtrazo_perf.so: sin mediciones finas."
            return
        }
        val clusters = profile.clusters.ifEmpty { listOf(io.trazo.app.perf.CpuCluster((0 until profile.cores).toList(), 0, null)) }
        val reps = clusters.map { it.cores.first() }
        r.params["cluster_representatives"] = reps

        // 1. Latencia por tamaño en cada clúster.
        val sizesKb = if (ctx.quick) {
            listOf(16, 48, 128, 384, 1024, 3072, 8192, 16384, 65536)
        } else {
            listOf(4, 8, 16, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536, 2048, 3072, 4096, 6144, 8192, 12288, 16384, 24576, 32768, 65536, 131072)
        }
        r.params["latency_sizes_kb"] = sizesKb
        val steps = ctx.pick(2_000_000L, 1_000_000L)
        val curves = linkedMapOf<String, Any?>()
        for ((i, cpu) in reps.withIndex()) {
            ctx.checkActive()
            ctx.progress("Caché: latencia en el núcleo $cpu")
            val curve = NativePerf.pinned(intArrayOf(cpu)) {
                DoubleArray(sizesKb.size) { k ->
                    val runs = DoubleArray(3) { NativePerf.chaseNs(sizesKb[k] * 1024L, steps) }
                    runs.sorted()[1]
                }
            }
            r.samples["latency_ns_cpu$cpu"] = curve
            curves["cpu$cpu"] = linkedMapOf(
                "cluster" to i,
                "max_khz" to clusters[i].maxKhz,
                "by_kb" to sizesKb.indices.associate { sizesKb[it].toString() to curve[it] },
                "steps_estimated_kb" to latencySteps(sizesKb, curve),
            )
        }
        r.metrics["latency_ns"] = curves

        // 2. Ancho de banda: un hilo por clúster (caché L2 y RAM) y todos los núcleos juntos.
        ctx.checkActive()
        ctx.progress("Memoria: ancho de banda por clúster")
        val bw = linkedMapOf<String, Any?>()
        val dramBytes = 64L * 1024 * 1024
        val reps1 = ctx.pick(4, 2)
        for (cpu in reps) {
            ctx.checkActive()
            bw["cpu$cpu"] = linkedMapOf(
                "read_256kb_gbs" to NativePerf.bandwidthGBs(intArrayOf(cpu), 256L * 1024, 400, NativePerf.Kind.READ),
                "read_4mb_gbs" to NativePerf.bandwidthGBs(intArrayOf(cpu), 4L * 1024 * 1024, 40, NativePerf.Kind.READ),
                "read_64mb_gbs" to NativePerf.bandwidthGBs(intArrayOf(cpu), dramBytes, reps1, NativePerf.Kind.READ),
                "write_64mb_gbs" to NativePerf.bandwidthGBs(intArrayOf(cpu), dramBytes, reps1, NativePerf.Kind.WRITE),
                "copy_64mb_gbs" to NativePerf.bandwidthGBs(intArrayOf(cpu), dramBytes, reps1, NativePerf.Kind.COPY),
            )
        }
        ctx.progress("Memoria: ancho de banda con varios núcleos")
        val perThread = 16L * 1024 * 1024
        val groups = linkedMapOf(
            "ai_cores" to (profile.cpusForThreads(profile.recommendedLlamaThreads()) ?: IntArray(0)),
            "all_cores" to (0 until profile.cores).toList().toIntArray(),
        )
        clusters.forEachIndexed { i, c -> groups["cluster$i"] = c.cores.toIntArray() }
        for ((name, cpus) in groups) {
            if (cpus.isEmpty()) continue
            ctx.checkActive()
            bw[name] = linkedMapOf(
                "cpus" to cpus,
                "read_gbs" to NativePerf.bandwidthGBs(cpus, perThread, ctx.pick(6, 3), NativePerf.Kind.READ),
                "copy_gbs" to NativePerf.bandwidthGBs(cpus, perThread, ctx.pick(4, 2), NativePerf.Kind.COPY),
            )
        }
        r.metrics["bandwidth"] = bw

        // 3. Latencia entre núcleos: dentro de un clúster y entre clústeres.
        ctx.checkActive()
        ctx.progress("Núcleos: latencia entre núcleos")
        val pairs = buildList {
            for (i in reps.indices) for (j in i + 1 until reps.size) add(reps[i] to reps[j])
            clusters.filter { it.size >= 2 }.forEach { add(it.cores[0] to it.cores[1]) }
        }.distinct()
        r.metrics["core_to_core_ns"] = pairs.associate { (a, b) -> "$a-$b" to NativePerf.pingPongNs(a, b, ctx.pick(200_000, 80_000)) }

        // 4. Cálculo de un hilo fijado en cada clúster (el mismo núcleo de cálculo que la prueba de CPU).
        ctx.checkActive()
        ctx.progress("Núcleos: cálculo por clúster")
        val buf = FloatArray(16 * 1024) { it * 0.001f }
        val n = 192
        val rnd = Random(5)
        val a = FloatArray(n * n) { rnd.nextFloat() }
        val b = FloatArray(n * n) { (it % 5) * 0.2f }
        val compute = linkedMapOf<String, Any?>()
        for (cpu in reps) {
            ctx.checkActive()
            val result = NativePerf.pinned(intArrayOf(cpu)) {
                repeat(3) { cacheSink += CpuKernel.work(4, buf) }
                val melem = DoubleArray(ctx.pick(6, 3)) {
                    val ms = timeMs { cacheSink += CpuKernel.work(30, buf) }
                    30.0 * buf.size / ms / 1000.0
                }
                val gflops = DoubleArray(ctx.pick(4, 2)) {
                    val c = FloatArray(n * n)
                    val ms = timeMs { CpuKernel.matmul(a, b, c, n) }
                    cacheSink += c[it].toRawBits()
                    2.0 * n * n * n / (ms / 1000.0) / 1e9
                }
                linkedMapOf("ran_on_cpu" to NativePerf.currentCpu(), "melem_s" to Stats.of(melem), "matmul192_gflops" to Stats.of(gflops))
            }
            compute["cpu$cpu"] = result
        }
        r.metrics["compute_per_cluster"] = compute
    }

    companion object {
        /**
         * Tamaños (KB) después de los cuales la latencia salta más de un 40 % y queda alta: el final de un nivel
         * de caché. Es una estimación de la curva, no un dato del fabricante.
         */
        fun latencySteps(sizesKb: List<Int>, ns: DoubleArray): List<Int> {
            val out = ArrayList<Int>()
            var plateau = ns.firstOrNull() ?: return out
            for (i in 1 until ns.size) {
                val v = ns[i]
                if (v <= 0 || plateau <= 0) continue
                if (v > plateau * 1.4) {
                    out += sizesKb[i - 1]
                    plateau = v
                } else if (v < plateau) {
                    plateau = v
                }
            }
            return out
        }
    }
}
