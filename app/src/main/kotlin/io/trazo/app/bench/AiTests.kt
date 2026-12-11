package io.trazo.app.bench

import android.graphics.Bitmap
import android.graphics.Canvas
import io.trazo.app.ai.LiteRtLmInference
import io.trazo.app.ai.LlamaCppInference
import io.trazo.app.ai.LocalModel
import io.trazo.app.ai.MediaPipeLocalInference
import io.trazo.app.data.LocalModelStore
import io.trazo.app.ink.PaperColors
import io.trazo.app.ink.PaperPainter
import io.trazo.app.ink.StrokePainter
import io.trazo.app.perf.BackendGuard
import io.trazo.app.perf.DeviceProfile
import io.trazo.app.perf.PerfTuning
import io.trazo.core.Notebook
import io.trazo.core.Paper
import java.io.ByteArrayOutputStream

internal const val BENCH_SYSTEM = "Sos un tutor de matemática. Respondé en español, breve y paso a paso."
internal const val BENCH_PROMPT = "Resolvé 3x + 7 = 2x - 5 y verificá el resultado. Después calculá la derivada de x^3 - 4x."

/** Lo que mide una respuesta real: primera palabra, total y velocidad. */
internal class GenerationTiming {
    var firstMs = Double.NaN
    var totalMs = Double.NaN
    var pieces = 0
    var chars = 0
    var text = ""
}

internal suspend fun timedGenerate(generate: suspend ((String) -> Unit) -> String): GenerationTiming {
    val g = GenerationTiming()
    val start = System.nanoTime()
    g.text = generate { piece ->
        if (g.pieces == 0) g.firstMs = (System.nanoTime() - start) / 1e6
        g.pieces++
    }
    g.totalMs = (System.nanoTime() - start) / 1e6
    g.chars = g.text.length
    return g
}

/** Una hoja dibujada como PNG para los modelos que leen imágenes (como la captura del Modo IA). */
internal fun benchPagePng(): ByteArray {
    val w = 896
    val h = (w * Notebook.PAGE_HEIGHT / Notebook.PAGE_WIDTH).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.scale(w / Notebook.PAGE_WIDTH, w / Notebook.PAGE_WIDTH)
    PaperPainter.draw(c, Paper.LINES, colors = PaperColors.LIGHT)
    StrokePainter.drawAll(c, BenchPages.strokes(300, InkMix.PEN))
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    bmp.recycle()
    return out.toByteArray()
}

private fun LocalModel.describe(r: TestResult) {
    r.params["model_file"] = modelFile.name
    r.params["model_mb"] = modelFile.length() / 1048576.0
    r.params["projector"] = projectorFile?.name
}

/**
 * llama.cpp con un modelo .gguf: carga, lectura (pp) y escritura (tg) con distintos hilos, flash attention
 * encendido y apagado, y una respuesta real (con la hoja como imagen si el modelo tiene proyector).
 */
class LlamaModelTest(private val model: LocalModel) : BenchTest("ai_gguf_${model.id}", "IA llama.cpp: ${model.modelFile.name}") {
    override val approxSeconds = 210

