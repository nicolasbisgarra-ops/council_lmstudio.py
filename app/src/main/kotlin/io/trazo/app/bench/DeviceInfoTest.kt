package io.trazo.app.bench

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import android.os.StatFs
import android.view.WindowManager
import io.trazo.app.ai.LlamaCppInference
import io.trazo.app.data.LocalModelStore
import io.trazo.app.perf.BackendGuard
import io.trazo.app.perf.DeviceProfile
import io.trazo.app.perf.PerfTuning
import java.io.File

/** Qué equipo es: chip, núcleos, GPU, pantalla, memoria, motores de IA disponibles y modelos instalados. */
class DeviceInfoTest : BenchTest("device", "Equipo") {
    override val approxSeconds = 3

    override suspend fun run(ctx: BenchContext, r: TestResult) {
        val app = ctx.app
        val p = DeviceProfile.current()
        r.metrics["manufacturer"] = p.manufacturer
        r.metrics["model"] = p.model
        r.metrics["device"] = p.device
        r.metrics["soc_manufacturer"] = p.socManufacturer
        r.metrics["soc_model"] = p.socModel
        r.metrics["hardware"] = p.hardware
        r.metrics["board"] = p.board
        r.metrics["soc_family"] = p.family.label
        r.metrics["npu_runtime"] = p.family.npuRuntime
        r.metrics["android"] = "${p.release} (API ${p.sdk})"
        r.metrics["build_fingerprint"] = Build.FINGERPRINT
        // Una APK depurable corre la interfaz más lento que una de release (el JIT y AOT optimizan menos).
        r.metrics["app_debuggable"] = (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        r.metrics["abis"] = p.abis
        r.metrics["cores"] = p.cores
        r.metrics["little_cores"] = p.littleCores
        r.metrics["clusters"] = p.clusters.map { linkedMapOf("cores" to it.cores, "max_khz" to it.maxKhz, "capacity" to it.capacity) }
        r.metrics["recommended_llama_threads"] = p.recommendedLlamaThreads()
        r.metrics["llama_threads_now"] = PerfTuning.llamaThreads()
        r.metrics["llama_cpus_now"] = PerfTuning.llamaCpus()
        r.metrics["thermal_status"] = PerfTuning.thermalStatus()
        r.metrics["thermal_headroom_10s"] = PerfTuning.thermalHeadroom()
        r.metrics["gpu"] = gpuStrings()

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        r.metrics["ram_total_mb"] = mi.totalMem / 1048576.0
        r.metrics["ram_avail_mb"] = mi.availMem / 1048576.0
        r.metrics["app_heap_limit_mb"] = am.largeMemoryClass
        r.metrics["low_ram_device"] = am.isLowRamDevice
        val stat = StatFs(app.filesDir.absolutePath)
        r.metrics["storage_free_gb"] = stat.availableBytes / 1073741824.0

        val display = (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        r.metrics["display_refresh_hz"] = display.refreshRate
        r.metrics["display_modes"] = display.supportedModes.map { "${it.physicalWidth}x${it.physicalHeight}@${"%.0f".format(it.refreshRate)}" }.distinct()
        val dm = app.resources.displayMetrics
        r.metrics["screen_px"] = "${dm.widthPixels}x${dm.heightPixels}"
        r.metrics["screen_dp"] = "${(dm.widthPixels / dm.density).toInt()}x${(dm.heightPixels / dm.density).toInt()}"
        r.metrics["density"] = dm.density
        r.metrics["layout"] = if (minOf(dm.widthPixels, dm.heightPixels) / dm.density >= 600) "tablet" else "phone"

        r.metrics["llama_backends"] = RawJson(runCatching { LlamaCppInference.backendInfo() }.getOrDefault("null").ifBlank { "null" })
        val libDir = PerfTuning.nativeLibraryDir
        r.metrics["app_native_libs"] = libDir?.let { File(it).list()?.sorted() }
        r.metrics["system_gpu_npu_libs"] = SYSTEM_LIBS.filter { File(it).exists() }
        r.metrics["app_npu_libs"] = io.trazo.app.ai.LiteRtLmInference.npuLibraries(app.applicationInfo.nativeLibraryDir)
        r.metrics["broken_backends"] = BackendGuard.get(app).brokenKeys()
        r.metrics["installed_models"] = runCatching { LocalModelStore(app).models.value }.getOrDefault(emptyList()).map {
            linkedMapOf("file" to it.modelFile.name, "mb" to it.modelFile.length() / 1048576.0, "projector" to it.projectorFile?.name)
        }
        r.metrics["sampler_sources"] = ctx.sampler.sources()
    }

    /** Nombre de la GPU y su driver, con un contexto OpenGL ES mínimo fuera de pantalla. */
    private fun gpuStrings(): Map<String, String?> = runCatching {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(display, version, 0, version, 1)
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, configs, 0, 1, count, 0)
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, surface, surface, context)
        val out = linkedMapOf<String, String?>(
            "vendor" to GLES20.glGetString(GLES20.GL_VENDOR),
            "renderer" to GLES20.glGetString(GLES20.GL_RENDERER),
            "version" to GLES20.glGetString(GLES20.GL_VERSION),
        )
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        out
    }.getOrElse { mapOf("error" to it.message) }

    private companion object {
        val SYSTEM_LIBS = listOf(
            "/vendor/lib64/libOpenCL.so", "/system/vendor/lib64/libOpenCL.so", "/vendor/lib64/egl/libGLES_mali.so",
            "/vendor/lib64/libcdsprpc.so", "/vendor/lib64/libQnnHtp.so", "/vendor/lib64/libadsprpc.so",
            "/vendor/lib64/libneuronusdk_adapter.mtk.so", "/vendor/lib64/libneuron_adapter_mgvi.so",
            "/vendor/lib64/libapuwareutils_v2.mtk.so", "/vendor/lib64/mt6991/libneuron_runtime.8.so",
        )
    }
}
