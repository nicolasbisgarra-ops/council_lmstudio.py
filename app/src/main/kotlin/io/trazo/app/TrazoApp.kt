package io.trazo.app

import android.app.Application
import android.content.Context
import io.trazo.app.data.AiJournal
import io.trazo.app.data.AiStore
import io.trazo.app.data.CrashReportHandlerInstaller
import io.trazo.app.data.CrashReportStore
import io.trazo.app.data.SettingsStore
import io.trazo.app.data.StudyStore
import io.trazo.app.data.TrazoRepository

class TrazoApp : Application() {
    val crashReports: CrashReportStore by lazy { CrashReportStore(filesDir) }
    val repository: TrazoRepository by lazy { TrazoRepository(filesDir) }
    val settings: SettingsStore by lazy { SettingsStore(this) }
    /** Registro local de rendimiento (cuadros, memoria, temperatura, batería); ver [io.trazo.app.data.DeviceStateRecorder]. */
    val deviceLog: io.trazo.app.data.DeviceStateRecorder by lazy { io.trazo.app.data.DeviceStateRecorder(this, filesDir) }
    val ai: AiStore by lazy { AiStore(this) }
    val aiJournal: AiJournal by lazy { AiJournal(filesDir) }
    val aiChats: io.trazo.app.data.AiChatStore by lazy { io.trazo.app.data.AiChatStore(filesDir) }
    val reviewQueue by lazy {
        io.trazo.ai.DurableReviewQueue(io.trazo.ai.AtomicFileReviewQueueStorage(
            java.io.File(filesDir, "trazo_ai_review_queue_v2.bin")))
    }
    val study: StudyStore by lazy { StudyStore(this) }
    /** Sincronización con los otros dispositivos del usuario (red de casa o Tailscale). */
    val sync: io.trazo.app.sync.SyncService by lazy { io.trazo.app.sync.SyncService(this, repository) }

    /** La revisión en el navegador de otro equipo de la red de casa. */
    val web: io.trazo.app.sync.SyncWebAccess by lazy { io.trazo.app.sync.SyncWebAccess(this) }

    override fun onCreate() {
        super.onCreate()
        CrashReportHandlerInstaller.install(crashReports, appVersionName())
        io.trazo.app.perf.PerfTuning.init(this)
        val images = java.io.File(filesDir, "images")
        io.trazo.app.image.ImagePainter.dir = images
        // El repositorio (con la biblioteca de patrones) se arma ya, fuera del hilo principal: la pantalla de
        // inicio lo necesita apenas se dibuja.
        background.execute { repository }
        // Limpieza de imágenes que ya no usa ningún cuaderno: lee todos los cuadernos, así que va una vez por
        // día y un rato después de abrir, para no competir con la lista de cuadernos.
        if (images.list().isNullOrEmpty()) return
        val stamp = java.io.File(filesDir, "images-gc-at")
        if (System.currentTimeMillis() - stamp.lastModified() < IMAGES_GC_EVERY_MS) return
        Thread({
            runCatching { Thread.sleep(IMAGES_GC_DELAY_MS) }
            runCatching { repository.collectUnusedImages() }
            runCatching { stamp.writeText(System.currentTimeMillis().toString()) }
        }, "trazo-images-gc").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    /**
     * Trabajo de arranque y de primer/segundo plano que no debe frenar al hilo principal (armar el
     * repositorio, encender o apagar la sincronización), en orden.
     */
    val background: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "trazo-background").apply { isDaemon = true }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (settings.settings.value.deviceLog) deviceLog.event("trim:$level")
    }

    @Suppress("DEPRECATION")
    private fun appVersionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
    }.getOrDefault("unknown")
}

private const val IMAGES_GC_EVERY_MS = 24L * 60 * 60 * 1000
private const val IMAGES_GC_DELAY_MS = 30_000L

val Context.trazo: TrazoApp get() = applicationContext as TrazoApp
