package io.trazo.app.ui

import android.graphics.Bitmap
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.trazo.core.math.FunctionPlot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/** Colores de las curvas, en orden: se distinguen bien en hoja clara y oscura. */
private val GRAPH_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFFE53935), Color(0xFF43A047), Color(0xFFFB8C00),
    Color(0xFF8E24AA), Color(0xFF00ACC1), Color(0xFF6D4C41), Color(0xFFD81B60),
)

/** Ventana visible del plano: centro y unidades por píxel en cada eje. */
private data class GraphView(val cx: Double, val cy: Double, val ux: Double, val uy: Double)

/** Desde este ancho los controles van al lado de la gráfica y no debajo. */
private const val TWO_PANE_DP = 720

/** Quietud antes de recalcular los puntos notables: moviendo la gráfica no se buscan. */
private const val NOTABLE_DELAY_MS = 80L

/**
 * Curvas ya muestreadas, en coordenadas del plano: al moverse o acercarse solo cambia la transformación
 * del dibujo, sin evaluar las funciones en cada cuadro.
 */
private class GraphCurve(val color: Color, val segments: List<FloatArray>)

/** Muestrea lo visible y media pantalla a cada lado (margen para arrastrar mientras se recalcula). */
private fun sampleCurves(v: GraphView, size: IntSize, fns: List<Pair<Color, FunctionPlot.Fn>>): List<GraphCurve> {
    val w = size.width * v.ux
    val h = size.height * v.uy
    val samples = (size.width / 1.5f).toInt().coerceIn(200, 4000) * 2
    return fns.map { (color, fn) ->
        GraphCurve(color, FunctionPlot.sample(fn, v.cx - w, v.cx + w, samples, v.cy - h / 2, v.cy + h / 2))
    }
}

/** Puntos notables de lo visible; [fns] lleva el índice de cada función escrita (para el color). */
private fun visibleNotables(v: GraphView, size: IntSize, fns: List<Pair<Int, FunctionPlot.Fn>>): List<FunctionPlot.Notable> {
    val a = v.cx - size.width / 2.0 * v.ux
    val b = v.cx + size.width / 2.0 * v.ux
    val yLo = v.cy - size.height / 2.0 * v.uy
    val yHi = v.cy + size.height / 2.0 * v.uy
    return FunctionPlot.notablePoints(fns.map { it.second }, a, b)
        .filter { it.y in yLo..yHi }
        .map { it.copy(fn = fns[it.fn].first, other = if (it.other >= 0) fns[it.other].first else -1) }
}

