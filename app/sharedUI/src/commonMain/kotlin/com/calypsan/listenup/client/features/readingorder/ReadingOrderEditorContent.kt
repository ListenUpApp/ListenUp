package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.components.OfflineBanner
import com.calypsan.listenup.client.design.components.SectionSegment
import com.calypsan.listenup.client.design.components.SegmentGap
import com.calypsan.listenup.client.design.components.SegmentedGroup
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.readingorder.components.OrderEntryAction
import com.calypsan.listenup.client.features.readingorder.components.OrderEntryRow
import com.calypsan.listenup.client.features.readingorder.components.OrderRowDrag
import com.calypsan.listenup.client.features.readingorder.components.OrderRowDragActions
import com.calypsan.listenup.client.features.readingorder.components.rememberOrderRowDrag
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_add_books
import listenup.composeapp.generated.resources.series_order_books_heading
import listenup.composeapp.generated.resources.series_order_edit_title
import listenup.composeapp.generated.resources.series_order_empty
import listenup.composeapp.generated.resources.series_order_new_note
import listenup.composeapp.generated.resources.series_order_new_note_flat
import listenup.composeapp.generated.resources.series_order_offline_body
import listenup.composeapp.generated.resources.series_order_series_label
import org.jetbrains.compose.resources.stringResource

/**
 * The editor of an order that is there: what it is, then its books. On a wide window the two stand side by side, and
 * the books have the window's whole height.
 *
 * @param announcement what a screen reader hears about the last move.
 * @param isGone the order has gone, and this is its last look while the screen slides away.
 * @param isCountingFollowers Delete was asked for, and the dialog waits to say who follows the order.
 */
@Composable
internal fun ReadingOrderEditorContent(
    state: ReadingOrderEditorUiState.Ready,
    announcement: String,
    actions: ReadingOrderEditorActions,
    onAddBooks: () -> Unit,
    isGone: Boolean,
    isCountingFollowers: Boolean,
) {
    val name = rememberOrderNameDraft(savedName = state.name, isGone = isGone, actions = actions)
    // Back waits for the name to be saved, and the screen closes once it is: or stays, to say why it can't be.
    PlatformBackHandler(enabled = !isGone) { name.finish() }
    val isWide =
        currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
            WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
        )
    ListenUpScaffold(
        topBar = {
            ListenUpTopAppBar(
                title = stringResource(Res.string.series_order_edit_title),
                onBack = name::finish,
                actions = { EditorOverflowMenu(onDelete = actions.onOpenDelete, isWaiting = isCountingFollowers) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (isWide) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.screenMargin),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                ) {
                    OrderDetails(
                        state = state,
                        name = name,
                        modifier = Modifier.weight(DETAILS_SHARE).fillMaxHeight().verticalScroll(rememberScrollState()),
                    )
                    OrderBooks(
                        rows = state.rows,
                        actions = actions,
                        onAddBooks = onAddBooks,
                        modifier = Modifier.weight(1f - DETAILS_SHARE).fillMaxHeight(),
                    )
                }
            } else {
                OrderBooks(
                    rows = state.rows,
                    actions = actions,
                    onAddBooks = onAddBooks,
                    modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.lg),
                    above = { OrderDetails(state = state, name = name) },
                )
            }
            Announcement(announcement)
        }
    }
}

