package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** The search bar and what stands beside it. */
internal const val TOP_BAR = "top"

/**
 * Where a remote is on a page of rows, and where it was in each of them: a row gives the focus back to the item that
 * had it last. Kept while another screen covers the page.
 *
 * @property row The row with the focus, or that had it last. [TOP_BAR] above them all.
 */
@Stable
internal class TvPlaces(
    row: String? = null,
    items: Map<String, String> = emptyMap(),
) {
    var row by mutableStateOf(row)
        private set

    private val items = mutableStateMapOf<String, String>().apply { putAll(items) }

    /** What has the focus at this moment, which is nothing on this page while something covers it. */
    private var focused: Pair<String, String>? = null
    private val requesters = mutableMapOf<String, FocusRequester>()

    /** What gives [row] the focus, on the item it remembers. */
    fun requester(row: String): FocusRequester = requesters.getOrPut(row) { FocusRequester() }

    /** The item of [row] that has its focus, or gets it next: one that is gone is forgotten. */
    fun itemOf(
        row: String,
        keys: List<String>,
    ): String? = items[row]?.takeIf { it in keys } ?: keys.firstOrNull()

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

    /** Back to the first item of [row], with every other row's place forgotten. */
    fun reset(row: String) {
        items.clear()
        this.row = row
    }

    companion object {
        /** Beside the rows' own names in what is saved, so it can't be one of them. */
        private const val ROW_KEY = "\u0000row"

        val Saver =
            mapSaver(
                save = { places -> places.items.toMap() + (ROW_KEY to places.row) },
                restore = { saved ->
                    TvPlaces(
                        row = saved[ROW_KEY] as String?,
                        items =
                            (saved - ROW_KEY)
                                .entries
                                .mapNotNull { [row, item] -> (item as? String)?.let { row to it } }
                                .toMap(),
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

/** Whether an item stands at either end of its row. */
internal data class RowEnds(
    val isFirst: Boolean,
    val isLast: Boolean,
) {
    constructor(index: Int, count: Int) : this(isFirst = index == 0, isLast = index == count - 1)
}

/**
 * Keeps something in focus as [rows] come and go. What had it may leave the page, because a book is finished or
 * somebody stops listening, and a remote without a focus is stranded.
 *
 * @param rows Every row there is, each with its items.
 * @param start The row to stand on until whoever holds the remote goes somewhere themselves.
 * @param onRowGone The row they were in left the page. Where the focus goes now is not where they went themselves.
 * @param isCovered Whether something over the page has the focus meanwhile.
 */
@Composable
internal fun KeepFocus(
    places: TvPlaces,
    rows: Map<String, List<String>>,
    start: String,
    hasMoved: () -> Boolean,
    onRowGone: () -> Unit,
    isCovered: Boolean,
) {
    val kept = places.row?.takeIf { it in rows && (it != TOP_BAR || hasMoved()) }
    val row = kept ?: start
    val item = places.itemOf(row, rows[row].orEmpty())
    val isRowGone = places.row != null && places.row !in rows
    LaunchedEffect(row, item, isCovered) {
        if (isRowGone) onRowGone()
        if (!isCovered && !places.isFocused(row, item)) places.requester(row).requestFocus()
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
            offset < margin -> offset - margin
            end > containerSize - margin -> end - (containerSize - margin)
            else -> 0f
        }
    }
}