    internal val modelUnderTest: LocalModel get() = model

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        model.describe(r)
        val profile = DeviceProfile.current()
        val recommended = profile.recommendedLlamaThreads()
        r.params["recommended_threads"] = recommended
        r.params["threads_now"] = PerfTuning.llamaThreads()
        r.metrics["backend_info"] = RawJson(runCatching { LlamaCppInference.backendInfo() }.getOrDefault("null").ifBlank { "null" })
        val nPrompt = ctx.pick(256, 128)
        val nGen = ctx.pick(64, 32)
        r.params["pp_tokens"] = nPrompt
        r.params["tg_tokens"] = nGen
        val engine = LlamaCppInference(threads = { recommended }, flashAttention = false)
        try {
            ctx.progress("${model.modelFile.name}: cargando")
            r.metrics["load_ms"] = engine.preload(model)
            val threads = (listOf(1, 2, 4, recommended, minOf(8, profile.cores)) + if (ctx.quick) emptyList() else listOf(3, 6))
                .filter { it in 1..profile.cores }.distinct().sorted()
            r.params["thread_sweep"] = threads
            val sweep = linkedMapOf<String, Any?>()
            for (t in threads) {
                ctx.checkActive()
                ctx.progress("${model.modelFile.name}: $t hilos")
                val pp = ArrayList<Double>()
                val tg = ArrayList<Double>()
                val tokMs = ArrayList<Double>()
                repeat(ctx.pick(2, 1)) {
                    val res = engine.benchmark(model, nPrompt, nGen, t)
                    pp += nPrompt / (res[0] / 1000.0)
                    val gen = res.copyOfRange(1, res.size)
                    tokMs += gen.toList()
                    tg += gen.size / (gen.sum() / 1000.0)
                }
                r.samples["token_ms_${t}t"] = tokMs.toDoubleArray()
                sweep["$t"] = linkedMapOf("pp_tps" to Stats.of(pp.toDoubleArray()), "tg_tps" to Stats.of(tg.toDoubleArray()), "token_ms" to Stats.of(tokMs.toDoubleArray()))
            }
            r.metrics["thread_sweep"] = sweep

            ctx.checkActive()
            ctx.progress("${model.modelFile.name}: respuesta real")
            val image = model.projectorFile?.let { benchPagePng() }
            r.params["real_with_image"] = image != null
            val runs = ctx.pick(2, 1)
            val first = ArrayList<Double>()
            val total = ArrayList<Double>()
            val pps = ArrayList<Double>()
            repeat(runs) {
                val g = timedGenerate { onPiece -> engine.generate(model.copy(maxOutputTokens = 160), BENCH_SYSTEM, BENCH_PROMPT, image, onPiece) }
                first += g.firstMs
                total += g.totalMs
                if (g.pieces > 1 && g.totalMs > g.firstMs) pps += (g.pieces - 1) / ((g.totalMs - g.firstMs) / 1000.0)
                r.metrics["real_answer_chars"] = g.chars
                r.metrics["real_answer_start"] = g.text.take(160)
            }
            r.series("real_first_token_ms", first)
            r.series("real_total_ms", total)
            r.series("real_pieces_per_s", pps)
            r.metrics["real_threads_used"] = engine.activeThreads
            r.metrics["real_cpus_used"] = engine.activeCpus
        } finally {
            engine.close()
        }

        // Dónde corren los hilos: fijados en los núcleos grandes con hilos persistentes (lo que usa la app),
        // contra dejarlos al sistema, y contra el modo anterior (sin fijar, hilos nuevos en cada token y sin
        // paso de calentamiento al cargar).
        val placements = listOf(
            Placement("pinned_pool", { n: Int -> profile.cpusForThreads(n) }, pool = true, warmup = true),
            Placement("free_pool", { _: Int -> null }, pool = true, warmup = true),
            Placement("free_no_pool_no_warmup", { _: Int -> null }, pool = false, warmup = false),
        )
        val compare = linkedMapOf<String, Any?>()
        for (p in placements) {
            ctx.checkActive()
            ctx.progress("${model.modelFile.name}: hilos ${p.label}")
            compare[p.label] = runCatching { placementRun(ctx, r, p, recommended, nPrompt, nGen) }
                .getOrElse { linkedMapOf("error" to (it.message ?: it.javaClass.simpleName)) }
        }
        r.metrics["placement"] = compare

        if (ctx.quick) return
        ctx.checkActive()
        ctx.progress("${model.modelFile.name}: flash attention")
        val fa = LlamaCppInference(threads = { recommended }, flashAttention = true)
        try {
            r.metrics["fa_load_ms"] = fa.preload(model)
            val pp = ArrayList<Double>()
            val tg = ArrayList<Double>()
            repeat(2) {
                val res = fa.benchmark(model, nPrompt, nGen, recommended)
                pp += nPrompt / (res[0] / 1000.0)
                val gen = res.copyOfRange(1, res.size)
                tg += gen.size / (gen.sum() / 1000.0)
            }
            r.metrics["fa_on"] = linkedMapOf("threads" to recommended, "pp_tps" to Stats.of(pp.toDoubleArray()), "tg_tps" to Stats.of(tg.toDoubleArray()))
        } catch (failure: Throwable) {
            r.note("Flash attention falló: ${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            fa.close()
        }
    }
}

