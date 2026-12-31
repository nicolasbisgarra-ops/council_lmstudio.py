package io.trazo.app.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex

/**
 * El arrastre de [rememberReorderableState] para una grilla: la tapa agarrada sigue al dedo y, cuando su
 * centro entra en otra, toma ese lugar. Todos los ítems de la grilla son destinos.
 */
@Composable
fun rememberGridReorderState(gridState: LazyGridState, onMove: (from: Int, to: Int) -> Unit): GridReorderState {
    val latestOnMove = rememberUpdatedState(onMove)
    val density = LocalDensity.current
    val state = remember(gridState, density) {
        GridReorderState(gridState, with(density) { 72.dp.toPx() }, with(density) { 900.dp.toPx() }) { from, to ->
            latestOnMove.value(from, to)
        }
    }
    LaunchedEffect(state, state.draggingKey) {
        if (state.draggingKey != null) state.scrollAtEdges()
    }
    DisposableEffect(state) {
        onDispose { state.stop() }
    }
    return state
}

class GridReorderState internal constructor(
    private val gridState: LazyGridState,
    private val edgeSizePx: Float,
    private val maxScrollPxPerSecond: Float,
    private val onMove: (Int, Int) -> Unit,
) : DragState {
    override var draggingKey: Any? by mutableStateOf(null)
        private set

    private var start = Offset.Zero
    private var dragged by mutableStateOf(Offset.Zero)
    /** Lugar pedido que la grilla todavía no dibujó: hasta entonces no se pide otro. */
    private var pending: Int? = null

    private fun item(key: Any): LazyGridItemInfo? = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    internal fun start(key: Any) {
        if (draggingKey != null) return
        start = item(key)?.offset?.toOffset() ?: return
        dragged = Offset.Zero
        pending = null
        draggingKey = key
    }

    internal fun drag(key: Any, delta: Offset) {
        if (draggingKey != key) return
        dragged += delta
        moveIfNeeded()
    }

    internal fun stop() {
        draggingKey = null
        pending = null
        dragged = Offset.Zero
    }

    internal fun translation(key: Any): Offset {
        if (draggingKey != key) return Offset.Zero
        val current = item(key) ?: return Offset.Zero
        return start + dragged - current.offset.toOffset()
    }

    private fun center(current: LazyGridItemInfo) =
        start + dragged + Offset(current.size.width / 2f, current.size.height / 2f)

    private fun moveIfNeeded() {
        val current = item(draggingKey ?: return) ?: return
        if (pending == current.index) pending = null
        if (pending != null) return
        val center = center(current)
        val target = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != current.key &&
                center.x >= it.offset.x && center.x < it.offset.x + it.size.width &&
                center.y >= it.offset.y && center.y < it.offset.y + it.size.height
        } ?: return
        val first = gridState.firstVisibleItemIndex
        val offset = gridState.firstVisibleItemScrollOffset
        pending = target.index
        onMove(current.index, target.index)
        // Si se mueve el primer ítem visible, la grilla lo seguiría y correría la vista.
        if (minOf(current.index, target.index) <= first) gridState.requestScrollToItem(first, offset)
    }

    internal suspend fun scrollAtEdges() {
        var previous = withFrameNanos { it }
        while (draggingKey != null) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - previous) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previous = frame
            moveIfNeeded()
            val current = item(draggingKey ?: break) ?: continue
            val layout = gridState.layoutInfo
            val y = center(current).y
            val top = layout.viewportStartOffset + edgeSizePx
            val bottom = layout.viewportEndOffset - edgeSizePx
            val speed = when {
                y < top -> -((top - y) / edgeSizePx).coerceAtMost(1f)
                y > bottom -> ((y - bottom) / edgeSizePx).coerceAtMost(1f)
                else -> 0f
            }
            if (speed != 0f) gridState.scrollBy(speed * maxScrollPxPerSecond * seconds)
        }
    }
}

/** Envuelve la tarjeta; usá la misma [key] en items(..., key = ...) y en [dragHandle]. */
@Composable
fun LazyGridItemScope.GridReorderItem(state: GridReorderState, key: Any, content: @Composable () -> Unit) {
    val dragging = state.draggingKey == key
    val pinnable = LocalPinnableContainer.current
    // La tarjeta agarrada no puede salir de la composición: se perdería el gesto.
    DisposableEffect(pinnable, dragging) {
        val pin = if (dragging) pinnable?.pin() else null
        onDispose { pin?.release() }
    }
    val placement = if (dragging) Modifier else Modifier.animateItem()
    Box(
        placement.zIndex(if (dragging) 1f else 0f).graphicsLayer {
            val moved = state.translation(key)
            translationX = moved.x
            translationY = moved.y
            scaleX = if (dragging) 1.04f else 1f
            scaleY = scaleX
        },
    ) {
        content()
    }
}

/** Mantené apretado este asidero y arrastrá la tarjeta. */
fun Modifier.dragHandle(state: GridReorderState, key: Any): Modifier = pointerInput(state, key) {
    detectDragGesturesAfterLongPress(
        onDragStart = { state.start(key) },
        onDrag = { change, amount ->
            change.consume()
            state.drag(key, amount)
        },
        onDragEnd = { if (state.draggingKey == key) state.stop() },
        onDragCancel = { if (state.draggingKey == key) state.stop() },
    )
}
