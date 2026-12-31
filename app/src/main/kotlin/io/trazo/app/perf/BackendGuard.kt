package io.trazo.app.perf

import android.content.Context
import java.io.File

/**
 * Protege contra un motor que cierra la app de golpe (un fallo nativo de la GPU o del NPU no se puede atrapar):
 * antes de iniciar un backend se anota «probando X»; si la app se reinicia con esa nota todavía puesta, X se
 * marca como roto en este equipo y la próxima vez se usa el siguiente (NPU → GPU → CPU).
 *
 * Se guarda en `files/perf/backends/`: un archivo por backend.
 */
class BackendGuard(root: File) {
    private val dir = File(root, "perf/backends").apply { mkdirs() }

    private fun pending(key: String) = File(dir, "$key.pending")
    private fun broken(key: String) = File(dir, "$key.broken")

    /** Revisa notas de un arranque anterior: lo que quedó «probando» se cerró de golpe. */
    init {
        dir.listFiles { f -> f.name.endsWith(".pending") }.orEmpty().forEach { f ->
            runCatching { File(dir, f.name.removeSuffix(".pending") + ".broken").writeText(f.readText()) }
            f.delete()
        }
    }

    fun isBroken(key: String): Boolean = broken(key).exists()

    /** Por qué quedó marcado (el momento y lo que se estaba probando); null si no está roto. */
    fun brokenNote(key: String): String? = broken(key).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    /** Corre [block] marcado como «probando [key]»; si termina (bien o con excepción) se borra la marca. */
    fun <T> attempt(key: String, note: String, block: () -> T): T {
        val marker = pending(key)
        runCatching { marker.writeText("${System.currentTimeMillis()} $note") }
        try {
            return block()
        } finally {
            marker.delete()
        }
    }

    private fun verified(key: String) = File(dir, "$key.ok")

    /** Ya generó una respuesta completa en este equipo: desde ahí no se vigila más. */
    fun isVerified(key: String): Boolean = verified(key).exists()

    /**
     * Para una generación (que puede ser suspendida): se anota solo hasta la primera respuesta completa con
     * [key]; después ya no (así cerrar la app a mitad de una respuesta no marca como roto un backend que ya
     * anduvo). Uso: `val watching = guard.begin(...)`, generar, y `guard.end(key, watching, ok)` en un finally.
     */
    fun begin(key: String, note: String): Boolean {
        if (isVerified(key)) return false
        runCatching { pending(key).writeText("${System.currentTimeMillis()} $note") }
        return true
    }

    fun end(key: String, watching: Boolean, success: Boolean) {
        if (!watching) return
        pending(key).delete()
        if (success) runCatching { verified(key).writeText(System.currentTimeMillis().toString()) }
    }

    fun clear(key: String) {
        broken(key).delete()
        pending(key).delete()
        verified(key).delete()
    }

    fun clearAll() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    fun brokenKeys(): List<String> =
        dir.listFiles { f -> f.name.endsWith(".broken") }.orEmpty().map { it.name.removeSuffix(".broken") }.sorted()

    companion object {
        @Volatile private var instance: BackendGuard? = null

        fun get(context: Context): BackendGuard =
            instance ?: synchronized(this) { instance ?: BackendGuard(context.applicationContext.filesDir).also { instance = it } }
    }
}
