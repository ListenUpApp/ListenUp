package com.calypsan.listenup.client.features.readingorder.components

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

/** What a drag does to the order: picks a row up, moves it as it passes others, and ends one of two ways. */
internal data class OrderRowDragActions(
    val onLift: (entryId: String) -> Unit,
    val onMoveTo: (index: Int) -> Unit,
    val onDrop: () -> Unit,
    val onCancel: () -> Unit,
)

/**
 * A row being dragged through a lazy list of entries.
 *
 * It holds where the finger has the row, in the list's viewport, and nothing about the order itself: whoever owns
 * the order moves the row's slot, and [offsetFromSlot] keeps the row under the finger meanwhile, whether its slot
 * moved or the list scrolled.
 *
 * @param edge how near an end of the list the row scrolls it.
 * @param topSpeed how fast that scrolling gets, in px per second.
 */
internal class OrderRowDrag(
    private val list: LazyListState,
    private val entryIds: () -> List<String>,
    private val actions: () -> OrderRowDragActions,
    private val edge: Float,
    private val topSpeed: Float,
) {
    /** The entry in hand, or null. */
    var liftedId by mutableStateOf<String?>(null)
        private set
    private var top by mutableFloatStateOf(0f)
    private var height by mutableIntStateOf(0)

    /** The last index asked for. The row's slot may take a frame to follow, and asking again would say it twice. */
    private var askedFor: Int? = null

    fun lift(entryId: String) {
        val slot = slotOf(entryId) ?: return
        liftedId = entryId
        top = slot.offset.toFloat()
        height = slot.size
        askedFor = entryIds().indexOf(entryId)
        actions().onLift(entryId)
    }

    fun dragBy(dy: Float) {
        if (liftedId == null) return
        top += dy
        askForSlotUnderRow()
    }

    fun drop() {
        if (liftedId == null) return
        liftedId = null
        actions().onDrop()
    }

    fun cancel() {
        if (liftedId == null) return
        liftedId = null
        actions().onCancel()
    }

    /**
     * The order's rows changed, by this drag or under it: books can come and go meanwhile. What was asked for counts
     * from the rows as they are now, and a drag whose own row has gone is over.
     */
    fun followRows() {
        val id = liftedId ?: return
        val index = entryIds().indexOf(id)
        if (index < 0) cancel() else askedFor = index
    }

    /** How far below its slot the row is drawn. */
    fun offsetFromSlot(entryId: String): Float {
        if (entryId != liftedId) return 0f
        return slotOffset(entryId)?.let { top - it } ?: 0f
    }

    /**
     * Where the row's slot is. Held at an end of the list, the row can take a place just past it, which the list
     * doesn't report although it keeps the row there; then it is worked out from the neighbour that is in view.
     */
    private fun slotOffset(entryId: String): Int? {
        slotOf(entryId)?.let { return it.offset }
        val ids = entryIds()
        val index = ids.indexOf(entryId)
        val gap = list.layoutInfo.mainAxisItemSpacing
        val above = ids.getOrNull(index - 1)?.let(::slotOf)
        val below = ids.getOrNull(index + 1)?.let(::slotOf)
        return above?.let { it.offset + it.size + gap } ?: below?.let { it.offset - gap - height }
    }

    /** How fast the list should scroll for the row to go on: up below zero, down above it, and 0 away from its ends. */
    val edgeSpeed: Float
        get() {
            if (liftedId == null) return 0f
            val layout = list.layoutInfo
            val intoStart = layout.viewportStartOffset + edge - top
            val intoEnd = top + height - (layout.viewportEndOffset - edge)
            return when {
                intoStart > 0 && list.canScrollBackward -> -topSpeed * (intoStart / edge).coerceAtMost(1f)
                intoEnd > 0 && list.canScrollForward -> topSpeed * (intoEnd / edge).coerceAtMost(1f)
                else -> 0f
            }
        }

    /** Scroll for [seconds] at [edgeSpeed]. The row stays with the finger and passes the books scrolling by. */
    fun scrollAtEdge(seconds: Float) {
        val _ = list.dispatchRawDelta(edgeSpeed * seconds)
        askForSlotUnderRow()
    }

    /**
     * A neighbour gives way once the row's leading edge is past its middle. Comparing edges with middles, not middle
     * with middle, means a row that has just passed a taller one isn't at once sent back.
     */
    private fun askForSlotUnderRow() {
        val id = liftedId ?: return
        val ids = entryIds()
        val place = ids.indexOf(id)
        val others = list.layoutInfo.visibleItemsInfo.filter { it.key != id && it.key in ids }
        val passed =
            others.lastOrNull { ids.indexOf(it.key) > place && top + height > it.middle }
                ?: others.firstOrNull { ids.indexOf(it.key) < place && top < it.middle }
        val index = ids.indexOf(passed?.key ?: id)
        if (index == askedFor) return
        askedFor = index
        actions().onMoveTo(index)
    }

    private fun slotOf(entryId: String): LazyListItemInfo? =
        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == entryId }
}

