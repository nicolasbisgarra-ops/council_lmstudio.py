package io.trazo.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.trazo.app.data.NotebookSummary
import io.trazo.app.ink.PaperColors
import io.trazo.app.trazo
import io.trazo.core.Notebook
import io.trazo.core.TrazoFormat
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Cómo se dibuja una tapa: con esto y el estado del archivo queda determinada la imagen. */
data class CoverLook(val width: Int, val colors: PaperColors, val density: Float)

/**
 * Las miniaturas de la primera hoja, guardadas como PNG en la caché: el inicio no decodifica tinta salvo para
 * las tapas que faltan. Nombre: cuaderno, estado del archivo, aspecto y ancho.
 */
class HomeCovers(private val dir: File) {
    private val permits = Semaphore(2)
    private val memory = object : LruCache<String, ImageBitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** La tapa si ya está en memoria. */
    fun cached(nb: NotebookSummary, look: CoverLook): ImageBitmap? = memory.get(name(nb, look))

    /** La tapa de [nb]; si no está guardada se dibuja ahora. Cancelable mientras espera su turno. */
    suspend fun cover(nb: NotebookSummary, look: CoverLook): ImageBitmap? = cached(nb, look) ?: permits.withPermit {
        withContext(Dispatchers.IO) {
            val name = name(nb, look)
            val file = File(dir, name)
            val stored = if (file.isFile) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
            if (stored != null) return@withContext stored.also { memory.put(name, it) }
            val json = nb.thumbnail.readJson()
            ensureActive()
            val page = json?.let { runCatching { TrazoFormat.decodePage(it) }.getOrNull() }
            ensureActive()
            // Una hoja ilegible (o sin memoria para dibujarla) deja la tapa en blanco, y no se guarda.
            val image = runCatching { render(page?.allInk.orEmpty(), nb, look) }.getOrNull() ?: return@withContext null
            if (page != null) {
                memory.put(name, image)
                runCatching { store(image, name) }
            }
            image
        }
    }

    /** Borra las tapas de los cuadernos que ya no existen y los temporales abandonados. */
    fun prune(ids: Collection<String>, now: Long = System.currentTimeMillis()) {
        val alive = ids.mapTo(HashSet()) { prefix(it) }
        for (f in dir.listFiles().orEmpty()) {
            val abandoned = f.name.endsWith(".tmp") && now - f.lastModified() > 60_000L
            if (abandoned || f.name.substringBefore('-') !in alive) f.delete()
        }
    }

    private fun render(ink: List<io.trazo.core.InkStroke>, nb: NotebookSummary, look: CoverLook): ImageBitmap {
        val height = (look.width * Notebook.PAGE_HEIGHT / Notebook.PAGE_WIDTH).roundToInt()
        val image = ImageBitmap(look.width, height)
        CanvasDrawScope().draw(
            Density(look.density), LayoutDirection.Ltr, Canvas(image), Size(look.width.toFloat(), height.toFloat()),
        ) { drawPageThumbnail(ink, nb.paper, look.colors) }
        return image
    }

    private fun store(image: ImageBitmap, name: String) {
        dir.mkdirs()
        val (id, stamp, tone) = name.split('-')
        val temp = File.createTempFile("$id-", ".tmp", dir)
        val written = temp.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!written || !temp.renameTo(File(dir, name))) {
            temp.delete()
            return
        }
        // Las de un estado anterior del cuaderno o de otro tono ya no sirven; otros anchos sí.
        for (f in dir.listFiles().orEmpty()) {
            if (f.name.endsWith(".png") && f.name.startsWith("$id-") && !f.name.startsWith("$id-$stamp-$tone-")) f.delete()
        }
    }

    private fun name(nb: NotebookSummary, look: CoverLook): String {
        val tone = hash("$RENDER ${nb.paper} ${look.colors} ${look.density}")
        return "${prefix(nb.id)}-${nb.stamp}-$tone-${look.width}.png"
    }

    private fun prefix(id: String) = hash(id)

    private fun hash(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    private companion object {
        /** Subir si cambia el dibujo de la miniatura: la caché sobrevive a las actualizaciones. */
        const val RENDER = 1
        const val MEMORY_BYTES = 32 * 1024 * 1024
    }
}

/** La primera hoja como tapa: el papel solo hasta que la imagen está lista. */
@Composable
fun HomeCover(nb: NotebookSummary, colors: PaperColors, modifier: Modifier = Modifier) {
    val covers = LocalContext.current.trazo.homeCovers
    val density = LocalDensity.current.density
    BoxWithConstraints(modifier) {
        // De a 8 px: un cambio mínimo de ancho no vuelve a dibujar la tapa.
        val look = CoverLook((constraints.maxWidth.coerceIn(8, 1024) + 7) / 8 * 8, colors, density)
        val image by produceState(covers.cached(nb, look), nb, look) {
            covers.cover(nb, look)?.let { value = it }
        }
        // Si la tapa es más baja que la hoja, se ve el principio de la hoja.
        image?.let { Image(it, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop) }
            ?: PageThumbnail(emptyList(), nb.paper, colors, Modifier.fillMaxSize())
    }
}
