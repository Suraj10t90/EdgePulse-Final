package io.edgepulse.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Long-press drag reordering for a lazy grid. Items are identified by key, so header rows and
 * other non-reorderable items can share the grid: only keys accepted by [isReorderable] move.
 */
class GridReorderState internal constructor(private val grid: LazyGridState, private val scope: CoroutineScope) {

    var draggingKey by mutableStateOf<Any?>(null)
        private set

    /** The item that was just dropped, while it glides the last stretch into its slot. */
    var settlingKey by mutableStateOf<Any?>(null)
        private set
    internal val settling = Animatable(Offset.Zero, Offset.VectorConverter)

    internal var isReorderable: (Any) -> Boolean = { false }
    internal var onMove: (from: Any, to: Any) -> Unit = { _, _ -> }
    internal var onStart: () -> Unit = {}
    internal var onEnd: () -> Unit = {}
    internal val scrollRequests = Channel<Float>(Channel.CONFLATED)

    private var dragged by mutableStateOf(Offset.Zero)
    private var initialOffset by mutableStateOf(Offset.Zero)

    /** Time of the last drag end, so the tap that ends a long press is not treated as a click. */
    var lastDragEndedAt = 0L
        private set

    private val draggingItem: LazyGridItemInfo?
        get() = draggingKey?.let { key -> grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } }

    internal val translation: Offset
        get() = draggingItem?.let { initialOffset + dragged - it.offset.toOffset() } ?: Offset.Zero

    internal fun start(position: Offset) {
        // Item offsets are measured from the start of the content, after its top padding;
        // the pointer is measured from the top of the grid. Bring the pointer into item space.
        val inContent = position + Offset(0f, grid.layoutInfo.viewportStartOffset.toFloat())
        val item = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.contains(inContent) } ?: return
        if (!isReorderable(item.key)) return
        draggingKey = item.key
        initialOffset = item.offset.toOffset()
        dragged = Offset.Zero
        onStart()
    }

    internal fun drag(delta: Offset) {
        dragged += delta
        val item = draggingItem ?: return
        val topLeft = item.offset.toOffset() + translation
        val size = item.size.toSize()
        val centre = Offset(topLeft.x + size.width / 2, topLeft.y + size.height / 2)
        val target = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key != item.key && it.contains(centre) }
        if (target != null && isReorderable(target.key)) {
            onMove(item.key, target.key)
            return
        }
        val overshoot = when {
            dragged.y > 0 -> (topLeft.y + size.height - grid.layoutInfo.viewportEndOffset).coerceAtLeast(0f)
            dragged.y < 0 -> (topLeft.y - grid.layoutInfo.viewportStartOffset).coerceAtMost(0f)
            else -> 0f
        }
        if (overshoot != 0f) scrollRequests.trySend(overshoot)
    }

    internal fun end() {
        val key = draggingKey
        if (key != null) {
            lastDragEndedAt = System.currentTimeMillis()
            // Hand the card over to a short glide from where it was let go to where it belongs.
            val from = translation
            settlingKey = key
            scope.launch {
                settling.snapTo(from)
                settling.animateTo(Offset.Zero, Motion.glide())
                if (settlingKey == key) settlingKey = null
            }
            onEnd()
        }
        draggingKey = null
        dragged = Offset.Zero
        initialOffset = Offset.Zero
    }

    private fun LazyGridItemInfo.contains(point: Offset): Boolean =
        point.x >= offset.x && point.x <= offset.x + size.width && point.y >= offset.y && point.y <= offset.y + size.height
}

@Composable
fun rememberGridReorderState(
    grid: LazyGridState,
    isReorderable: (Any) -> Boolean,
    onMove: (from: Any, to: Any) -> Unit,
    onStart: () -> Unit = {},
    onEnd: () -> Unit = {},
): GridReorderState {
    val scope = rememberCoroutineScope()
    val state = remember(grid) { GridReorderState(grid, scope) }
    val currentReorderable by rememberUpdatedState(isReorderable)
    val currentMove by rememberUpdatedState(onMove)
    val currentStart by rememberUpdatedState(onStart)
    val currentEnd by rememberUpdatedState(onEnd)
    state.isReorderable = { currentReorderable(it) }
    state.onMove = { a, b -> currentMove(a, b) }
    state.onStart = { currentStart() }
    state.onEnd = { currentEnd() }
    LaunchedEffect(state) {
        for (distance in state.scrollRequests) grid.scrollBy(distance)
    }
    return state
}

fun Modifier.reorderContainer(state: GridReorderState): Modifier = pointerInput(state) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // Null if the finger lifts or moves first, in which case this was a tap or a scroll.
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        state.start(held.position)
        if (state.draggingKey == null) return@awaitEachGesture
        // From here the gesture is a reorder. Events are taken on the way down the tree, before
        // the grid's scrolling or a card's click can claim them, and consumed.
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    change.consume()
                    break
                }
                val delta = change.positionChange()
                if (delta != Offset.Zero) state.drag(delta)
                change.consume()
            }
        } finally {
            state.end()
        }
    }
}

@Composable
fun LazyGridItemScope.ReorderableItem(
    state: GridReorderState,
    key: Any,
    modifier: Modifier = Modifier,
    content: @Composable (dragging: Boolean) -> Unit,
) {
    val dragging = state.draggingKey == key
    val settling = state.settlingKey == key
    // The card lifts when picked up and sets down when released, rather than snapping.
    val lift by animateFloatAsState(if (dragging) 1f else 0f, Motion.quick(), label = "lift")
    val placement = when {
        dragging -> Modifier.zIndex(1f).graphicsLayer {
            translationX = state.translation.x
            translationY = state.translation.y
        }
        settling -> Modifier.zIndex(1f).graphicsLayer {
            translationX = state.settling.value.x
            translationY = state.settling.value.y
        }
        // Brisk and without overshoot: see-through cards should not linger across one another.
        else -> Modifier.animateItem(fadeInSpec = tween(180, delayMillis = 90), fadeOutSpec = tween(70), placementSpec = Motion.reflow())
    }
    Box(
        modifier.then(placement).graphicsLayer {
            val scale = 1f + 0.04f * lift
            scaleX = scale
            scaleY = scale
        },
    ) { content(dragging) }
}
