package io.trazo.app.bench

import android.content.Context
import android.os.Build
import android.os.SystemClock
import io.trazo.app.perf.DeviceProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Estado que ve la pantalla. */
data class BenchProgress(
    val index: Int = 0,
    val total: Int = 0,
    val title: String = "",
    val detail: String = "",
    val log: List<String> = emptyList(),
)

/** Una prueba que quedó a medias porque la app se cerró. */
data class Interrupted(val quick: Boolean, val withPen: Boolean, val done: Int, val crashedTest: String?)

/** Los dos archivos del informe. */
data class BenchReportFiles(val json: File, val text: File)

/**
 * Corre las pruebas en orden y guarda cada resultado en disco apenas termina. Si la app se cierra de golpe
 * (un fallo nativo de la GPU, por ejemplo), la próxima vez esa prueba queda como «se cerró la app» y se sigue
 * con la siguiente. Al final arma el informe: un JSON con todo y un resumen en texto.
 */
class BenchRunner(private val app: Context) {
    private val root = File(app.filesDir, "bench")
    private val runDir = File(root, "run")
    private val resultsDir = File(runDir, "results")
    val reportsDir = File(root, "reports")
    private val metaFile = File(runDir, "meta.txt")
    private val runningFile = File(runDir, "running.txt")
    private val systemFile = File(runDir, "system.jsonl")

    /** La corrida anterior quedó sin terminar. */
    fun interrupted(): Interrupted? {
        if (!metaFile.exists()) return null
        val meta = readMeta()
        val done = resultsDir.list()?.count { it.endsWith(".json") } ?: 0
        val crashed = runningFile.takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
        return Interrupted(meta["mode"] == "quick", meta["pen"] == "true", done, crashed)
    }

    fun discardInterrupted() { runDir.deleteRecursively() }

    fun plan(quick: Boolean, withPen: Boolean): List<BenchTest> = buildList {
        add(DeviceInfoTest())
        if (withPen && !quick) add(ManualPenTest())
        add(CpuTest())
        add(CacheTopologyTest())
        add(StorageTest())
        add(SyncPrepTest())
        add(InkOffscreenTest())
        val full = LiveInkTest.Layout.FULL
        val phone = LiveInkTest.Layout.PHONE
        if (quick) {
            add(LiveInkTest(full, 0, InkMix.PEN, true))
            add(LiveInkTest(full, 2500, InkMix.PEN, true))
            add(LiveInkTest(full, 2500, InkMix.PEN, false))
            add(LiveInkTest(phone, 2500, InkMix.PEN, true))
        } else {
            add(LiveInkTest(full, 0, InkMix.PEN, true))
            add(LiveInkTest(full, 800, InkMix.PEN, true))
            add(LiveInkTest(full, 2500, InkMix.PEN, true))
            add(LiveInkTest(full, 2500, InkMix.PEN, false))
            add(LiveInkTest(full, 2500, InkMix.PEN, true, layer = false))
            add(LiveInkTest(full, 800, InkMix.PENCIL, true))
            add(LiveInkTest(phone, 0, InkMix.PEN, true))
            add(LiveInkTest(phone, 2500, InkMix.PEN, true))
        }
        addAll(installedModelTests(app))
        add(SustainedTest())
    }

    suspend fun run(
        quick: Boolean,
        withPen: Boolean,
        resume: Boolean,
        host: BenchHost?,
        onProgress: (BenchProgress) -> Unit,
    ): BenchReportFiles = withContext(Dispatchers.Default) {
        if (!resume) {
            runDir.deleteRecursively()
            resultsDir.mkdirs()
            metaFile.writeText("mode=${if (quick) "quick" else "full"}\npen=$withPen\nstarted=${System.currentTimeMillis()}\nresumes=0\n")
        } else {
            resultsDir.mkdirs()
            val meta = readMeta()
            val resumes = (meta["resumes"]?.toIntOrNull() ?: 0) + 1
            metaFile.writeText(meta.filterKeys { it != "resumes" }.entries.joinToString("") { "${it.key}=${it.value}\n" } + "resumes=$resumes\n")
        }
        val tests = plan(quick, withPen)
        val workDir = File(app.cacheDir, "bench/work").apply { deleteRecursively(); mkdirs() }
        val sampler = SystemSampler(app)
        val log = ArrayList<String>()
        fun emit(i: Int, title: String, detail: String) = onProgress(BenchProgress(i, tests.size, title, detail, log.takeLast(10)))

        // Lo que quedó corriendo cuando la app se cerró.
        runningFile.takeIf { it.exists() }?.readText()?.trim()?.let { crashedId ->
            val idx = tests.indexOfFirst { it.id == crashedId }
            if (idx >= 0 && resultFile(idx, crashedId).exists().not()) {
                val r = TestResult(crashedId, tests[idx].title).apply {
                    status = TestStatus.CRASHED
                    error = "La app se cerró durante esta prueba (posible fallo nativo del motor o del driver)."
                }
                saveResult(idx, r, emptyMap())
                log += "✗ ${r.title}: la app se cerró"
            }
            runningFile.delete()
        }

        sampler.start()
        try {
            for ((i, test) in tests.withIndex()) {
                if (resultFile(i, test.id).exists()) continue
                val ctx = BenchContext(app, host, sampler, quick, workDir) { detail -> emit(i, test.title, detail) }
                emit(i, test.title, "")
                runningFile.writeText(test.id)
                sampler.currentTest = test.id
                val from = sampler.sampleCount
                val r = TestResult(test.id, test.title)
                val started = SystemClock.elapsedRealtime()
                try {
                    test.run(ctx, r)
                } catch (e: CancellationException) {
                    runningFile.delete()
                    throw e
                } catch (failure: Throwable) {
                    r.status = TestStatus.FAILED
                    r.error = "${failure.javaClass.simpleName}: ${failure.message}".take(600)
                }
                r.durationMs = (SystemClock.elapsedRealtime() - started).toDouble()
                val rows = sampler.drain(from)
                saveResult(i, r, SystemSummary.of(rows))
                systemFile.appendText(rows.joinToString("") { BenchJson.write(it).append('\n').toString() })
                runningFile.delete()
                log += when (r.status) {
                    TestStatus.OK -> "✓ ${test.title}"
                    TestStatus.SKIPPED -> "– ${test.title}: salteada"
                    else -> "✗ ${test.title}: ${r.error ?: r.status}"
                }
                emit(i + 1, test.title, "")
            }
        } finally {
            sampler.stop()
            sampler.currentTest = ""
            workDir.deleteRecursively()
        }
        val files = assemble(tests)
        runDir.deleteRecursively()
        files
    }

