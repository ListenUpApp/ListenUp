package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The grid of a page, for [TvPlaces]. */
internal const val GRID = "grid"

/** Room around the covers for the ring and the growing, which a list would otherwise cut off. */
internal val GridBleed = 18.dp

/** Clear of what a television may cut off at the bottom. */
private val BottomEdge = 27.dp

/**
 * How a grid is laid out.
 *
 * @property cellHeight The same for every cell, whatever is written in it, so that rows always line up.
 */
internal data class TvGridLayout(
    val columns: Int,
    val cellWidth: Dp,
    val cellHeight: Dp,
    val columnGap: Dp,
    val rowGap: Dp,
) {
    val width: Dp get() = cellWidth * columns + columnGap * (columns - 1)
}

/**
 * Which rows of a grid are on the screen. It only ever stands on a whole row.
 *
 * @property top The first row that shows.
 */
@Stable
internal class TvGridState(
    top: Int = 0,
) {
    var top by mutableIntStateOf(top)
        private set

    /** The item that gets the focus as soon as it is on the screen. */
    var wanted by mutableStateOf<String?>(null)

    private var rowsShown = 1

    /** Moves no further than it takes to have [row] on the screen. */
    fun show(row: Int) {
        top = top.coerceIn((row - rowsShown + 1).coerceAtLeast(0), row.coerceAtLeast(0))
    }

    /** Has [row] first on the screen, or as near to it as the end allows. */
    fun showFirst(
        row: Int,
        rows: Int,
    ) {
        top = row.coerceAtMost(rows - rowsShown).coerceAtLeast(0)
    }

    fun measured(rowsShown: Int) {
        this.rowsShown = rowsShown
    }

    companion object {
        val Saver = Saver<TvGridState, Int>(save = { it.top }, restore = { TvGridState(it) })
    }
}

@Composable
internal fun rememberTvGridState(): TvGridState = rememberSaveable(saver = TvGridState.Saver) { TvGridState() }

/**
 * Things to open, in whole rows. The keys are worked here rather than by what stands nearest, so that holding one goes
 * fast through thousands and still ends on a row.
 *
 * @param places Knows which item has the focus, under [GRID].
 * @param left Where Left goes from the first of a row; without it, to the row before.
 * @param item Draws one. The modifier it is given holds the focus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun <T> TvGrid(
    items: List<T>,
    keys: List<String>,
    layout: TvGridLayout,
    places: TvPlaces,
    state: TvGridState,
    modifier: Modifier = Modifier,
    left: FocusRequester? = null,
    item: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    val columns = layout.columns
    val list = rememberLazyGridState(initialFirstVisibleItemIndex = state.top * columns)
    val hold = remember { HeldRows() }
    val placeKey = places.itemOf(GRID, keys)
    val placeIndex = keys.indexOf(placeKey)

    BoxWithConstraints(modifier.width(layout.width + GridBleed * 2)) {
        val pitch = layout.cellHeight + layout.rowGap
        val room = maxHeight - GridBleed - BottomEdge
        val shown = ((room + layout.rowGap) / pitch).toInt().coerceAtLeast(1)
        SideEffect {
            state.measured(shown)
            if (placeIndex >= 0) places.stoodAt(GRID, placeIndex)
        }
        LaunchedEffect(placeIndex, columns, shown) { if (placeIndex >= 0) state.show(placeIndex / columns) }
        LaunchedEffect(state.top, columns) { list.goToRow(state.top, columns) }

        CompositionLocalProvider(LocalBringIntoViewSpec provides StaysPut) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = list,
                horizontalArrangement = Arrangement.spacedBy(layout.columnGap),
                verticalArrangement = Arrangement.spacedBy(layout.rowGap),
                // Enough under the last row for it to stand where every other row does.
                contentPadding =
                    PaddingValues(
                        start = GridBleed,
                        top = GridBleed,
                        end = GridBleed,
                        bottom = (maxHeight - GridBleed - pitch * shown + layout.rowGap).coerceAtLeast(0.dp),
                    ),
                userScrollEnabled = false,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .tvRow(places, GRID)
                        .onPreviewKeyEvent { event ->
                            val from = keys.indexOf(state.wanted).takeIf { it >= 0 } ?: placeIndex
                            when (
                                val move =
                                    gridMove(
                                        event = event,
                                        from = from,
                                        count = keys.size,
                                        columns = columns,
                                        hold = hold,
                                    )
                            ) {
                                GridMove.Elsewhere -> {
                                    false
                                }

                                GridMove.Stay -> {
                                    true
                                }

                                GridMove.PastTheLeft -> {
                                    if (left != null) left.requestFocus() else state.moveTo(from - 1, keys, columns)
                                    true
                                }

                                is GridMove.To -> {
                                    state.moveTo(move.index, keys, columns)
                                    true
                                }
                            }
                        },
            ) {
                itemsIndexed(items, key = { index, _ -> keys[index] }) { index, thing ->
                    val key = keys[index]
                    val requester = remember { FocusRequester() }
                    if (state.wanted == key) {
                        LaunchedEffect(Unit) {
                            requester.requestFocus()
                            state.wanted = null
                        }
                    }
                    item(
                        thing,
                        Modifier
                            .height(layout.cellHeight)
                            .focusRequester(requester)
                            .tvItem(
                                places = places,
                                row = GRID,
                                item = key,
                                isPlace = key == placeKey,
                                ends = RowEnds(isFirst = false, isLast = false),
                            ),
                    )
                }
            }
        }
    }
}

/** Gives the item at [index] the focus, bringing its row onto the screen. */
internal fun TvGridState.moveTo(
    index: Int,
    keys: List<String>,
    columns: Int,
) {
    val key = keys.getOrNull(index) ?: return
    show(index / columns)
    wanted = key
}