private class Placement(val label: String, val cpus: (Int) -> IntArray?, val pool: Boolean, val warmup: Boolean)

/**
 * Carga [model] con una forma de ubicar los hilos y mide: carga, primer pedido corto (en frío: muestra lo
 * que ahorra el calentamiento) y lectura/escritura estable, con el tiempo de cada token (p50 y p99: los hilos
 * persistentes y fijados deberían dar menos saltos).
 */
private fun LlamaModelTest.placementRun(ctx: BenchContext, r: TestResult, p: Placement, threads: Int, nPrompt: Int, nGen: Int): Map<String, Any?> {
    val engine = LlamaCppInference(threads = { threads }, cpus = p.cpus, persistentPool = p.pool, warmup = p.warmup)
    try {
        val out = linkedMapOf<String, Any?>("threads" to threads, "pool" to p.pool, "warmup" to p.warmup)
        out["load_ms"] = engine.preload(modelUnderTest)
        out["cpus"] = engine.activeCpus
        val cold = engine.benchmark(modelUnderTest, 32, 8, threads)
        out["cold_pp32_ms"] = cold[0]
        out["cold_first_token_ms"] = cold.getOrNull(1)
        val pp = ArrayList<Double>()
        val tg = ArrayList<Double>()
        val tokMs = ArrayList<Double>()
        repeat(ctx.pick(2, 1)) {
            val res = engine.benchmark(modelUnderTest, nPrompt, nGen, threads)
            pp += nPrompt / (res[0] / 1000.0)
            val gen = res.copyOfRange(1, res.size)
            tokMs += gen.toList()
            tg += gen.size / (gen.sum() / 1000.0)
        }
        r.samples["token_ms_${p.label}"] = tokMs.toDoubleArray()
        out["pp_tps"] = Stats.of(pp.toDoubleArray())
        out["tg_tps"] = Stats.of(tg.toDoubleArray())
        out["token_ms"] = Stats.of(tokMs.toDoubleArray())
        return out
    } finally {
        engine.close()
    }
}

/** MediaPipe con un modelo .task en un backend fijo (CPU o GPU): carga, primera palabra y velocidad. */
class MediaPipeModelTest(private val model: LocalModel, private val backend: MediaPipeLocalInference.Backend) :
    BenchTest("ai_task_${model.id}_${backend.name.lowercase()}", "IA MediaPipe ${backend.name}: ${model.modelFile.name}") {
    override val approxSeconds = 60

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        model.describe(r)
        r.params["backend_requested"] = backend.name
        if (backend == MediaPipeLocalInference.Backend.GPU && BackendGuard.get(ctx.app).isBroken("mediapipe-gpu")) {
            r.note("La GPU de MediaPipe quedó marcada como rota en este equipo: ${BackendGuard.get(ctx.app).brokenNote("mediapipe-gpu")}")
        }
        val engine = MediaPipeLocalInference(ctx.app, forcedBackend = backend)
        try {
            ctx.progress("${model.modelFile.name}: cargando en $backend")
            try {
                engine.preload(model.copy(maxOutputTokens = 512))
            } catch (failure: Throwable) {
                r.status = TestStatus.FAILED
                r.error = "No cargó en $backend: ${failure.cause?.message ?: failure.message}"
                r.note(engine.lastLoadNote)
                return
            }
            r.metrics["load_ms"] = engine.lastLoadMs
            r.metrics["backend_used"] = engine.activeBackend?.name
            r.metrics["load_note"] = engine.lastLoadNote
            val first = ArrayList<Double>()
            val total = ArrayList<Double>()
            val decode = ArrayList<Double>()
            repeat(ctx.pick(3, 1)) {
                ctx.checkActive()
                ctx.progress("${model.modelFile.name}: respuesta en $backend")
                val g = timedGenerate { onPiece -> engine.generate(model.copy(maxOutputTokens = 512), BENCH_SYSTEM, BENCH_PROMPT, null, onPiece) }
                first += g.firstMs
                total += g.totalMs
                val tokens = engine.countTokens(g.text)
                if (tokens != null && tokens > 1 && g.totalMs > g.firstMs) decode += (tokens - 1) / ((g.totalMs - g.firstMs) / 1000.0)
                r.metrics["answer_tokens"] = tokens
                r.metrics["answer_start"] = g.text.take(160)
            }
            r.series("first_token_ms", first)
            r.series("total_ms", total)
            r.series("decode_tps", decode)
        } finally {
            engine.close()
        }
    }
}

