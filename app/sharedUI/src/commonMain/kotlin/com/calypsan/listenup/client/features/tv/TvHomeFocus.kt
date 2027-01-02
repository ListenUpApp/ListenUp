package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.node.ModifierNodeElement

/** The search bar and what stands beside it. */
internal const val TOP_BAR = "top"

/**
 * Where a remote is on a page of rows, and where it was in each of them: a row gives the focus back to the item that
 * had it last. Kept while another screen covers the page.
 *
 * @property row The row with the focus, or that had it last. [TOP_BAR] above them all.
 * @property stoodInBoth Whether the item that had the focus last stood in the page's first row as well as in its own.
 */
@Stable
internal class TvPlaces(
    row: String? = null,
    items: Map<String, String> = emptyMap(),
    private var stoodInBoth: Boolean = false,
) {
    var row by mutableStateOf(row)
        private set

    private val items = mutableStateMapOf<String, String>().apply { putAll(items) }

    /** What has the focus at this moment, which is nothing on this page while something covers it. */
    private var focused: Pair<String, String>? = null

    /** How often what should have the focus left the page, for [KeepFocus] to give it again. */
    var timesLost by mutableIntStateOf(0)
        private set

    private val requesters = mutableMapOf<String, FocusRequester>()

    /** What gives [row] the focus, on the item it remembers. */
    fun requester(row: String): FocusRequester = requesters.getOrPut(row) { FocusRequester() }

    /** Where [row] begins, when that isn't its first item. */
    private val starts = mutableMapOf<String, String>()

    /** How far into its row the item stood that had the focus last. */
    private val positions = mutableMapOf<String, Int>()

    /**
     * The item of [row] that has its focus, or gets it next. One that is gone is forgotten, and where the row knows
     * how far in it stood ([stoodAt]), what stands there now takes its place.
     */
    fun itemOf(
        row: String,
        keys: List<String>,
    ): String? {
        val kept = items[row]
        if (kept != null && kept in keys) return kept
        val nearest = kept?.let { positions[row] }?.let { keys.getOrNull(it.coerceAtMost(keys.lastIndex)) }
        return nearest ?: starts[row]?.takeIf { it in keys } ?: keys.firstOrNull()
    }

    /** Sees where the item with the focus stands, for [movedTo] to tell once it is gone. */
    fun lookedAt(
        rows: Map<String, List<String>>,
        start: String,
    ) {
        val last = row?.let { items[it] } ?: return
        if (last in rows[row].orEmpty()) stoodInBoth = last in rows[start].orEmpty()
    }

    /**
     * The item that had the focus last, if it left its row for the one called [to]. One that stood there before was only
     * pushed out of its row by another.
     */
    fun movedTo(
        to: String,
        rows: Map<String, List<String>>,
    ): String? {
        val last = row?.let { items[it] } ?: return null
        return last.takeIf { !stoodInBoth && row != to && it !in rows[row].orEmpty() && it in rows[to].orEmpty() }
    }

    /** Says that [row] begins at [item], for somebody who hasn't been in it. */
    fun startsAt(
        row: String,
        item: String?,
    ) {
        if (item == null) starts.remove(row) else starts[row] = item
    }

    /** Says how far into [row] its item stands, so that the nearest can follow it. */
    fun stoodAt(
        row: String,
        position: Int,
    ) {
        positions[row] = position
    }

    /** Makes [item] the one [row] gives the focus to, without giving it. */
    fun remember(
        row: String,
        item: String,
    ) {
        items[row] = item
    }

    /** Forgets where they were in [row]. */
    fun forget(row: String) {
        items.remove(row)
        positions.remove(row)
    }

    /** Sends the focus to [item] in [row]: [KeepFocus] takes it there. */
    fun goTo(
        row: String,
        item: String,
    ) {
        items[row] = item
        this.row = row
    }

    fun isFocused(
        row: String,
        item: String?,
    ): Boolean = focused == row to item

    fun focusChanged(
        row: String,
        item: String,
        isFocused: Boolean,
    ) {
        if (isFocused) {
            focused = row to item
            this.row = row
            items[row] = item
        } else if (focused == row to item) {
            focused = null
        }
    }

    /** [item] is no longer on the page, at least not where it was. Whoever had the focus isn't always told. */
    fun left(
        row: String,
        item: String,
    ) {
        if (focused == row to item) focused = null
        if (this.row == row && items[row] == item) timesLost++
    }

    /** Gives [row] the focus, on the item it remembers. That may first have to come onto the screen. */
    suspend fun focusOn(row: String) {
        repeat(FRAMES_TO_APPEAR) {
            if (requester(row).requestFocus(FocusDirection.Enter)) return
            withFrameNanos {}
        }
    }

    /** Back to the first item of [row], with every other row's place forgotten. */
    fun reset(row: String) {
        items.clear()
        this.row = row
    }

    companion object {
        private const val FRAMES_TO_APPEAR = 10

        /** Beside the rows' own names in what is saved, so it can't be one of them. */
        private const val ROW_KEY = "\u0000row"
        private const val BOTH_KEY = "\u0000both"

        val Saver =
            mapSaver(
                save = { places -> places.items.toMap() + (ROW_KEY to places.row) + (BOTH_KEY to places.stoodInBoth) },
                restore = { saved ->
                    TvPlaces(
                        row = saved[ROW_KEY] as String?,
                        items =
                            (saved - ROW_KEY)
                                .entries
                                .mapNotNull { [row, item] -> (item as? String)?.let { row to it } }
                                .toMap(),
                        stoodInBoth = saved[BOTH_KEY] == true,
                    )
                },
            )
    }
}

