package io.trazo.app.bench

import android.content.Context
import android.view.View
import android.view.Window
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** Lo que la pantalla de la prueba le ofrece a las pruebas que necesitan dibujar en pantalla. */
interface BenchHost {
    val hostWindow: Window
    /** Muestra [view] a pantalla completa (o del ancho y alto dados, en píxeles) encima de la prueba. */
    suspend fun showView(view: View, widthPx: Int? = null, heightPx: Int? = null)
    suspend fun hideView()
    /** Muestra un aviso arriba de la vista (por ejemplo, la cuenta regresiva de la prueba del S Pen). */
    fun setBanner(text: String?)
    /** true si la persona tocó «Saltar» desde la última vez que se preguntó. */
    fun consumeSkip(): Boolean
}

class BenchContext(
    val app: Context,
    val host: BenchHost?,
    val sampler: SystemSampler,
    val quick: Boolean,
    val workDir: File,
    private val onProgress: (String) -> Unit,
) {
    fun progress(text: String) = onProgress(text)

    suspend fun checkActive() = currentCoroutineContext().ensureActive()

    /** Elige la cantidad para la prueba rápida o la completa. */
    fun <T> pick(full: T, quick: T): T = if (this.quick) quick else full
}

/** Una parte de la prueba. [id] es estable entre corridas (sirve para retomar tras un cierre). */
abstract class BenchTest(val id: String, val title: String) {
    /** Duración aproximada en la prueba completa (para mostrar). */
    open val approxSeconds: Int = 30
    abstract suspend fun run(ctx: BenchContext, r: TestResult)
}

inline fun timeMs(block: () -> Unit): Double {
    val t = System.nanoTime()
    block()
    return (System.nanoTime() - t) / 1e6
}
