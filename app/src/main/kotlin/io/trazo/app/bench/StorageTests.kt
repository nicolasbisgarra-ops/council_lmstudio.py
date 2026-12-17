package io.trazo.app.bench

import io.trazo.app.data.TrazoRepository
import io.trazo.core.LazyNotebook
import io.trazo.core.TrazoFormat
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random

/** Cuadernos chico, mediano y grande: (hojas, trazos por hoja). */
internal val NOTEBOOK_SIZES = linkedMapOf("S" to (5 to 100), "M" to (20 to 300), "L" to (60 to 600))

/**
 * Guardar y abrir cuadernos con el mismo repositorio de la app (en una carpeta aparte, que se borra al
 * terminar), y el almacenamiento crudo: escritura y lectura secuencial, y 4 KB al azar.
 */
class StorageTest : BenchTest("storage", "Guardar, abrir y almacenamiento") {
    override val approxSeconds = 90

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val root = File(ctx.workDir, "repo").apply { deleteRecursively(); mkdirs() }
        try {
            val repo = TrazoRepository(root)
            val sizes = if (ctx.quick) NOTEBOOK_SIZES.filterKeys { it != "L" } else NOTEBOOK_SIZES
            for ((name, shape) in sizes) {
                ctx.checkActive()
                ctx.progress("Guardar y abrir cuaderno $name (${shape.first} hojas × ${shape.second} trazos)")
                val nb = BenchPages.notebook("bench$name", shape.first, shape.second)
                val reps = ctx.pick(6, 3)
                r.series("save_${name}_ms", DoubleArray(reps) { timeMs { repo.saveNotebook(nb) } })
                val file = root.walkTopDown().filter { it.isFile && it.name.contains("bench$name") }.maxByOrNull { it.length() }
                r.metrics["file_${name}_kb"] = file?.length()?.div(1024.0)
                r.series("load_${name}_ms", DoubleArray(reps) { timeMs { checkNotNull(repo.loadNotebook(nb.id)) } })
                r.series("load_lazy_${name}_ms", DoubleArray(reps) { timeMs { checkNotNull(repo.loadLazy(nb.id)) } })
                // Guardado del editor: lo que tarda en volver quien guarda (el hilo principal) y lo que tarda en llegar a disco.
                val lazy = LazyNotebook.of(nb)
                val callMs = ArrayList<Double>()
                val diskMs = ArrayList<Double>()
                repeat(reps) {
                    val t = System.nanoTime()
                    val future = repo.saveLazyAsync(lazy)
                    callMs += (System.nanoTime() - t) / 1e6
                    future.get(60, TimeUnit.SECONDS)
                    diskMs += (System.nanoTime() - t) / 1e6
                }
                r.series("save_async_call_${name}_ms", callMs)
                r.series("save_async_disk_${name}_ms", diskMs)
            }
            ctx.progress("Lista de cuadernos y limpieza de imágenes")
            r.series("list_notebooks_ms", DoubleArray(ctx.pick(10, 5)) { timeMs { repo.listNotebooks() } })
            r.series("collect_unused_images_ms", DoubleArray(3) { timeMs { repo.collectUnusedImages() } })
        } finally {
            root.deleteRecursively()
        }
        rawStorage(ctx, r)
    }

    private suspend fun rawStorage(ctx: BenchContext, r: TestResult) {
        val f = File(ctx.workDir, "raw.bin")
        val totalMb = ctx.pick(256, 64)
        val chunk = ByteArray(1 shl 20).also { Random(5).nextBytes(it) }
        try {
            ctx.progress("Almacenamiento: escritura secuencial de $totalMb MB")
            val writeMbps = DoubleArray(ctx.pick(3, 2)) {
                ctx.checkActive()
                val ms = timeMs {
                    FileOutputStream(f).use { out ->
                        repeat(totalMb) { out.write(chunk) }
                        out.fd.sync()
                    }
                }
                totalMb / (ms / 1000.0)
            }
            r.series("seq_write_mbps", writeMbps)
            ctx.progress("Almacenamiento: lectura secuencial")
            val buf = ByteArray(1 shl 20)
            val readMbps = DoubleArray(ctx.pick(3, 2)) {
                val ms = timeMs { f.inputStream().use { input -> while (input.read(buf) > 0) Unit } }
                totalMb / (ms / 1000.0)
            }
            r.series("seq_read_mbps", readMbps)
            r.note("La lectura secuencial puede venir de la memoria del sistema (caché de archivos) y no del disco.")

            ctx.progress("Almacenamiento: 4 KB al azar")
            val page = ByteArray(4096)
            val random = Random(9)
            val blocks = (f.length() / 4096).toInt()
            RandomAccessFile(f, "r").use { raf ->
                val lat = DoubleArray(ctx.pick(3000, 1000)) {
                    val pos = random.nextInt(blocks).toLong() * 4096
                    timeMs { raf.seek(pos); raf.readFully(page) }
                }
                r.series("rand4k_read_ms", lat)
            }
            RandomAccessFile(f, "rw").use { raf ->
                val lat = DoubleArray(ctx.pick(400, 150)) {
                    val pos = random.nextInt(blocks).toLong() * 4096
                    timeMs { raf.seek(pos); raf.write(page); raf.fd.sync() }
                }
                r.series("rand4k_write_sync_ms", lat)
            }
        } finally {
            f.delete()
        }
    }
}

