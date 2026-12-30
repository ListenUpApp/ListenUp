package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.calypsan.listenup.client.design.components.ExplainedName
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.components.OfflineBanner
import com.calypsan.listenup.client.design.components.SectionSegment
import com.calypsan.listenup.client.design.components.SegmentGap
import com.calypsan.listenup.client.design.components.SegmentedGroup
import com.calypsan.listenup.client.design.components.UnavailableControl
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.readingorder.components.OrderEntryAction
import com.calypsan.listenup.client.features.readingorder.components.OrderEntryRow
import com.calypsan.listenup.client.features.readingorder.components.OrderRowDrag
import com.calypsan.listenup.client.features.readingorder.components.OrderRowDragActions
import com.calypsan.listenup.client.features.readingorder.components.RowEditing
import com.calypsan.listenup.client.features.readingorder.components.rememberOrderRowDrag
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_add_books
import listenup.composeapp.generated.resources.series_order_books_heading
import listenup.composeapp.generated.resources.series_order_edit_title
import listenup.composeapp.generated.resources.series_order_empty
import listenup.composeapp.generated.resources.series_order_new_note_flat
import listenup.composeapp.generated.resources.series_order_offline_body
import listenup.composeapp.generated.resources.series_order_series_label
import listenup.composeapp.generated.resources.server_support_option_order_editing
import org.jetbrains.compose.resources.stringResource

/**
 * The editor of an order that is there: what it is, then its books. On a wide window the two stand side by side, and
 * the books have the window's whole height.
 *
 * @param announcement what a screen reader hears about the last move.
 * @param onChooseChapters choose which chapters of a row's book are a part of the order: a new one, or the row itself.
 * @param returnTo the row to put a screen reader back on, once its chapters were chosen; [onReturned] when it is there.
 * @param isGone the order has gone, and this is its last look while the screen slides away.
 * @param isCountingFollowers Delete was asked for, and the dialog waits to say who follows the order.
 */
