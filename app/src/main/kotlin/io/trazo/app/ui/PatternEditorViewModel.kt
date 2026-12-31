package io.trazo.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import io.trazo.app.trazo
import io.trazo.core.Affine
import io.trazo.core.AutoAlign
import io.trazo.core.GestureExamples
import io.trazo.core.History
import io.trazo.core.IdGenerator
import io.trazo.core.InkController
import io.trazo.core.InkEvent
import io.trazo.core.InkPattern
import io.trazo.core.InkStroke
import io.trazo.core.OutputSizing
import io.trazo.core.PageState
import io.trazo.core.PaperRows
import io.trazo.core.PatternUpgrades
import io.trazo.core.ShapeKind
import io.trazo.core.Stretch
import io.trazo.core.Tool
import io.trazo.core.bounds
import io.trazo.core.transformed
import java.util.IdentityHashMap

/**
 * Lienzo pequeño editable (gesto, salida o prueba). La tinta guardada de un patrón empieza en la esquina y en
 * cualquier tamaño: acá se muestra en el medio y a escala del lienzo, y [ink] la devuelve como estaba.
 */
class Pad(ink: List<InkStroke> = emptyList(), patterns: () -> List<InkPattern> = { emptyList() }, recognize: Boolean = false) {
    private val move: Affine = if (ink.isEmpty()) Affine.IDENTITY else ink.bounds().let { b ->
        val side = maxOf(b.width, b.height)
        val s = if (side < 1f) 1f else (SIZE * FILL / side).coerceAtMost(MAX_ZOOM)
        Affine(a = s, d = s, tx = SIZE / 2 - s * (b.left + b.right) / 2, ty = SIZE / 2 - s * (b.top + b.bottom) / 2)
    }
    /** El trazo original de cada uno que no se tocó: abrir y guardar un patrón no le cambia ni un decimal. */
    private val original = IdentityHashMap<InkStroke, InkStroke>()

    val controller = InkController(PageState(ink.map { s -> s.transformed(move).also { original[it] = s } }), History(), patterns).apply {
        recognitionEnabled = recognize
        // Un gesto puede ser un garabato: en el editor nunca se tacha para borrar.
        scratchToErase = false
        // Lo que se agrega queda, al guardar, con el mismo grosor que lo demás.
        width = 3f * move.a
    }
    /** Los trazos donde se ven en el lienzo. */
    val strokes: List<InkStroke> get() = controller.page.strokes

    /** Los trazos para guardar en el patrón. */
    fun ink(): List<InkStroke> {
        val s = 1f / move.a
        val back = Affine(a = s, d = s, tx = -move.tx * s, ty = -move.ty * s)
        return strokes.map { original[it] ?: it.transformed(back) }
    }

    fun clear() {
        val all = strokes.toList()
        if (all.isNotEmpty()) controller.history.perform(controller.page, io.trazo.core.StrokeEdit(all, emptyList(), io.trazo.core.StrokeEdit.Kind.CLEAR))
        controller.attach(controller.page, controller.history)
    }

    companion object {
        /** Lado del lienzo, en unidades de la hoja. */
        const val SIZE = 400f
        /** Parte del lienzo que ocupa el lado mayor de lo que se abre. */
        private const val FILL = 0.6f
        private const val MAX_ZOOM = 4f
    }
}

/**
 * Editor izquierda/derecha: "Gesto a reconocer" (uno o varios ejemplos) y "Cómo quiero que quede".
 * Al guardar se crea un [InkPattern] nuevo; las notas existentes no cambian (tienen copias).
 */
