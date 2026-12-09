package io.trazo.app.data

import android.content.Context
import android.content.SharedPreferences
import io.trazo.app.ui.EditorTool
import io.trazo.core.Brush
import io.trazo.core.DEFAULT_INK_COLOR
import io.trazo.core.MathNotes
import io.trazo.core.ImagePreset
import io.trazo.core.Paper
import io.trazo.core.PaperRows
import io.trazo.core.ShapeKind
import io.trazo.core.settings.SymbolColors
import io.trazo.core.settings.ToolPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tema de la interfaz. OLED usa negro puro. */
enum class ThemeMode(val label: String) { SYSTEM("Sistema"), DARK("Oscuro"), LIGHT("Claro"), OLED("OLED") }

/**
 * Estilo visual de toda la app. CLASSIC respeta el tema (claro/oscuro/OLED) y el acento elegidos; los
 * demás traen su propia paleta, letras, formas y hoja (Grafito es oscuro, el resto claros).
 */
enum class UiStyle(val label: String, val summary: String) {
    CLASSIC("Clásico", "Usa el tema y el acento que elijas"),
    PAPEL("Papel", "Crema, tinta azul y títulos con serifa"),
    GRAFITO("Grafito", "Oscuro con acento lima"),
    PASTEL("Pastel", "Claro, redondeado y coral"),
    SUIZO("Suizo", "Blanco y negro, grilla estricta y rojo"),
    FLOTANTE("Flotante", "Gris claro, paneles flotantes y violeta"),
}

/** Color de la hoja: el que corresponde al tema de la interfaz, o siempre clara u oscura. */
enum class PaperTone(val label: String) { THEME("Tema"), LIGHT("Clara"), DARK("Oscura"), OLED("Negra OLED") }

/** Goma de área (borra lo que toca y parte los trazos) o de trazo (borra trazos enteros). */
enum class EraserMode(val label: String) { AREA("Área"), STROKE("Trazo") }

/** Qué hace el botón lateral del lápiz mientras se mantiene apretado. */
enum class SideButtonAction(val label: String) { ERASER("Goma"), LASSO("Lazo"), NONE("Nada") }

/** Acento "Mañana": ámbar con un segundo tono azul. */
const val DEFAULT_ACCENT: Int = 0xFF9A7C42.toInt()
const val DEFAULT_ACCENT_2: Int = 0xFF3D75E6.toInt()
const val DEFAULT_HIGHLIGHTER: Int = 0xFFFFE066.toInt()

/** Color del resaltador con la opacidad elegida en el canal alfa (nunca FF: FF es "por omisión"). */
fun TrazoSettings.highlighterInk(): Int =
    (highlighterColor and 0xFFFFFF) or ((highlighterOpacity * 255 / 100).coerceIn(1, 0xFE) shl 24)

/** Colores rápidos de la barra: tinta, azul, rojo, verde y violeta. */
val DEFAULT_QUICK_COLORS: List<Int> = listOf(
    DEFAULT_INK_COLOR, 0xFF1E4FA0.toInt(), 0xFFB3261E.toInt(), 0xFF2E7D32.toInt(), 0xFF6A3FA0.toInt(),
)

/** Los dos colores que alternan dos clics del botón del lápiz en el aire: tinta y azul. */
val DEFAULT_SWAP_COLORS: List<Int> = listOf(DEFAULT_INK_COLOR, 0xFF1E4FA0.toInt())

/** Dónde va una barra del editor: pegada a un borde o suelta (cuadrado compacto). */
enum class BarDock { TOP, BOTTOM, LEFT, RIGHT, FREE }