@Composable
internal fun rememberTvPlaces(): TvPlaces = rememberSaveable(saver = TvPlaces.Saver) { TvPlaces() }

/** Coming into this row lands on the item it remembers, whatever stands nearest. */
internal fun Modifier.tvRow(
    places: TvPlaces,
    row: String,
): Modifier = focusProperties { onEnter = { places.requester(row).requestFocus() } }.focusGroup()

/**
 * One item of a row.
 *
 * @param isPlace Whether it is the item the row remembers ([TvPlaces.itemOf]).
 */
internal fun Modifier.tvItem(
    places: TvPlaces,
    row: String,
    item: String,
    isPlace: Boolean,
    ends: RowEnds,
): Modifier =
    (if (isPlace) focusRequester(places.requester(row)) else this)
        .focusProperties {
            // At the end of a row nothing happens: focus never jumps to something that only happens to stand there.
            if (ends.isFirst) left = FocusRequester.Cancel
            if (ends.isLast) right = FocusRequester.Cancel
        }.onFocusChanged { places.focusChanged(row, item, it.isFocused) }
        .then(WhileOnPage(places, row, item))

/** Tells [places] when an item leaves the page. */
private data class WhileOnPage(
    private val places: TvPlaces,
    private val row: String,
    private val item: String,
) : ModifierNodeElement<WhileOnPageNode>() {
    override fun create() = WhileOnPageNode(places, row, item)

    override fun update(node: WhileOnPageNode) = node.become(places, row, item)
}

private class WhileOnPageNode(
    private var places: TvPlaces,
    private var row: String,
    private var item: String,
) : Modifier.Node() {
    /** A node that is used again has said already that its last item left. */
    private var hasSaidSo = false

    fun become(
        places: TvPlaces,
        row: String,
        item: String,
    ) {
        if (!hasSaidSo) this.places.left(this.row, this.item)
        hasSaidSo = false
        this.places = places
        this.row = row
        this.item = item
    }

    override fun onDetach() {
        places.left(row, item)
        hasSaidSo = true
    }
}

/**
 * How far a row of [keys] is scrolled. When other items come, the one with the focus, or that gets it next, may stand
 * outside the screen, where nothing can give it the focus.
 */
@Composable
internal fun rememberTvRowState(
    keys: List<String>,
    place: String?,
): LazyListState {
    val state = rememberLazyListState()
    LaunchedEffect(keys) {
        // Until then it is known only where the items stood before.
        withFrameNanos {}
        val index = keys.indexOf(place)
        if (index >= 0 && !state.showsWhole(index)) state.scrollToItem(index)
    }
    return state
}

private fun LazyListState.showsWhole(index: Int): Boolean =
    with(layoutInfo) {
        val end = viewportEndOffset - afterContentPadding
        visibleItemsInfo.any { it.index == index && it.offset >= 0 && it.offset + it.size <= end }
    }

/** Whether an item stands at either end of its row. */
internal data class RowEnds(
    val isFirst: Boolean,
    val isLast: Boolean,
) {
    constructor(index: Int, count: Int) : this(isFirst = index == 0, isLast = index == count - 1)
}

/**
 * Keeps something in focus as [rows] come and go. What had it may leave the page, because a book is finished or
 * somebody stops listening, and a remote without a focus is stranded. A book that went from its row to [start], because
 * it was begun, is followed there.
 *
 * @param rows Every row there is, each with its items.
 * @param start The row to stand on until whoever holds the remote goes somewhere themselves.
 * @param onRowGone The row they were in left the page. Where the focus goes now is not where they went themselves.
 * @param isCovered Whether something over the page has the focus meanwhile.
 * @param focusOn Gives an item the focus, for a row whose items aren't all on the screen.
 */
@Composable
internal fun KeepFocus(
    places: TvPlaces,
    rows: Map<String, List<String>>,
    start: String,
    hasMoved: () -> Boolean,
    onRowGone: () -> Unit,
    isCovered: Boolean,
    focusOn: suspend (row: String, item: String) -> Unit = { row, _ -> places.focusOn(row) },
) {
    val kept = places.row?.takeIf { it in rows && (it != TOP_BAR || hasMoved()) }
    val row = kept ?: start
    val items = rows[row].orEmpty()
    val item = places.itemOf(row, items)
    val isRowGone = places.row != null && places.row !in rows
    val place: List<Any?> = [row, item, items.indexOf(item), places.timesLost]
    val moved = places.movedTo(start, rows)
    SideEffect { places.lookedAt(rows, start) }
    LaunchedEffect(place, moved, isCovered) {
        if (isRowGone) onRowGone()
        if (moved != null) {
            // It is the place of its new row from the next composition on, and gets the focus then.
            places.goTo(start, moved)
        } else if (item != null && !isCovered && !places.isFocused(row, item)) {
            focusOn(row, item)
        }
    }
}

/** The page is moved by whichever row has the focus, never by the item in it. */
@OptIn(ExperimentalFoundationApi::class)
internal object StaysPut : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float = 0f
}

/** A row moves only when the focus would come closer than [margin] to an edge of the screen. */
@OptIn(ExperimentalFoundationApi::class)
internal class ClearOfEdges(
    private val margin: Float,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        val end = offset + size
        return when {
            // Too large to be clear of both: it stays where whoever reads it left it.
            size > containerSize -> 0f

            offset < margin -> offset - margin

            end > containerSize - margin -> end - (containerSize - margin)

            else -> 0f
        }
    }
}