@Composable
internal fun ReadingOrderEditorContent(
    state: ReadingOrderEditorUiState.Ready,
    announcement: String,
    actions: ReadingOrderEditorActions,
    onAddBooks: () -> Unit,
    onChooseChapters: (entryId: String) -> Unit,
    returnTo: String?,
    onReturned: () -> Unit,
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
    // One list for both layouts, so that turning the device keeps the reader's place in it.
    val list = rememberLazyListState()
    KeepPlaceAcrossLayouts(list = list, isWide = isWide)
    val focus = remember { EditorFocus() }
    LaunchedEffect(returnTo) {
        val entryId = returnTo ?: return@LaunchedEffect
        withFrameNanos {}
        // A row that isn't on screen has nothing to put the focus on.
        if (list.layoutInfo.visibleItemsInfo.any { it.key == entryId }) focus.moveTo(entryId)
        onReturned()
    }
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
                        state = state,
                        list = list,
                        actions = actions,
                        onAddBooks = onAddBooks,
                        onChooseChapters = onChooseChapters,
                        focus = focus,
                        modifier = Modifier.weight(1f - DETAILS_SHARE).fillMaxHeight(),
                    )
                }
            } else {
                OrderBooks(
                    state = state,
                    list = list,
                    actions = actions,
                    onAddBooks = onAddBooks,
                    onChooseChapters = onChooseChapters,
                    focus = focus,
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
                text = stringResource(Res.string.series_order_new_note_flat, state.seriesName),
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
    state: ReadingOrderEditorUiState.Ready,
    list: LazyListState,
    actions: ReadingOrderEditorActions,
    onAddBooks: () -> Unit,
    onChooseChapters: (entryId: String) -> Unit,
    focus: EditorFocus,
    modifier: Modifier = Modifier,
    above: (@Composable () -> Unit)? = null,
) {
    val haptics = LocalHaptics.current
    val rows = state.rows
    val ids = rows.map { it.entryId }
    val currentIds by rememberUpdatedState(ids)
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

    afterChange?.let { change ->
        FollowChange(
            change = change,
            currentIds = { currentIds },
            list = list,
            focus = focus,
            headers = if (above != null) 2 else 1,
        ) {
            afterChange = null
        }
    }

    // Hosted here, not in each row: a row scrolled away would take its explanation with it.
    ExplainedOption(stringResource(Res.string.server_support_option_order_editing), state.editing) { explain ->
        ExplainedOption(ExplainedName.AddingBookParts, state.partsSupport) { explainParts ->
            LazyColumn(
                state = list,
                modifier = modifier,
                contentPadding = PaddingValues(bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(SegmentGap),
            ) {
                if (above != null) item(key = DETAILS_KEY, contentType = DETAILS_KEY) { above() }
                item(key = HEADING_KEY, contentType = HEADING_KEY) {
                    BooksHeading(
                        count = rows.size,
                        headingFocus = focus.heading,
                        editing = state.editing,
                        onAddBooks = onAddBooks,
                    )
                }
                if (rows.isEmpty()) {
                    item(key = "empty", contentType = "empty") { NoBooks() }
                }
                entryRows(
                    rows = rows,
                    drag = drag,
                    focus = focus,
                    pinnedId = afterChange?.entryId,
                    editing =
                        RowEditing(
                            availability = state.editing,
                            onExplain = { explain?.invoke() },
                            parts = state.partsSupport,
                            onExplainParts = { explainParts?.invoke() },
                        ),
                    partAction = state::partAction,
                ) { id, action ->
                    if (action.isAboutParts) {
                        onChooseChapters(id)
                        return@entryRows
                    }
                    val goesTo = if (action == OrderEntryAction.Remove) ids.nextTo(id) else id
                    afterChange = AfterChange(entryId = goesTo, before = ids)
                    actions.run(action, id)
                }
            }
        }
    }
}

/** Brings the row that [change] was made to into view, and focus with it, once the rows have changed. */
@Composable
private fun FollowChange(
    change: AfterChange,
    currentIds: () -> List<String>,
    list: LazyListState,
    focus: EditorFocus,
    headers: Int,
    onFollowed: () -> Unit,
) {
    LaunchedEffect(change) {
        // An action that does anything changes the rows at once. One that did nothing leaves nothing to follow, and
        // a later change from elsewhere mustn't be taken for it.
        val changed =
            withTimeoutOrNull(ACTION_SETTLES_WITHIN) { snapshotFlow { currentIds() }.first { it != change.before } }
        if (changed != null) {
            val index = list.indexToShow(change.entryId, changed, headers)
            if (index != null) list.animateScrollToItem(index)
            focus.moveTo(change.entryId)
        }
        onFollowed()
    }
}

/** The entry after [id], or else the one before it. */
private fun List<String>.nextTo(id: String): String? {
    val index = indexOf(id)
    return getOrNull(index + 1) ?: getOrNull(index - 1)
}

/** Does what a row's menu says to the entry [id]. The two about parts open a page instead. */
private fun ReadingOrderEditorActions.run(
    action: OrderEntryAction,
    id: String,
) {
    when (action) {
        OrderEntryAction.MoveUp -> {
            onMoveUp(id)
        }

        OrderEntryAction.MoveDown -> {
            onMoveDown(id)
        }

        OrderEntryAction.MoveToTop -> {
            onMoveToTop(id)
        }

        OrderEntryAction.MoveToBottom -> {
            onMoveToBottom(id)
        }

        OrderEntryAction.Remove -> {
            onRemove(id)
        }

        OrderEntryAction.AddPart, OrderEntryAction.EditPart -> {}
    }
}

/** What [row]'s menu says about parts of its book: add one to a whole book, or change the one it is. */
private fun ReadingOrderEditorUiState.Ready.partAction(row: OrderedBookRow): OrderEntryAction? =
    when {
        row.part != null -> OrderEntryAction.EditPart
        offersPartOf(row) -> OrderEntryAction.AddPart
        else -> null
    }

private fun LazyListScope.entryRows(
    rows: List<OrderedBookRow>,
    drag: OrderRowDrag,
    focus: EditorFocus,
    pinnedId: String?,
    editing: RowEditing,
    partAction: (OrderedBookRow) -> OrderEntryAction?,
    onAction: (entryId: String, OrderEntryAction) -> Unit,
) {
    itemsIndexed(items = rows, key = { _, row -> row.entryId }, contentType = { _, _ -> "entry" }) { index, row ->
        val isLifted = drag.liftedId == row.entryId
        KeepComposed(isLifted || pinnedId == row.entryId)
        OrderEntryRow(
            row = row,
            index = index,
            count = rows.size,
            partAction = partAction(row),
            drag = drag,
            focus = focus.rowOf(row.entryId),
            editing = editing,
            onAction = { onAction(row.entryId, it) },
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

/**
 * Where focus is sent after a change: to a row, or to the books' heading. Both take focus in touch mode too, unlike a
 * button, so that a screen reader's focus can go with it instead of falling back to the top of the screen.
 */
private class EditorFocus {
    val heading = FocusRequester()
    private val rows = mutableMapOf<String, FocusRequester>()

    fun rowOf(entryId: String): FocusRequester = rows.getOrPut(entryId) { FocusRequester() }

    /** To [entryId]'s row, or to the heading for null, when no row is left. */
    fun moveTo(entryId: String?) {
        val _ = (if (entryId == null) heading else rowOf(entryId)).requestFocus()
    }
}

/**
 * Keeps the reader's place in [list] when the layout changes, as turning the device does: narrow, the order's details
 * are the list's first item, and wide they sit beside it, so every book's index moves by one. The top stays the top.
 */
@Composable
private fun KeepPlaceAcrossLayouts(
    list: LazyListState,
    isWide: Boolean,
) {
    var laidOutWide by rememberSaveable { mutableStateOf(isWide) }
    LaunchedEffect(isWide) {
        if (laidOutWide == isWide) return@LaunchedEffect
        laidOutWide = isWide
        val index = list.firstVisibleItemIndex
        val offset = list.firstVisibleItemScrollOffset
        when {
            isWide && index == 0 -> list.scrollToItem(0)
            isWide -> list.scrollToItem(index - 1, offset)
            index > 0 || offset > 0 -> list.scrollToItem(index + 1, offset)
        }
    }
}

/** "In this order · 12" and the way to add more, one under the other when they can't share a line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BooksHeading(
    count: Int,
    headingFocus: FocusRequester,
    editing: FeatureAvailability,
    onAddBooks: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.xs, top = Spacing.sm, bottom = Spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.series_order_books_heading, count),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.focusRequester(headingFocus).focusable().semantics { heading() },
        )
        if (editing.isAvailable) {
            AddBooksButton(isEnabled = true, onClick = onAddBooks)
        } else {
            UnavailableControl(
                name = stringResource(Res.string.series_order_add_books),
                availability = editing,
                alignment = Alignment.End,
                explainedAs = stringResource(Res.string.server_support_option_order_editing),
            ) {
                AddBooksButton(isEnabled = false, onClick = {})
            }
        }
    }
}

@Composable
private fun AddBooksButton(
    isEnabled: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    FilledTonalButton(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = isEnabled,
    ) {
        Icon(ListenUpIcons.AddFilled, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(Res.string.series_order_add_books))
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

/**
 * Speaks [text] whenever it changes. It has a size, if a tiny one, because a node without one isn't reported. Once
 * spoken it is taken away, so that a screen reader moving through the screen later doesn't land on old news.
 */
@Composable
internal fun Announcement(text: String) {
    var spoken by remember { mutableStateOf("") }
    LaunchedEffect(text) {
        spoken = text
        delay(ANNOUNCEMENT_HOLD)
        spoken = ""
    }
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            if (spoken.isNotEmpty()) contentDescription = spoken
        },
    )
}

/** Long enough for a screen reader to have taken up what was announced. */
private val ANNOUNCEMENT_HOLD = 3.seconds

/** A move, a removal: the rows show it within a frame when it does anything. */
private val ACTION_SETTLES_WITHIN = 1.seconds

/** How much of a wide window the order's name and series take; its books have the rest. */
private const val DETAILS_SHARE = 0.4f
private const val DETAILS_KEY = "details"
private const val HEADING_KEY = "heading"
