package io.trazo.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.trazo.app.data.NotebookSummary
import io.trazo.app.data.UiStyle
import io.trazo.core.Folder
import io.trazo.core.FolderCatalog
import io.trazo.core.Notebook
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Orden de la lista de cuadernos. */
internal enum class NotebookSort(val label: String, val short: String) {
    RECENT("Recientes", "Recientes"), NAME("Nombre", "Nombre"), MANUAL("Manual (arrastrar)", "Manual")
}

/** Filtros de carpetas que no son una carpeta. */
internal const val FILTER_ALL = "\u0000todos"
internal const val FILTER_NONE = "\u0000sin-carpeta"

internal enum class ChipStyle { MATERIAL, DOT, TINTED, ISLAND, TAB }
internal enum class CardStyle { PLAIN, SPINE, BOXED, TINTED, FLOATING }

/** En qué se diferencia el inicio de cada estilo; el resto de la pantalla es común. */
internal data class HomeLook(
    val chips: ChipStyle,
    val card: CardStyle,
    val title: String = "Cuadernos",
    val greeting: String? = null,
    val titleSize: Int = 24,
    val searchHint: String = "Buscar cuadernos",
    val searchRadius: Dp = 24.dp,
    val searchBorder: Boolean = false,
    val searchFill: (ColorScheme) -> Color = { it.surfaceContainerHigh },
    /** Ancho sobre alto de la tapa: en los diseños es casi cuadrada y muestra el principio de la hoja. */
    val coverAspect: Float = 1.1f,
    val minCard: Dp = 196.dp,
    val gap: Dp = 24.dp,
    val margin: Dp = 40.dp,
    /** En tablet, las carpetas en una barra lateral. */
    val sidebar: Boolean = false,
    /** Lista en tabla en lugar de grilla de tapas. */
    val table: Boolean = false,
    /** En tablet, «Nuevo cuaderno» va en el encabezado y no flotando. */
    val newInHeader: Boolean = false,
)

internal fun homeLook(style: UiStyle): HomeLook = when (style) {
    UiStyle.CLASSIC -> HomeLook(
        ChipStyle.MATERIAL, CardStyle.PLAIN,
        coverAspect = Notebook.PAGE_WIDTH / Notebook.PAGE_HEIGHT, minCard = 168.dp, gap = 16.dp, margin = 24.dp,
    )
    UiStyle.PAPEL -> HomeLook(
        ChipStyle.DOT, CardStyle.SPINE, titleSize = 40, searchHint = "Buscar en tus notas",
        searchBorder = true, searchFill = { it.surfaceBright },
    )
    UiStyle.GRAFITO -> HomeLook(
        ChipStyle.DOT, CardStyle.BOXED, title = "Todos los cuadernos", titleSize = 28, searchHint = "Buscar",
        searchRadius = 10.dp, searchBorder = true, searchFill = { it.surfaceContainer },
        coverAspect = 1.06f, minCard = 190.dp, gap = 20.dp, margin = 32.dp, sidebar = true, newInHeader = true,
    )
    UiStyle.PASTEL -> HomeLook(
        ChipStyle.TINTED, CardStyle.TINTED, title = "Mis cuadernos", greeting = "¡Hola de nuevo!", titleSize = 36,
        searchHint = "Buscar notas", searchFill = { it.surfaceBright }, gap = 24.dp,
    )
    UiStyle.SUIZO -> HomeLook(
        ChipStyle.TAB, CardStyle.PLAIN, titleSize = 56, searchHint = "Buscar", searchRadius = 0.dp,
        searchFill = { it.surface }, margin = 40.dp, table = true, newInHeader = true,
    )
    UiStyle.FLOTANTE -> HomeLook(
        ChipStyle.ISLAND, CardStyle.FLOATING, searchRadius = 14.dp, searchFill = { it.surfaceContainerHighest },
        coverAspect = 1.35f, gap = 20.dp, margin = 32.dp,
    )
}

/** Borde de las islas, tarjetas y controles claros. */
internal fun hairline(scheme: ColorScheme) = BorderStroke(1.dp, scheme.outlineVariant)

/** Fondo y tinta pastel de una carpeta. */
internal fun pastelFill(folder: Folder?): Color =
    if (folder == null) PastelNoFolder else lerp(Color.White, Color(folder.colorArgb.toInt()), 0.18f)

internal fun pastelInk(folder: Folder?): Color =
    if (folder == null) PastelNoFolderInk else lerp(Color(folder.colorArgb.toInt()), Color.Black, 0.45f)

/** Lo que muestra una tarjeta, calculado una sola vez al cargar la lista. */
@Immutable
internal class HomeItem(
    val nb: NotebookSummary,
    val folder: Folder?,
    val date: String,
) {
    val sheets = if (nb.pageCount == 1) "1 hoja" else "${nb.pageCount} hojas"
    val meta = "$sheets · $date"
    val initial = nb.name.trim().take(1).uppercase()
}

internal fun homeItems(items: List<NotebookSummary>, folders: FolderCatalog, now: Long = System.currentTimeMillis()): List<HomeItem> {
    val byId = folders.folders.associateBy { it.id }
    val dates = WhenText(now)
    return items.map { HomeItem(it, byId[it.folderId], dates(it.updatedAt)) }
}

/** Cuántos cuadernos hay en cada filtro; una carpeta cuenta también los de sus subcarpetas. */
internal fun folderCounts(items: List<HomeItem>, folders: FolderCatalog): Map<String, Int> {
    val direct = items.groupingBy { it.folder?.id ?: FILTER_NONE }.eachCount()
    return buildMap {
        put(FILTER_ALL, items.size)
        put(FILTER_NONE, direct[FILTER_NONE] ?: 0)
        folders.folders.forEach { f -> put(f.id, folders.descendants(f.id).sumOf { direct[it] ?: 0 }) }
    }
}

/** "ahora", "hace 5 min", "ayer"… en castellano, como el resto de la interfaz. */
internal class WhenText(private val now: Long) {
    private val spanish = Locale("es")
    private val short = SimpleDateFormat("d MMM", spanish)
    private val long = SimpleDateFormat("d MMM yyyy", spanish)
    private val calendar = Calendar.getInstance()
    private val thisYear = year(now)

    private fun year(time: Long) = calendar.run { timeInMillis = time; get(Calendar.YEAR) }

    operator fun invoke(time: Long): String {
        val ago = now - time
        return when {
            ago < DateUtils.MINUTE_IN_MILLIS -> "ahora"
            ago < DateUtils.HOUR_IN_MILLIS -> "hace ${ago / DateUtils.MINUTE_IN_MILLIS} min"
            ago < DateUtils.DAY_IN_MILLIS -> "hace ${ago / DateUtils.HOUR_IN_MILLIS} h"
            ago < 2 * DateUtils.DAY_IN_MILLIS -> "ayer"
            ago < DateUtils.WEEK_IN_MILLIS -> "hace ${ago / DateUtils.DAY_IN_MILLIS} días"
            else -> (if (year(time) == thisYear) short else long).format(Date(time))
        }
    }
}