    private fun resultFile(index: Int, id: String) = File(resultsDir, "%03d_%s.json".format(index, id.replace(Regex("[^A-Za-z0-9._-]"), "_")))

    private fun saveResult(index: Int, r: TestResult, system: Map<String, Any?>) {
        val json = r.toJson().toMutableMap().apply { put("system", system) }
        val f = resultFile(index, r.id)
        File(f.path + ".tmp").apply { writeText(BenchJson.write(json).toString()); renameTo(f) }
        File(f.path.removeSuffix(".json") + ".txt").writeText(BenchText.of(r, system))
    }

    private fun readMeta(): Map<String, String> = runCatching {
        metaFile.readLines().mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    }.getOrDefault(emptyMap())

    private fun assemble(tests: List<BenchTest>): BenchReportFiles {
        reportsDir.mkdirs()
        val meta = readMeta()
        val profile = DeviceProfile.current()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())
        val modelName = profile.model.replace(Regex("[^A-Za-z0-9_-]"), "")
        val base = "trazo-bench-$modelName-$stamp"
        val results = resultsDir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
        val started = meta["started"]?.toLongOrNull()
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        val header = linkedMapOf<String, Any?>(
            "format" to "trazo-benchmark",
            "format_version" to 1,
            "app_version" to version,
            "mode" to (meta["mode"] ?: "full"),
            "pen_test" to (meta["pen"] == "true"),
            "resumed_times" to (meta["resumes"]?.toIntOrNull() ?: 0),
            "started_at" to started?.let { iso(it) },
            "finished_at" to iso(System.currentTimeMillis()),
            "total_minutes" to started?.let { (System.currentTimeMillis() - it) / 60000.0 },
            "device" to "${profile.manufacturer} ${profile.model} · ${profile.family.label} · Android ${profile.release} (API ${Build.VERSION.SDK_INT})",
            "planned_tests" to tests.map { it.id },
        )
        val json = header.toMutableMap()
        json["tests"] = results.map { RawJson(it.readText()) }
        json["system_samples"] = RawJson(
            "[" + (systemFile.takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }?.joinToString(",") ?: "") + "]",
        )
        val jsonFile = File(reportsDir, "$base.json")
        jsonFile.writeText(BenchJson.write(json).toString())

        val text = buildString {
            append("Prueba de rendimiento de Trazo\n")
            append(header["device"]).append('\n')
            append("Modo: ").append(if (header["mode"] == "quick") "rápida" else "completa")
            append(" · Versión de la app: ").append(version ?: "?")
            (header["total_minutes"] as? Double)?.let { append(" · Duró ").append(BenchText.fmt(it)).append(" min") }
            append('\n')
            if ((header["resumed_times"] as Int) > 0) append("Se retomó ${header["resumed_times"]} vez/veces después de un cierre.\n")
            append("El detalle completo (todas las muestras) está en el archivo .json.\n\n")
            results.forEach { f ->
                File(f.path.removeSuffix(".json") + ".txt").takeIf { it.exists() }?.let { append(it.readText()).append('\n') }
            }
        }
        val textFile = File(reportsDir, "$base.txt")
        textFile.writeText(text)
        // Solo se guardan los últimos 10 informes.
        reportsDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(20).forEach { it.delete() }
        return BenchReportFiles(jsonFile, textFile)
    }

    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).format(Date(ms))
}