private val LazyListItemInfo.middle: Float get() = offset + size / 2f

/**
 * The drag over [list], whose items for [entryIds] are keyed by entry id. It scrolls the list while the row is held
 * at either end, and puts the row back if the screen goes while it is in hand.
 */
@Composable
internal fun rememberOrderRowDrag(
    list: LazyListState,
    entryIds: List<String>,
    actions: OrderRowDragActions,
): OrderRowDrag {
    val ids by rememberUpdatedState(entryIds)
    val latest by rememberUpdatedState(actions)
    val density = LocalDensity.current
    val drag =
        remember(list, density) {
            with(density) {
                OrderRowDrag(
                    list = list,
                    entryIds = { ids },
                    actions = { latest },
                    edge = SCROLL_EDGE.toPx(),
                    topSpeed = SCROLL_SPEED_PER_SECOND.toPx(),
                )
            }
        }
    LaunchedEffect(drag) {
        snapshotFlow { drag.edgeSpeed != 0f }.collectLatest { isAtEdge ->
            if (!isAtEdge) return@collectLatest
            var last = withFrameNanos { it }
            // Until collectLatest ends it. Looking at the speed here as well could end it for a single still frame.
            while (true) {
                withFrameNanos { now ->
                    drag.scrollAtEdge(seconds = (now - last) / NANOS_PER_SECOND)
                    last = now
                }
            }
        }
    }
    DisposableEffect(entryIds) {
        drag.followRows()
        // The list would otherwise keep its first book on screen by scrolling after it when the drag moves that one.
        if (drag.liftedId != null) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        onDispose {}
    }
    DisposableEffect(drag) { onDispose { drag.cancel() } }
    return drag
}

/** Drags [entryId] at once: for its handle. */
internal suspend fun PointerInputScope.dragOrderRow(
    entryId: String,
    drag: OrderRowDrag,
) = detectDragGestures(
    onDragStart = { drag.lift(entryId) },
    onDrag = { change, amount ->
        change.consume()
        drag.dragBy(amount.y)
    },
    onDragEnd = drag::drop,
    onDragCancel = drag::cancel,
)

/** Drags [entryId] after a long press: for the rest of its row, where a plain drag scrolls the list. */
internal suspend fun PointerInputScope.dragOrderRowAfterLongPress(
    entryId: String,
    drag: OrderRowDrag,
) = detectDragGesturesAfterLongPress(
    onDragStart = { drag.lift(entryId) },
    onDrag = { change, amount ->
        change.consume()
        drag.dragBy(amount.y)
    },
    onDragEnd = drag::drop,
    onDragCancel = drag::cancel,
)

private val SCROLL_EDGE = 72.dp
private val SCROLL_SPEED_PER_SECOND = 900.dp
private const val NANOS_PER_SECOND = 1_000_000_000f