/** Ajustes globales. Valores iniciales de diseño, no medidos con S Pen real (ver DECISIONES.md). */
data class TrazoSettings(
    val holdMillis: Long = 500L,
    val tremorRadiusDp: Float = 6f,
    val eraserRadiusDp: Float = 12f,
    val fingerDraws: Boolean = false,
    val gesturesEnabled: Boolean = true,
    val paper: Paper = Paper.LINES,
    val penColor: Int = DEFAULT_INK_COLOR,
    val penWidth: Float = 3f,
    val showHoldIndicator: Boolean = true,
    val haptics: Boolean = true,
    /** Un zigzag apretado encima de lo escrito lo borra. */
    val scratchToErase: Boolean = true,
    /** Cuando el usuario corrige o enseña un gesto en la hoja, se guarda como ejemplo del patrón. */
    val learnFromCorrections: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val uiStyle: UiStyle = UiStyle.CLASSIC,
    val accent: Int = DEFAULT_ACCENT,
    val accent2: Int = DEFAULT_ACCENT_2,
    /** Punta de la pluma. */
    val brush: Brush = Brush.PEN,
    val highlighterColor: Int = DEFAULT_HIGHLIGHTER,
    val highlighterWidth: Float = 14f,
    /** Opacidad del resaltador en %: va en el canal alfa del color de cada trazo. */
    val highlighterOpacity: Int = 40,
    /** Alinear lo reconocido con las formas del mismo renglón (y los cierres con su apertura). */
    val autoAlign: Boolean = true,
    /** Renglones que ocupan potencias, paréntesis, corchetes, ∫…: 1–3; 0 = automático. */
    val rows: Int = 0,
    /** Cuentas en la hoja: el resultado aparece solo después de un «=» al final del renglón. */
    val mathNotes: Boolean = true,
    /** Color de lo autocompletado (resultados de las cuentas). */
    val mathResultColor: Int = MathNotes.DEFAULT_RESULT_COLOR,
    val shape: ShapeKind = ShapeKind.LINE,
    val eraserMode: EraserMode = EraserMode.AREA,
    val sideButton: SideButtonAction = SideButtonAction.ERASER,
    val quickColors: List<Int> = DEFAULT_QUICK_COLORS,
    val paperTone: PaperTone = PaperTone.THEME,
    val swapColors: List<Int> = DEFAULT_SWAP_COLORS,
    // Orden y visibilidad de la barra y del aro de la ruleta.
    val toolbarTools: List<EditorTool> = DEFAULT_TOOLBAR_TOOLS,
    val wheelItems: List<WheelEntry> = DEFAULT_WHEEL_ITEMS,
    val toolbarButtonSize: ToolbarButtonSize = ToolbarButtonSize.MEDIUM,
    /** Barra de herramientas y barra de la selección: borde o suelta, y dónde quedó suelta (0..1 de la pantalla). */
    val toolbarDock: BarDock = BarDock.TOP,
    val toolbarFree: Pair<Float, Float> = 0.05f to 0.15f,
    val selectionDock: BarDock = BarDock.BOTTOM,
    val selectionFree: Pair<Float, Float> = 0.7f to 0.6f,
    /** Ajuste que se aplica solo al pegar o importar una imagen, según la hoja sea clara u oscura. */
    val imagePresetLight: ImagePreset = ImagePreset.DOCUMENT,
    val imagePresetDark: ImagePreset = ImagePreset.DARK,
    /** Ancho del chat de revisión en dp; 0 = el de por omisión (según la pantalla). */
    val chatWidthDp: Float = 0f,
    /** Tamaño de la letra del chat en sp (12..24). */
    val chatFontSp: Float = 16f,
    /** Cómo contesta el chat: corregir, resolver y corregir, solo resolver o solo pistas. */
    val chatMode: io.trazo.ai.ChatMode = io.trazo.ai.ChatMode.CORRECT,
    /** Color fijo por símbolo/operador (id de patrón → ARGB); sin entrada = el color de la pluma. */
    val symbolColors: Map<String, Int> = SymbolColors.defaults,
    /** Lugar fijo de cada pareja de opciones ambiguas (pareja → id que va a la izquierda), ver [io.trazo.core.settings.AmbiguityLayout]. */
    val ambiguityOrder: Map<String, String> = emptyMap(),
    /** Registro local de rendimiento del dispositivo (no sale del equipo salvo que se comparta). */
    val deviceLog: Boolean = true,
)

/** Nombre visible de cada ajuste de imagen. */
val ImagePreset.label: String
    get() = when (this) {
        ImagePreset.NONE -> "Sin ajuste"
        ImagePreset.DOCUMENT -> "Documento"
        ImagePreset.DARK -> "Modo oscuro"
    }