/**
 * Un modelo .litertlm de LiteRT-LM en un motor (NPU, GPU o CPU). Anota el motor que de verdad corrió: si el NPU
 * no arranca (faltan las bibliotecas del fabricante o el modelo no está compilado para este chip) queda FAILED con
 * el motivo, y no se cae a otro motor.
 */
class LiteRtModelTest(private val model: LocalModel, private val backend: LiteRtLmInference.Backend) :
    BenchTest("ai_litertlm_${model.id}_${backend.name.lowercase()}", "IA LiteRT-LM ${backend.name}: ${model.modelFile.name}") {
    override val approxSeconds = 60

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        model.describe(r)
        r.params["backend_requested"] = backend.name
        r.params["npu_libraries"] = LiteRtLmInference.npuLibraries(ctx.app.applicationInfo.nativeLibraryDir)
        val key = "litertlm-${backend.name.lowercase()}"
        if (BackendGuard.get(ctx.app).isBroken(key)) {
            r.note("Este motor quedó marcado como roto en este equipo: ${BackendGuard.get(ctx.app).brokenNote(key)}")
        }
        val engine = LiteRtLmInference(ctx.app, forcedBackend = backend)
        try {
            ctx.progress("${model.modelFile.name}: cargando en $backend")
            try {
                engine.preload(model.copy(maxOutputTokens = 512))
            } catch (failure: Throwable) {
                r.status = TestStatus.FAILED
                r.error = "No cargó en $backend: ${failure.cause?.message ?: failure.message}"
                r.note(engine.lastLoadNote)
                return
            }
            r.metrics["load_ms"] = engine.lastLoadMs
            r.metrics["backend_used"] = engine.activeBackend?.name
            r.metrics["load_note"] = engine.lastLoadNote
            val first = ArrayList<Double>()
            val total = ArrayList<Double>()
            val decode = ArrayList<Double>()
            repeat(ctx.pick(3, 1)) {
                ctx.checkActive()
                ctx.progress("${model.modelFile.name}: respuesta en $backend")
                val g = timedGenerate { onPiece -> engine.generate(model.copy(maxOutputTokens = 512), BENCH_SYSTEM, BENCH_PROMPT, null, onPiece) }
                first += g.firstMs
                total += g.totalMs
                // LiteRT-LM entrega aproximadamente un token por fragmento.
                if (g.pieces > 1 && g.totalMs > g.firstMs) decode += (g.pieces - 1) / ((g.totalMs - g.firstMs) / 1000.0)
                r.metrics["answer_pieces"] = g.pieces
                r.metrics["answer_start"] = g.text.take(160)
            }
            r.series("first_token_ms", first)
            r.series("total_ms", total)
            r.series("decode_tps_approx", decode)
        } finally {
            engine.close()
        }
    }
}

/** Los modelos instalados en el equipo, para armar una prueba por modelo y backend. */
internal fun installedModelTests(ctx: android.content.Context): List<BenchTest> {
    val models = runCatching { LocalModelStore(ctx).models.value }.getOrDefault(emptyList())
    return models.flatMap { m ->
        when (m.modelFile.extension.lowercase()) {
            "gguf" -> listOf(LlamaModelTest(m))
            "task" -> listOf(
                MediaPipeModelTest(m, MediaPipeLocalInference.Backend.CPU),
                MediaPipeModelTest(m, MediaPipeLocalInference.Backend.GPU),
            )
            "litertlm" -> LiteRtLmInference.Backend.entries.map { LiteRtModelTest(m, it) }
            else -> emptyList()
        }
    }
}