/** What the order is: whether it is only here so far, its name, and the series it was made for. */
@Composable
private fun OrderDetails(
    state: ReadingOrderEditorUiState.Ready,
    name: OrderNameDraft,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        if (!state.isOnline) OfflineBanner(body = stringResource(Res.string.series_order_offline_body))
        OrderNameField(draft = name, error = state.nameError)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            SegmentedGroup {
                SectionSegment(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md)) {
                        Text(
                            text = stringResource(Res.string.series_order_series_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(text = state.seriesName, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            Text(
                text =
                    stringResource(
                        if (state.hasSubSeries) {
                            Res.string.series_order_new_note
                        } else {
                            Res.string.series_order_new_note_flat
                        },
                        state.seriesName,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.lg),
            )
        }
    }
}

/**
 * Where the reader's attention goes once the rows have changed from [before]: to the row they moved, or to the
 * neighbour of the one they removed. Null is the "Add books" button, when no row is left.
 */
private data class AfterChange(
    val entryId: String?,
    val before: List<String>,
)

/**
 * The order's books under their heading and "Add books".
 *
 * @param above what scrolls with them, over the heading.
 */
@Composable
private fun OrderBooks(
    rows: List<OrderedBookRow>,
    actions: ReadingOrderEditorActions,
    onAddBooks: () -> Unit,
    modifier: Modifier = Modifier,
    above: (@Composable () -> Unit)? = null,
) {
    val haptics = LocalHaptics.current
    val list = rememberLazyListState()
    val ids = rows.map { it.entryId }
    val focus = remember { EditorFocus() }
    var afterChange by remember { mutableStateOf<AfterChange?>(null) }
    val drag =
        rememberOrderRowDrag(
            list = list,
            entryIds = ids,
            actions =
                OrderRowDragActions(
                    onLift = { entryId ->
                        haptics.longPress()
                        actions.onLift(entryId)
                    },
                    onMoveTo = { index ->
                        haptics.selectionTick()
                        actions.onMoveLifted(index)
                    },
                    onDrop = {
                        haptics.commit()
                        actions.onDrop()
                    },
                    onCancel = actions.onCancelLift,
                ),
        )

    LaunchedEffect(ids, afterChange) {
        val change = afterChange?.takeIf { it.before != ids } ?: return@LaunchedEffect
        val index = list.indexToShow(change.entryId, ids, headers = if (above != null) 2 else 1)
        if (index != null) list.animateScrollToItem(index)
        focus.moveTo(change.entryId)
        afterChange = null
    }

    LazyColumn(
        state = list,
        modifier = modifier,
        contentPadding = PaddingValues(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(SegmentGap),
    ) {
        if (above != null) item(key = DETAILS_KEY, contentType = DETAILS_KEY) { above() }
        item(key = HEADING_KEY, contentType = HEADING_KEY) {
            BooksHeading(count = rows.size, addFocus = focus.addButton, onAddBooks = onAddBooks)
        }
        if (rows.isEmpty()) {
            item(key = "empty", contentType = "empty") { NoBooks() }
        }
        entryRows(rows = rows, drag = drag, focus = focus, pinnedId = afterChange?.entryId) { index, action ->
            val id = ids[index]
            val goesTo =
                if (action == OrderEntryAction.Remove) ids.getOrNull(index + 1) ?: ids.getOrNull(index - 1) else id
            afterChange = AfterChange(entryId = goesTo, before = ids)
            when (action) {
                OrderEntryAction.MoveUp -> actions.onMoveUp(id)
                OrderEntryAction.MoveDown -> actions.onMoveDown(id)
                OrderEntryAction.MoveToTop -> actions.onMoveToTop(id)
                OrderEntryAction.MoveToBottom -> actions.onMoveToBottom(id)
                OrderEntryAction.Remove -> actions.onRemove(id)
            }
        }
    }
}

private fun LazyListScope.entryRows(
    rows: List<OrderedBookRow>,
    drag: OrderRowDrag,
    focus: EditorFocus,
    pinnedId: String?,
    onAction: (index: Int, OrderEntryAction) -> Unit,
) {
    itemsIndexed(items = rows, key = { _, row -> row.entryId }, contentType = { _, _ -> "entry" }) { index, row ->
        val isLifted = drag.liftedId == row.entryId
        KeepComposed(isLifted || pinnedId == row.entryId)
        OrderEntryRow(
            row = row,
            index = index,
            count = rows.size,
            drag = drag,
            menuFocus = focus.menuOf(row.entryId),
            onAction = { onAction(index, it) },
            modifier = settling(isLifted),
        )
    }
}

/** The others glide to their new places. The row in hand is under the finger already. */
private fun LazyItemScope.settling(isLifted: Boolean): Modifier = if (isLifted) Modifier else Modifier.animateItem()

/**
 * Keeps this list item while it is off screen, so that the gesture holding it, or a screen reader's place on it,
 * survives the trip.
 */
@Composable
private fun KeepComposed(isKept: Boolean) {
    val container = LocalPinnableContainer.current
    DisposableEffect(container, isKept) {
        val handle = if (isKept) container?.pin() else null
        onDispose { handle?.release() }
    }
}

/** The list index of [entryId] when it isn't whole on screen, and so has to be scrolled to; null otherwise. */
private suspend fun LazyListState.indexToShow(
    entryId: String?,
    ids: List<String>,
    headers: Int,
): Int? {
    // The rows have just changed; the list lays them out in this frame.
    withFrameNanos {}
    val index = ids.indexOf(entryId)
    if (index < 0) return null
    val layout = layoutInfo
    val isWhole =
        layout.visibleItemsInfo.any { item ->
            item.key == entryId &&
                item.offset >= layout.viewportStartOffset &&
                item.offset + item.size <= layout.viewportEndOffset
        }
    return if (isWhole) null else index + headers
}

/** Where keyboard focus can be sent after a change: any row's menu, or "Add books". */
private class EditorFocus {
    val addButton = FocusRequester()
    private val menus = mutableMapOf<String, FocusRequester>()

    fun menuOf(entryId: String): FocusRequester = menus.getOrPut(entryId) { FocusRequester() }

    /** To [entryId]'s menu, or to "Add books" for null. Does nothing in touch mode, where buttons take no focus. */
    fun moveTo(entryId: String?) {
        val _ = (if (entryId == null) addButton else menuOf(entryId)).requestFocus()
    }
}

/** "Books · 12" and the way to add more, one under the other when they can't share a line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BooksHeading(
    count: Int,
    addFocus: FocusRequester,
    onAddBooks: () -> Unit,
) {
    val haptics = LocalHaptics.current
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.xs, top = Spacing.sm, bottom = Spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.series_order_books_heading, count),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        FilledTonalButton(
            onClick = {
                haptics.press()
                onAddBooks()
            },
            modifier = Modifier.focusRequester(addFocus),
        ) {
            Icon(ListenUpIcons.AddFilled, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(Res.string.series_order_add_books))
        }
    }
}

@Composable
private fun NoBooks() {
    SegmentedGroup {
        SectionSegment {
            Text(
                text = stringResource(Res.string.series_order_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.lg),
            )
        }
    }
}

/** Speaks [text] whenever it changes. It has a size, if a tiny one, because a node without one isn't reported. */
@Composable
private fun Announcement(text: String) {
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = text
        },
    )
}

/** How much of a wide window the order's name and series take; its books have the rest. */
private const val DETAILS_SHARE = 0.4f
private const val DETAILS_KEY = "details"
private const val HEADING_KEY = "heading"