/**
 * Modo gráfica: una lista de funciones de x (se pueden agregar y quitar) dibujadas juntas sobre unos ejes
 * con grilla. Se mueve arrastrando, se acerca con dos dedos y «Ajustar» busca un alto que muestre todas.
 * «Poner en la hoja» inserta la gráfica como imagen debajo de la tinta.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GraphDialog(vm: EditorViewModel, darkPaper: Boolean, onDismiss: () -> Unit) {
    val saved = rememberSaveable { arrayListOf("x^2 - 2", "sin(x)") }
    val texts = remember { mutableStateListOf<String>().apply { addAll(saved) } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var view by remember { mutableStateOf<GraphView?>(null) }
    // Deslizadores: una letra libre («a·x² + b») es un parámetro que se mueve entre -10 y 10.
    val params = remember { mutableStateMapOf<String, Float>() }
    val names by remember { derivedStateOf { texts.flatMap { FunctionPlot.parameters(it) }.distinct() } }
    // Se compila al cambiar un texto o un parámetro, no en cada cuadro.
    val compiled by remember {
        derivedStateOf {
            val values = names.associateWith { (params[it] ?: 1f).toDouble() }
            texts.map { FunctionPlot.compile(it, values) }
        }
    }
    val fns by remember {
        derivedStateOf { compiled.mapIndexedNotNull { i, c -> (c as? FunctionPlot.Compiled.Ok)?.let { i to it.fn } } }
    }
    var showPoints by rememberSaveable { mutableStateOf(true) }
    var picked by remember { mutableStateOf<FunctionPlot.Notable?>(null) }
    var curves by remember { mutableStateOf<List<GraphCurve>>(emptyList()) }
    var notable by remember { mutableStateOf<List<FunctionPlot.Notable>>(emptyList()) }

    LaunchedEffect(Unit) {
        snapshotFlow { Triple(view, size, fns) }.conflate().collect { (v, sz, f) ->
            if (v == null || sz.width <= 0) return@collect
            curves = withContext(Dispatchers.Default) {
                sampleCurves(v, sz, f.map { (i, fn) -> GRAPH_COLORS[i % GRAPH_COLORS.size] to fn })
            }
        }
    }
    LaunchedEffect(showPoints, fns) {
        // Los puntos de las funciones anteriores ya no valen.
        notable = emptyList()
        picked = null
        if (!showPoints) return@LaunchedEffect
        snapshotFlow { view to size }.collectLatest { (v, sz) ->
            if (v == null || sz.width <= 0) return@collectLatest
            delay(NOTABLE_DELAY_MS)
            notable = withContext(Dispatchers.Default) { visibleNotables(v, sz, fns) }
        }
    }

    fun sync() { saved.clear(); saved.addAll(texts) }
    fun fit() {
        if (size.width <= 0 || size.height <= 0) return
        val ux = 20.0 / size.width
        val (lo, hi) = FunctionPlot.fitY(fns.map { it.second }, -10.0, 10.0)
        val uy = (hi - lo) / size.height
        // Si las escalas se parecen, se usa la misma: los círculos se ven redondos.
        val same = abs(uy / ux - 1) < 0.6
        view = GraphView(0.0, (lo + hi) / 2, ux, if (same) ux else uy)
    }
    LaunchedEffect(size) { if (view == null && size.width > 0) fit() }
    val density = LocalDensity.current.density

    val plot: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier.clipToBounds()
                .background(if (darkPaper) Color(0xFF15171A) else Color.White)
                .onSizeChanged { size = it }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val v = view ?: return@detectTransformGestures
                        val z = zoom.toDouble().coerceIn(0.5, 2.0)
                        // El punto bajo los dedos queda fijo al acercar.
                        val px = v.cx + (centroid.x - size.width / 2.0) * v.ux
                        val py = v.cy - (centroid.y - size.height / 2.0) * v.uy
                        val ux = (v.ux / z).coerceIn(1e-7, 1e5)
                        val uy = (v.uy / z).coerceIn(1e-7, 1e5)
                        view = GraphView(
                            px - (centroid.x - size.width / 2.0) * ux - pan.x * ux,
                            py + (centroid.y - size.height / 2.0) * uy + pan.y * uy,
                            ux, uy,
                        )
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { fit() }, onTap = { o ->
                        val v = view ?: return@detectTapGestures
                        val a = v.cx - size.width / 2.0 * v.ux
                        val yHi = v.cy + size.height / 2.0 * v.uy
                        fun distance(n: FunctionPlot.Notable): Double {
                            val dx = (n.x - a) / v.ux - o.x
                            val dy = (yHi - n.y) / v.uy - o.y
                            return dx * dx + dy * dy
                        }
                        // El punto notable más cercano al toque, si está a menos de 28 dp.
                        val hit = notable.minByOrNull(::distance)?.takeIf { distance(it) <= (28 * density) * (28 * density) }
                        picked = if (hit == picked) null else hit
                    })
                },
        ) {
            val path = remember { Path() }
            // La vista se lee recién al dibujar: arrastrar no recompone el diálogo.
            Canvas(Modifier.fillMaxSize()) {
                val v = view ?: return@Canvas
                drawGraph(v, curves, darkPaper, path)
                drawNotable(v, notable, picked, darkPaper)
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(names, key = { "p:$it" }) { name ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val value = params[name] ?: 1f
                    Text("$name = ${fmt(value.toDouble())}", fontFamily = FontFamily.Monospace, modifier = Modifier.width(96.dp))
                    Slider(
                        value = value,
                        onValueChange = { params[name] = Math.round(it * 10) / 10f },
                        valueRange = -10f..10f,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            itemsIndexed(texts) { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).background(GRAPH_COLORS[i % GRAPH_COLORS.size], CircleShape))
                    val err = (compiled.getOrNull(i) as? FunctionPlot.Compiled.Error)?.message
                    OutlinedTextField(
                        value = t,
                        onValueChange = { texts[i] = it; sync() },
                        singleLine = true,
                        label = { Text("y =") },
                        isError = err != null && t.isNotBlank(),
                        supportingText = if (err != null && t.isNotBlank()) {
                            { Text(err) }
                        } else null,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    IconButton(onClick = { texts.removeAt(i); sync() }) { Icon(Icons.Filled.Close, "Quitar") }
                }
            }
            item {
                StyledButton(onClick = { texts += ""; sync() }, enabled = texts.size < 8, kind = ButtonKind.TEXT) {
                    Icon(Icons.Filled.Add, null, Modifier.padding(end = 6.dp)); Text("Agregar función")
                }
                Text(
                    "Ej.: 2x^2 - 3, sin x, e^-x, |x|, a·x + b (con deslizadores). Toque un punto para ver sus coordenadas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp), shape = MaterialTheme.shapes.large) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
                val wide = maxWidth >= TWO_PANE_DP.dp
                val height = maxHeight
                Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Gráfica", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (wide) GraphActions(showPoints, onPoints = { showPoints = !showPoints }, onFit = ::fit, vm, size, view, curves, darkPaper, onDismiss)
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Cerrar") }
                    }
                    if (!wide) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GraphActions(showPoints, onPoints = { showPoints = !showPoints }, onFit = ::fit, vm, size, view, curves, darkPaper, onDismiss)
                    }
                    if (wide) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            controls(Modifier.width(320.dp).fillMaxHeight())
                            plot(Modifier.weight(1f).fillMaxHeight())
                        }
                    } else {
                        plot(Modifier.fillMaxWidth().weight(1f))
                        controls(Modifier.fillMaxWidth().heightIn(max = height * 0.4f).padding(top = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun GraphActions(
    showPoints: Boolean,
    onPoints: () -> Unit,
    onFit: () -> Unit,
    vm: EditorViewModel,
    size: IntSize,
    view: GraphView?,
    curves: List<GraphCurve>,
    darkPaper: Boolean,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current.density
    StyledButton(onClick = onPoints, kind = ButtonKind.TEXT) { Text(if (showPoints) "Ocultar puntos" else "Puntos notables") }
    StyledButton(onClick = onFit, kind = ButtonKind.TEXT) { Text("Ajustar") }
    StyledButton(onClick = {
        val v = view ?: return@StyledButton
        val png = renderPng(size, density, v, curves, darkPaper)
        vm.insertImageDirect({ ByteArrayInputStream(png) }, darkPaper)
        onDismiss()
    }, enabled = curves.isNotEmpty() && size.width > 0, kind = ButtonKind.TEXT) { Text("Poner en la hoja") }
}

private fun DrawScope.drawGraph(v: GraphView, curves: List<GraphCurve>, dark: Boolean, path: Path) {
    val w = size.width.toDouble()
    val h = size.height.toDouble()
    val a = v.cx - w / 2 * v.ux
    val b = v.cx + w / 2 * v.ux
    val yLo = v.cy - h / 2 * v.uy
    val yHi = v.cy + h / 2 * v.uy
    fun sx(x: Double) = ((x - a) / v.ux).toFloat()
    fun sy(y: Double) = ((yHi - y) / v.uy).toFloat()
    val grid = if (dark) Color(0x22FFFFFF) else Color(0x18000000)
    val axis = if (dark) Color(0xAAFFFFFF) else Color(0x99000000)
    val label = (if (dark) Color(0xCCFFFFFF) else Color(0xAA000000)).toArgb()
    val stepX = FunctionPlot.niceStep(b - a, (w / 90).toInt().coerceAtLeast(2))
    val stepY = FunctionPlot.niceStep(yHi - yLo, (h / 70).toInt().coerceAtLeast(2))
    val xs = FunctionPlot.ticks(a, b, stepX)
    val ys = FunctionPlot.ticks(yLo, yHi, stepY)
    for (x in xs) drawLine(grid, Offset(sx(x), 0f), Offset(sx(x), size.height), 1f)
    for (y in ys) drawLine(grid, Offset(0f, sy(y)), Offset(size.width, sy(y)), 1f)
    val x0 = sx(0.0).coerceIn(0f, size.width)
    val y0 = sy(0.0).coerceIn(0f, size.height)
    drawLine(axis, Offset(0f, y0), Offset(size.width, y0), 2f)
    drawLine(axis, Offset(x0, 0f), Offset(x0, size.height), 2f)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = label; textSize = 13.dp.toPx()
    }
    val nc = drawContext.canvas.nativeCanvas
    for (x in xs) if (x != 0.0) nc.drawText(fmt(x), sx(x) + 3f, (y0 + paint.textSize + 2f).coerceAtMost(size.height - 4f), paint)
    for (y in ys) if (y != 0.0) nc.drawText(fmt(y), (x0 + 4f).coerceAtMost(size.width - 60f), sy(y) - 3f, paint)
    val stroke = Stroke(width = 2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    for (curve in curves) {
        path.rewind()
        for (seg in curve.segments) {
            var k = 0
            while (k < seg.size) {
                val px = sx(seg[k].toDouble())
                val py = sy(seg[k + 1].toDouble()).coerceIn(-4 * size.height, 5 * size.height)
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                k += 2
            }
        }
        drawPath(path, curve.color, style = stroke)
    }
}

/** Puntos notables como anillos del color de su curva; el elegido lleva su nombre y coordenadas. */
private fun DrawScope.drawNotable(v: GraphView, points: List<FunctionPlot.Notable>, picked: FunctionPlot.Notable?, dark: Boolean) {
    if (points.isEmpty()) return
    val a = v.cx - size.width / 2.0 * v.ux
    val yHi = v.cy + size.height / 2.0 * v.uy
    fun at(n: FunctionPlot.Notable) = Offset(((n.x - a) / v.ux).toFloat(), ((yHi - n.y) / v.uy).toFloat())
    val bg = if (dark) Color(0xFF15171A) else Color.White
    for (n in points) {
        val c = GRAPH_COLORS[n.fn % GRAPH_COLORS.size]
        val r = if (n == picked) 6.dp.toPx() else 4.dp.toPx()
        drawCircle(bg, r, at(n))
        drawCircle(c, r, at(n), style = Stroke(2.dp.toPx()))
    }
    val p = picked ?: return
    val kind = when (p.kind) {
        FunctionPlot.Kind.ROOT -> "Raíz"
        FunctionPlot.Kind.MIN -> "Mínimo"
        FunctionPlot.Kind.MAX -> "Máximo"
        FunctionPlot.Kind.Y_INTERCEPT -> "Corte con y"
        FunctionPlot.Kind.INTERSECTION -> "Intersección"
    }
    val text = "$kind (${fmt(p.x)}; ${fmt(p.y)})"
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = (if (dark) Color.White else Color.Black).toArgb(); textSize = 14.dp.toPx()
    }
    val o = at(p)
    val tw = paint.measureText(text)
    val pad = 6.dp.toPx()
    val x = (o.x + 10.dp.toPx()).coerceAtMost(size.width - tw - 2 * pad).coerceAtLeast(0f)
    val y = (o.y - 12.dp.toPx()).coerceIn(paint.textSize + pad, size.height - pad)
    drawRoundRect(
        bg.copy(alpha = 0.9f), Offset(x, y - paint.textSize - pad / 2), androidx.compose.ui.geometry.Size(tw + 2 * pad, paint.textSize + 1.5f * pad),
        androidx.compose.ui.geometry.CornerRadius(pad),
    )
    drawContext.canvas.nativeCanvas.drawText(text, x + pad, y, paint)
}

private fun fmt(v: Double): String {
    // Una raíz hallada numéricamente puede dar 1e-13: se muestra 0.
    if (abs(v) < 1e-9) return "0"
    val r = if (abs(v) >= 1e5 || abs(v) < 1e-3) String.format(java.util.Locale.ROOT, "%.1e", v)
    else String.format(java.util.Locale.ROOT, "%.4f", v).trimEnd('0').trimEnd('.')
    return r.replace('.', ',')
}

/** La gráfica visible como PNG transparente (sin fondo) para ponerla en la hoja. */
private fun renderPng(size: IntSize, density: Float, v: GraphView, curves: List<GraphCurve>, dark: Boolean): ByteArray {
    val bmp = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    val canvas = androidx.compose.ui.graphics.Canvas(bmp.asImageBitmap())
    val scope = androidx.compose.ui.graphics.drawscope.CanvasDrawScope()
    scope.draw(
        androidx.compose.ui.unit.Density(density), androidx.compose.ui.unit.LayoutDirection.Ltr, canvas,
        androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()),
    ) { drawGraph(v, curves, dark, Path()) }
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    bmp.recycle()
    return out.toByteArray()
}