/**
 * Carga sostenida: generación de llama.cpp sin parar (con los hilos que elegiría la app según el calor) y después
 * todos los núcleos al máximo. Muestra cuánto rinde a los pocos segundos y cuánto después de minutos, ya caliente.
 */
class SustainedTest : BenchTest("sustained", "Carga sostenida y temperatura") {
    override val approxSeconds = 600

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val gguf = runCatching { LocalModelStore(ctx.app).models.value }.getOrDefault(emptyList())
            .filter { it.modelFile.extension.equals("gguf", true) }
            .minByOrNull { it.modelFile.length() }
        val windowMs = 5000L
        if (gguf != null) {
            val minutes = ctx.pick(7, 2)
            r.params["ai_model"] = gguf.modelFile.name
            r.params["ai_minutes"] = minutes
            val engine = LlamaCppInference()
            try {
                engine.preload(gguf)
                val endAt = System.nanoTime() + minutes * 60_000_000_000L
                val windowTps = ArrayList<Double>()
                val windowThreads = ArrayList<Double>()
                val windowStatus = ArrayList<Double>()
                var winTokens = 0
                var winMs = 0.0
                var winStart = System.nanoTime()
                while (System.nanoTime() < endAt) {
                    ctx.checkActive()
                    val threads = PerfTuning.llamaThreads()
                    val res = engine.benchmark(gguf, 32, 32, threads)
                    winTokens += res.size - 1
                    winMs += res.copyOfRange(1, res.size).sum()
                    if ((System.nanoTime() - winStart) / 1e6 >= windowMs) {
                        windowTps += winTokens / (winMs / 1000.0)
                        windowThreads += threads.toDouble()
                        windowStatus += PerfTuning.thermalStatus().toDouble()
                        val elapsed = minutes * 60 - (endAt - System.nanoTime()) / 1_000_000_000
                        ctx.progress("IA sostenida: ${"%.1f".format(windowTps.last())} tokens/s, $threads hilos, ${elapsed}s de ${minutes * 60}s")
                        winTokens = 0
                        winMs = 0.0
                        winStart = System.nanoTime()
                    }
                }
                r.samples["ai_window_tps"] = windowTps.toDoubleArray()
                r.samples["ai_window_threads"] = windowThreads.toDoubleArray()
                r.samples["ai_window_thermal_status"] = windowStatus.toDoubleArray()
                r.metrics["ai_window_tps"] = Stats.of(windowTps.toDoubleArray())
                if (windowTps.size >= 4) {
                    val head = windowTps.take(3).average()
                    val tail = windowTps.takeLast(3).average()
                    r.metrics["ai_first_15s_tps"] = head
                    r.metrics["ai_last_15s_tps"] = tail
                    r.metrics["ai_retained_pct"] = tail / head * 100
                }
            } finally {
                engine.close()
            }
        } else {
            r.note("No hay modelos .gguf instalados: la parte de IA sostenida no corrió.")
        }

        ctx.checkActive()
        val stressMin = ctx.pick(4, 1)
        val threads = Runtime.getRuntime().availableProcessors()
        r.params["cpu_stress_minutes"] = stressMin
        r.params["cpu_stress_threads"] = threads
        ctx.progress("Todos los núcleos al máximo durante $stressMin min")
        val active = java.util.concurrent.atomic.AtomicBoolean(true)
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        job?.invokeOnCompletion { active.set(false) }
        val windows = CpuTest.sustained(threads, stressMin * 60_000L, windowMs) { active.get() && job?.isActive != false }
        r.samples["cpu_window_melem_s"] = windows
        r.metrics["cpu_window_melem_s"] = Stats.of(windows)
        if (windows.size >= 4) {
            val head = windows.take(3).average()
            val tail = windows.takeLast(3).average()
            r.metrics["cpu_retained_pct"] = tail / head * 100
        }
    }
}