class PatternEditorViewModel(
    app: Application,
    private val patternId: String?,
    seedGesture: List<InkStroke>? = null,
) : AndroidViewModel(app) {
    private val repo = app.trazo.repository
    private val settings = app.trazo.settings
    private val original = patternId?.let { id -> repo.patterns.value.firstOrNull { it.id == id } }

    var name by mutableStateOf(original?.name ?: "")
    var sizing by mutableStateOf(original?.sizing ?: OutputSizing.MATCH_HEIGHT)
    var outputScale by mutableFloatStateOf(original?.outputScale ?: 1f)
    var minScore by mutableFloatStateOf(original?.minScore ?: InkPattern.DEFAULT_MIN_SCORE)
    var customHold by mutableStateOf(original?.holdMillis != null)
    var holdMillis by mutableFloatStateOf((original?.holdMillis ?: 500L).coerceIn(100L, 1000L).toFloat())
    var elastic by mutableStateOf(original?.stretch != null)
    /** Sección de la biblioteca; null = "Mis patrones". */
    var category by mutableStateOf(original?.category)
    /** Cómo cuenta el patrón en las cuentas de la hoja ([InkPattern.unknown]). */
    var mathUse by mutableStateOf(MathUse.of(original?.unknown))
    /** Letra de la incógnita cuando [mathUse] es [MathUse.UNKNOWN]. */
    var unknownLetter by mutableStateOf(
        original?.unknown?.takeIf { it.isNotBlank() } ?: original?.name?.trim()?.takeIf { it.length == 1 && it[0].isLetter() } ?: "x",
    )
    /** Piso elegido a mano ([InkPattern.floor]); si no, el automático. */
    var customFloor by mutableStateOf(original?.floor != null)
    /** Puede salir del renglón (potencias, paréntesis, ∫…): ocupa los renglones elegidos en la barra. */
    var exceedsRowOverride by mutableStateOf(original?.exceedsRow)
    /** Lo que muestra el interruptor: lo marcado a mano o, si no, lo automático para este dibujo. */
    val exceedsRow: Boolean get() = exceedsRowOverride ?: draft()?.let { PaperRows.exceedsRow(it) } ?: false
    var floor by mutableFloatStateOf(original?.floor ?: (original?.let { AutoAlign.floor(it) } ?: 1f))
    /** Color fijo con que se escribe al reconocerse ([io.trazo.app.data.TrazoSettings.symbolColors]); null = el de la pluma. */
    var fixedColor by mutableStateOf(patternId?.let { io.trazo.core.settings.SymbolColors.colorFor(settings.settings.value.symbolColors, it) })
    var revision by mutableIntStateOf(0)
        private set
    var testResult by mutableStateOf<String?>(null)

    val gestureExamples = mutableStateListOf<Pad>().apply {
        // Un gesto enseñado desde la hoja llega como primer ejemplo.
        val initial = original?.gestureExamples ?: listOf(seedGesture?.let { GestureExamples.normalize(it) } ?: emptyList())
        initial.forEach { add(Pad(it)) }
    }
    var currentExample by mutableIntStateOf(0)
    val output = Pad(original?.outputInk ?: emptyList())
    /** Herramienta con que se dibuja la salida. */
    var outputTool by mutableStateOf(OutputTool.PEN)
        private set

    fun selectOutputTool(t: OutputTool) {
        outputTool = t
        output.controller.tool = t.tool
        t.shape?.let { output.controller.shape = it }
    }
    val testPad = Pad(patterns = { listOfNotNull(draft()) }, recognize = true)

    init {
        val bump: (InkEvent) -> Unit = { if (it == InkEvent.PageChanged) revision++ }
        gestureExamples.forEach { it.controller.addListener(bump) }
        output.controller.addListener(bump)
        testPad.controller.addListener { e ->
            testResult = when (e) {
                is InkEvent.Converted -> "Reconocido (${"%.0f".format(e.score * 100)} %)"
                is InkEvent.Ambiguous -> "Dudoso: no se convierte"
                is InkEvent.NotRecognized -> "No reconocido: se conserva la escritura"
                else -> testResult
            }
        }
    }

    val isNew get() = original == null
    val isBuiltIn get() = original?.builtIn == true

    fun addExample() {
        gestureExamples += Pad().also { pad -> pad.controller.addListener { if (it == InkEvent.PageChanged) revision++ } }
        currentExample = gestureExamples.lastIndex
    }

    fun removeCurrentExample() {
        if (gestureExamples.size <= 1) { gestureExamples[0].clear(); return }
        gestureExamples.removeAt(currentExample)
        currentExample = currentExample.coerceAtMost(gestureExamples.lastIndex)
        revision++
    }

    /** Patrón con el estado actual o null si falta dibujar el gesto o la salida. */
    fun draft(): InkPattern? {
        val examples = gestureExamples.map { it.ink() }.filter { it.isNotEmpty() }
        val out = output.ink()
        if (examples.isEmpty() || out.isEmpty()) return null
        val base = InkPattern(
            id = original?.id ?: "draft",
            name = name.ifBlank { PatternUpgrades.UNNAMED },
            gestureExamples = examples,
            outputInk = out,
            sizing = sizing,
            outputScale = outputScale,
            minScore = minScore,
            holdMillis = if (customHold) holdMillis.toLong() else null,
            enabled = original?.enabled ?: true,
            builtIn = original?.builtIn ?: false,
            category = category,
            stretch = stretchFor(out),
            floor = if (customFloor) floor else null,
            unknown = when (mathUse) {
                MathUse.AUTO -> null
                MathUse.NONE -> ""
                MathUse.UNKNOWN -> unknownLetter.trim().firstOrNull { it.isLetter() }?.toString()
            },
        )
        // Igual que el de fábrica = sin marca, así sigue al automático.
        return base.copy(exceedsRow = exceedsRowOverride?.takeIf { it != PaperRows.exceedsRow(base) })
    }

    /** Zona elástica que se guardaría con [out]: la del patrón si la salida no cambió, si no la detectada. */
    private fun stretchFor(out: List<InkStroke>): Stretch? {
        if (!elastic || out.isEmpty()) return null
        return original?.takeIf { PatternUpgrades.sameInk(out, it.outputInk) }?.stretch ?: Stretch.detectBar(out)
    }

    /** La barra elástica está activada pero la salida no tiene una barra a la derecha. */
    fun elasticMissing(): Boolean {
        revision
        return elastic && output.strokes.isNotEmpty() && stretchFor(output.ink()) == null
    }

    fun canSave(): Boolean { revision; return draft() != null }

    fun save(): Boolean {
        val d = draft() ?: return false
        val saved = if (original == null) d.copy(id = IdGenerator.RANDOM.next()) else d
        repo.upsertPattern(saved)
        val color = fixedColor
        settings.update { st ->
            // Sin color se borra también la clave corta de los signos («mas» para «preset-mas»).
            val short = saved.id.removePrefix(io.trazo.core.PresetPatterns.PREFIX).takeIf { it != saved.id }
            st.copy(symbolColors = if (color == null) st.symbolColors - saved.id - listOfNotNull(short).toSet() else st.symbolColors + (saved.id to color))
        }
        return true
    }

    fun clearTest() { testPad.clear(); testResult = null }
}

/** Uso de un patrón en las cuentas de la hoja. */
enum class MathUse(val label: String) {
    AUTO("Automático"),
    UNKNOWN("Incógnita"),
    NONE("No usar en cuentas");

    companion object {
        fun of(unknown: String?) = when {
            unknown == null -> AUTO
            unknown.isBlank() -> NONE
            else -> UNKNOWN
        }
    }
}

/** Herramientas del lienzo de salida del editor. */
enum class OutputTool(val label: String, val tool: Tool, val shape: ShapeKind? = null) {
    PEN("Pluma", Tool.PEN),
    LINE("Línea", Tool.SHAPE, ShapeKind.LINE),
    ARROW("Flecha", Tool.SHAPE, ShapeKind.ARROW),
    RECTANGLE("Rectángulo", Tool.SHAPE, ShapeKind.RECTANGLE),
    ELLIPSE("Elipse", Tool.SHAPE, ShapeKind.ELLIPSE),
    TRIANGLE("Triángulo", Tool.SHAPE, ShapeKind.TRIANGLE),
    ERASER("Goma", Tool.ERASER),
    LASSO("Lazo", Tool.LASSO),
    PAN("Mover", Tool.PAN),
}