/**
 * Lo que hace la sincronización en el equipo antes de mandar nada: convertir el cuaderno a texto, calcular su
 * huella (SHA-256) y comprimirlo. No usa la red: mide la parte local.
 *
 * Todo pasa de a pedazos por un archivo temporal, como hace ahora guardar y abrir: armar el cuaderno grande
 * (60 hojas × 600 trazos, ~110 MB de texto) entero en memoria pasaba el límite de la app en la Tab S11.
 */
class SyncPrepTest : BenchTest("sync_prep", "Sincronización: preparación local (sin red)") {
    override val approxSeconds = 30

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val nb = BenchPages.notebook("syncL", ctx.pick(60, 20), 600)
        val f = File(ctx.workDir, "sync-prep.json")
        try {
            var bytes = 0L
            r.series("encode_json_ms", DoubleArray(ctx.pick(5, 3)) {
                timeMs {
                    val out = CountingOutputStream(FileOutputStream(f))
                    java.io.BufferedWriter(java.io.OutputStreamWriter(out, Charsets.UTF_8), 64 * 1024).use { TrazoFormat.writeNotebook(nb, it) }
                    bytes = out.count
                }
            })
            r.metrics["json_mb"] = bytes / 1048576.0
            r.params["encode_threads"] = Runtime.getRuntime().availableProcessors()
            ctx.checkActive()
            r.series("decode_json_ms", DoubleArray(ctx.pick(5, 3)) {
                timeMs { f.inputStream().buffered(64 * 1024).use { TrazoFormat.materialize(TrazoFormat.readLazy(it)) } }
            })
            r.series("open_lazy_ms", DoubleArray(ctx.pick(5, 3)) {
                timeMs { f.inputStream().buffered(64 * 1024).use { TrazoFormat.readLazy(it) } }
            })
            ctx.checkActive()
            val buf = ByteArray(256 * 1024)
            val digest = MessageDigest.getInstance("SHA-256")
            r.series("sha256_mbps", DoubleArray(ctx.pick(8, 4)) {
                val ms = timeMs {
                    digest.reset()
                    f.inputStream().use { input -> while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) } }
                    digest.digest()
                }
                bytes / 1048576.0 / (ms / 1000.0)
            })
            var compressed = 0L
            r.series("gzip6_mbps", DoubleArray(ctx.pick(5, 3)) {
                val ms = timeMs {
                    val sink = CountingOutputStream(Discard)
                    DeflaterOutputStream(sink, Deflater(6), 64 * 1024).use { out ->
                        f.inputStream().use { input -> while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) } }
                    }
                    compressed = sink.count
                }
                bytes / 1048576.0 / (ms / 1000.0)
            })
            r.metrics["gzip_ratio"] = if (bytes > 0) compressed.toDouble() / bytes else Double.NaN
            r.note("Sin red: mide solo el trabajo del equipo; la velocidad del Wi‑Fi o Bluetooth no está incluida.")
        } finally {
            f.delete()
        }
    }
}

/** Cuenta los bytes que pasan. */
private class CountingOutputStream(private val inner: java.io.OutputStream) : java.io.FilterOutputStream(inner) {
    var count = 0L
        private set

    override fun write(b: Int) { inner.write(b); count++ }
    override fun write(b: ByteArray, off: Int, len: Int) { inner.write(b, off, len); count += len }
}

/** Descarta lo que recibe (OutputStream.nullOutputStream() recién existe en Android 13). */
private object Discard : java.io.OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}