/** El ajuste por defecto para una hoja clara u oscura. */
fun TrazoSettings.imagePreset(darkPaper: Boolean): ImagePreset = if (darkPaper) imagePresetDark else imagePresetLight

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("trazo_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<TrazoSettings> = _settings.asStateFlow()

    private fun read() = TrazoSettings(
        holdMillis = prefs.getLong("holdMillis", 500L).coerceIn(100L, 1000L), // rango de Preferencias
        tremorRadiusDp = prefs.getFloat("tremorRadiusDp", 6f),
        eraserRadiusDp = prefs.getFloat("eraserRadiusDp", 12f),
        fingerDraws = prefs.getBoolean("fingerDraws", false),
        gesturesEnabled = prefs.getBoolean("gesturesEnabled", true),
        paper = prefs.enum("paper", Paper.LINES),
        penColor = prefs.getInt("penColor", DEFAULT_INK_COLOR),
        penWidth = prefs.getFloat("penWidth", 3f),
        showHoldIndicator = prefs.getBoolean("showHoldIndicator", true),
        haptics = prefs.getBoolean("haptics", true),
        deviceLog = prefs.getBoolean("deviceLog", true),
        scratchToErase = prefs.getBoolean("scratchToErase", true),
        learnFromCorrections = prefs.getBoolean("learnFromCorrections", true),
        themeMode = prefs.enum("themeMode", ThemeMode.SYSTEM),
        uiStyle = prefs.enum("uiStyle", UiStyle.CLASSIC),
        accent = prefs.getInt("accent", DEFAULT_ACCENT),
        accent2 = prefs.getInt("accent2", DEFAULT_ACCENT_2),
        brush = prefs.enum("brush", Brush.PEN).takeIf { it != Brush.HIGHLIGHTER } ?: Brush.PEN,
        highlighterColor = prefs.getInt("highlighterColor", DEFAULT_HIGHLIGHTER),
        highlighterWidth = prefs.getFloat("highlighterWidth", 14f),
        highlighterOpacity = prefs.getInt("highlighterOpacity", 40).coerceIn(10, 90),
        autoAlign = prefs.getBoolean("autoAlign", true),
        rows = prefs.getInt("rows", 0).coerceIn(0, PaperRows.MAX_ROWS),
        mathNotes = prefs.getBoolean("mathNotes", true),
        mathResultColor = prefs.getInt("mathResultColor", MathNotes.DEFAULT_RESULT_COLOR),
        shape = prefs.enum("shape", ShapeKind.LINE),
        eraserMode = prefs.enum("eraserMode", EraserMode.AREA),
        sideButton = prefs.enum("sideButton", SideButtonAction.ERASER),
        quickColors = prefs.getString("quickColors", null)?.let(::parseColors)?.takeIf { it.size == DEFAULT_QUICK_COLORS.size }
            ?: DEFAULT_QUICK_COLORS,
        paperTone = prefs.enum("paperTone", PaperTone.THEME),
        swapColors = prefs.getString("swapColors", null)?.let(::parseColors)?.takeIf { it.size == 2 } ?: DEFAULT_SWAP_COLORS,
        toolbarTools = readToolbarTools(prefs.toolPreference("toolbarTools")),
        wheelItems = readWheelItems(prefs.toolPreference("wheelItems")),
        toolbarButtonSize = ToolbarButtonSize.entries.firstOrNull { it.name == prefs.toolPreference("toolbarButtonSize") }
            ?: ToolbarButtonSize.MEDIUM,
        toolbarDock = prefs.enum("toolbarDock", BarDock.TOP),
        toolbarFree = prefs.getFloat("toolbarFreeX", 0.05f) to prefs.getFloat("toolbarFreeY", 0.15f),
        selectionDock = prefs.enum("selectionDock", BarDock.BOTTOM),
        selectionFree = prefs.getFloat("selectionFreeX", 0.7f) to prefs.getFloat("selectionFreeY", 0.6f),
        imagePresetLight = prefs.enum("imagePresetLight", ImagePreset.DOCUMENT),
        imagePresetDark = prefs.enum("imagePresetDark", ImagePreset.DARK),
        chatWidthDp = prefs.getFloat("chatWidthDp", 0f).coerceAtLeast(0f),
        chatFontSp = prefs.getFloat("chatFontSp", 16f).coerceIn(12f, 24f),
        chatMode = io.trazo.ai.ChatMode.of(runCatching { prefs.getString("chatMode", null) }.getOrNull()),
        symbolColors = SymbolColors.read(runCatching { prefs.getString("symbolColors", null) }.getOrNull()),
        ambiguityOrder = io.trazo.core.settings.AmbiguityLayout.read(runCatching { prefs.getString("ambiguityOrder", null) }.getOrNull()),
    )

    fun update(transform: (TrazoSettings) -> TrazoSettings) {
        val next = transform(_settings.value)
        val s = next.copy(
            toolbarTools = normalizeToolbarTools(next.toolbarTools),
            wheelItems = normalizeWheelItems(next.wheelItems),
        )
        if (s != _settings.value) ActionTrace.act("settings:update")
        prefs.edit()
            .putLong("holdMillis", s.holdMillis)
            .putFloat("tremorRadiusDp", s.tremorRadiusDp)
            .putFloat("eraserRadiusDp", s.eraserRadiusDp)
            .putBoolean("fingerDraws", s.fingerDraws)
            .putBoolean("gesturesEnabled", s.gesturesEnabled)
            .putString("paper", s.paper.name)
            .putInt("penColor", s.penColor)
            .putFloat("penWidth", s.penWidth)
            .putBoolean("showHoldIndicator", s.showHoldIndicator)
            .putBoolean("haptics", s.haptics)
            .putBoolean("deviceLog", s.deviceLog)
            .putBoolean("scratchToErase", s.scratchToErase)
            .putBoolean("learnFromCorrections", s.learnFromCorrections)
            .putString("themeMode", s.themeMode.name)
            .putString("uiStyle", s.uiStyle.name)
            .putInt("accent", s.accent)
            .putInt("accent2", s.accent2)
            .putString("brush", s.brush.name)
            .putInt("highlighterColor", s.highlighterColor)
            .putFloat("highlighterWidth", s.highlighterWidth)
            .putInt("highlighterOpacity", s.highlighterOpacity)
            .putBoolean("autoAlign", s.autoAlign)
            .putInt("rows", s.rows)
            .putBoolean("mathNotes", s.mathNotes)
            .putInt("mathResultColor", s.mathResultColor)
            .putString("shape", s.shape.name)
            .putString("eraserMode", s.eraserMode.name)
            .putString("sideButton", s.sideButton.name)
            .putString("quickColors", s.quickColors.joinToString(",") { Integer.toHexString(it) })
            .putString("paperTone", s.paperTone.name)
            .putString("swapColors", s.swapColors.joinToString(",") { Integer.toHexString(it) })
            .putString("toolbarTools", ToolPreferences.serializeToolbar(s.toolbarTools.map { it.name }))
            .putString("wheelItems", ToolPreferences.serializeWheel(s.wheelItems.map { it.name }))
            .putString("toolbarButtonSize", s.toolbarButtonSize.name)
            .putString("toolbarDock", s.toolbarDock.name)
            .putFloat("toolbarFreeX", s.toolbarFree.first)
            .putFloat("toolbarFreeY", s.toolbarFree.second)
            .putString("selectionDock", s.selectionDock.name)
            .putFloat("selectionFreeX", s.selectionFree.first)
            .putFloat("selectionFreeY", s.selectionFree.second)
            .putString("imagePresetLight", s.imagePresetLight.name)
            .putString("imagePresetDark", s.imagePresetDark.name)
            .putFloat("chatWidthDp", s.chatWidthDp)
            .putFloat("chatFontSp", s.chatFontSp.coerceIn(12f, 24f))
            .putString("chatMode", s.chatMode.name)
            .putString("symbolColors", SymbolColors.serialize(s.symbolColors))
            .putString("ambiguityOrder", io.trazo.core.settings.AmbiguityLayout.serialize(s.ambiguityOrder))
            .apply()
        _settings.value = s
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

    /** También tolera un tipo de preferencia incorrecto, como un valor viejo o importado. */
    private fun SharedPreferences.toolPreference(key: String): String? =
        runCatching { getString(key, null) }.getOrNull()

    private fun parseColors(csv: String): List<Int>? =
        runCatching { csv.split(",").map { it.trim().toLong(16).toInt() } }.getOrNull()
}