/** One row slides in; from far away it is simply there. */
private suspend fun LazyGridState.goToRow(
    row: Int,
    columns: Int,
) {
    val isNear = abs(firstVisibleItemIndex / columns - row) <= NEAR_ROWS
    if (isNear) animateScrollToItem(row * columns) else scrollToItem(row * columns)
}

private const val NEAR_ROWS = 2

/** What a key does in a grid. */
internal sealed interface GridMove {
    /** Not for the grid: the key goes on to whatever stands around it. */
    data object Elsewhere : GridMove

    /** Nothing further that way, or it goes too fast to follow. */
    data object Stay : GridMove

    /** Left, from the first of a row. */
    data object PastTheLeft : GridMove

    /** To the item at [index]. */
    data class To(
        val index: Int,
    ) : GridMove
}

/** Where [event] goes from the item at [from], of [count] in rows of [columns]. */
internal fun gridMove(
    event: KeyEvent,
    from: Int,
    count: Int,
    columns: Int,
    hold: HeldRows,
): GridMove {
    if (from < 0 || event.key !in Arrows) return GridMove.Elsewhere
    val isDown = event.type == KeyEventType.KeyDown
    val rows = hold.rows(event.key, isDown)
    if (!isDown) return GridMove.Elsewhere
    if (rows == 0) return GridMove.Stay
    return when (event.key) {
        Key.DirectionLeft -> {
            if (from % columns == 0) GridMove.PastTheLeft else GridMove.To(from - 1)
        }

        // From the last of a row to the first of the next.
        Key.DirectionRight -> {
            if (from < count - 1) GridMove.To(from + 1) else GridMove.Stay
        }

        Key.DirectionUp -> {
            when {
                from >= rows * columns -> GridMove.To(from - rows * columns)

                from >= columns -> GridMove.To(from % columns)

                // Held, it stops at the top rather than running on into what stands above.
                hold.isHeld -> GridMove.Stay

                else -> GridMove.Elsewhere
            }
        }

        else -> {
            val lastRow = (count - 1) / columns
            val row = (from / columns + rows).coerceAtMost(lastRow)
            if (row == from / columns) {
                GridMove.Stay
            } else {
                GridMove.To((row * columns + from % columns).coerceAtMost(count - 1))
            }
        }
    }
}

/** How many rows a key goes by: one at a time, faster and faster while it is held. */
internal class HeldRows(
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private var held: Key? = null
    private var since: TimeMark? = null
    private var last: TimeMark? = null

    /** Whether the key has been down long enough to be held rather than pressed. */
    var isHeld = false
        private set

    /** How many rows to go now, 0 to wait a moment longer. */
    fun rows(
        key: Key,
        isDown: Boolean,
    ): Int {
        if (!isDown) {
            held = null
            isHeld = false
            return 0
        }
        val start = since
        if (held != key || start == null) {
            held = key
            isHeld = false
            since = clock.markNow()
            last = clock.markNow()
            return 1
        }
        isHeld = true
        val time = start.elapsedNow()
        val pace = if (time < Quicker) Slow else Fast
        if (last?.let { it.elapsedNow() < pace } == true) return 0
        last = clock.markNow()
        return if (time < Quickest) 1 else MANY_ROWS
    }

    private companion object {
        val Quicker = 1.seconds
        val Quickest = 3.seconds
        val Slow = 140.milliseconds
        val Fast = 70.milliseconds
        const val MANY_ROWS = 3
    }
}
