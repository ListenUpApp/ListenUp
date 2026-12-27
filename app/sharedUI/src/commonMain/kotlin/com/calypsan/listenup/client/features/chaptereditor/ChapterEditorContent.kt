package com.calypsan.listenup.client.features.chaptereditor

import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.clearText
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import listenup.composeapp.generated.resources.chapter_editor_add_at_playhead
import listenup.composeapp.generated.resources.chapter_editor_clear_search
import listenup.composeapp.generated.resources.chapter_editor_jump_to_title
import listenup.composeapp.generated.resources.chapter_editor_no_matches
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.chaptereditor.PartSuggestion
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineChapter
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineFileBoundary
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineLane
import com.calypsan.listenup.client.domain.model.Chapter
import listenup.composeapp.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import com.calypsan.listenup.client.design.theme.ContentShapes
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers

private val PANE_SHAPE = ContentShapes.card
private val LIST_PANE_WIDTH = 480.dp

/**
 * A chapter, paired with the number it carries in the whole book.
 *
 * The pairing exists so filtering cannot renumber anything. The list's search narrows what is
 * shown, and numbering the *visible* rows would relabel chapter 213 as chapter 1 the moment
 * someone typed — so the number travels with the chapter rather than being recovered from its
 * position in whatever list is on screen.
 *
 * @property chapter the boundary itself.
 * @property number the number it is shown with everywhere, or null when it is shown as its part's header.
 */
data class NumberedChapter(
    val chapter: Chapter,
    val number: Int?,
)

/**
 * Pairs every chapter with its true number, before any filtering happens.
 *
 * Call this on the full set and filter the result — never the other way round.
 */
fun List<Chapter>.numbered(): List<NumberedChapter> {
    val numbers = ChapterNumbers.of(this)
    return mapIndexed { i, chapter -> NumberedChapter(chapter, numbers.numberAt(i)) }
}

/**
 * The editor's two panes: the timeline you navigate with, and the list you edit from.
 *
 * Side by side when there is room, stacked when there is not. The split is not cosmetic — the
 * spec is explicit that the list alone must be sufficient, with the timeline as "optional spatial
 * sugar", which is exactly what makes the stacked layout acceptable rather than a degraded one.
 *
 * @param chapters the working set, already numbered against the full book.
 * @param bookDurationMs the book's own duration, from the book — not the last chapter's end.
 * @param geometry the detail lane's current window.
 * @param isWide whether there is room for two panes.
 * @param selectedChapterId the boundary the list and lane share focus on.
 * @param playheadMs reads the transport position, or null when nothing is playing. A reader rather
 *   than a value, so a playback tick redraws only what shows the playhead — the lane's line and the
 *   row whose "Now" badge actually changes — instead of the whole editor.
 * @param onSelect focus a boundary.
 * @param rowEdits the edits each row makes in place: nudge, snap, lock and exact time.
 * @param lockedChapterIds boundaries currently pinned, so the row's lock reads as state rather
 *   than as a button that does nothing visible.
 * @param query narrows the list only — the timeline keeps showing the whole book, because the lane
 *   is a picture of the audio and hiding parts of it would misrepresent what is there.
 * @param onQueryChange the search box changed.
 * @param rowMenu what each row's overflow menu offers.
 * @param onRetime a boundary was dragged to a new start — once per drag, on release.
 * @param lane the timeline's window and any drag in progress; [onLaneChange] receives the next one.
 * @param modifier Modifier for the content.
 * @param contentPadding insets from the scaffold.
 * @param fileBoundaries read-only audio-file dividers.
 * @param ghosts drift preview positions, drawn alongside the current ones.
 * @param partSuggestion the offer to mark chapters that look like parts, drawn above the list.
 * @param markers what the header rows and the offer do.
 */
@Composable
fun ChapterEditorContent(
    chapters: List<NumberedChapter>,
    bookDurationMs: Long,
    lane: TimelineLane,
    onLaneChange: (TimelineLane) -> Unit,
    isWide: Boolean,
    selectedChapterId: String?,
    playheadMs: () -> Long?,
    onSelect: (String) -> Unit,
    rowEdits: ChapterRowEdits,
    rowMenu: ChapterRowMenuActions,
    modifier: Modifier = Modifier,
    onAddAtPlayhead: (() -> Unit)? = null,
    onRetime: (String, Long) -> Unit = { _, _ -> },
    lockedChapterIds: Set<String> = [],
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp),
    fileBoundaries: List<TimelineFileBoundary> = [],
    ghosts: List<TimelineChapter> = [],
    partSuggestion: PartSuggestion? = null,
    markers: ChapterMarkerActions = ChapterMarkerActions(),
) {
    val timeline: @Composable (Modifier) -> Unit = { paneModifier ->
        ChapterTimelinePane(
            chapters = chapters,
            bookDurationMs = bookDurationMs,
            lane = lane,
            onLaneChange = onLaneChange,
            selectedChapterId = selectedChapterId,
            playheadMs = playheadMs,
            fileBoundaries = fileBoundaries,
            ghosts = ghosts,
            lockedChapterIds = lockedChapterIds,
            onRetime = onRetime,
            modifier = paneModifier,
        )
    }
    val list: @Composable (Modifier) -> Unit = { paneModifier ->
        ChapterListPane(
            chapters = chapters,
            selectedChapterId = selectedChapterId,
            playheadMs = playheadMs,
            onSelect = onSelect,
            onAddAtPlayhead = onAddAtPlayhead,
            rowEdits = rowEdits,
            rowMenu = rowMenu,
            lockedChapterIds = lockedChapterIds,
            query = query,
            onQueryChange = onQueryChange,
            partSuggestion = partSuggestion,
            markers = markers,
            modifier = paneModifier,
        )
    }

    if (isWide) {
        Row(
            modifier
                .fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding)
                .padding(horizontal = Spacing.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            timeline(Modifier.weight(1f))
            // The search field lives in the list, so the list rises above the keyboard; the
            // timeline beside it keeps its height.
            list(Modifier.width(LIST_PANE_WIDTH).imePadding())
        }
    } else {
        Column(
            modifier
                .fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            timeline(Modifier.fillMaxWidth())
            list(Modifier.fillMaxWidth().weight(1f).imePadding())
        }
    }
}

@Composable
private fun ChapterListPane(
    chapters: List<NumberedChapter>,
    selectedChapterId: String?,
    playheadMs: () -> Long?,
    onSelect: (String) -> Unit,
    rowEdits: ChapterRowEdits,
    rowMenu: ChapterRowMenuActions,
    lockedChapterIds: Set<String>,
    query: String,
    onQueryChange: (String) -> Unit,
    partSuggestion: PartSuggestion?,
    markers: ChapterMarkerActions,
    modifier: Modifier = Modifier,
    onAddAtPlayhead: (() -> Unit)? = null,
) {
    // Filtered here, after numbering: `chapters` arrives numbered against the whole book, so a
    // narrowed list still calls chapter 213 by its real number. See [matching].
    val visible = chapters.matching(query)
    val queryState = rememberForwardingTextFieldState(query, onEdited = onQueryChange)
    // Derived, so a tick inside the same chapter changes nothing a row can see. The rows recompose
    // when the playing chapter changes, not every time the playhead moves.
    val currentChapters by rememberUpdatedState(chapters)
    val playingIds by remember(playheadMs) {
        derivedStateOf { playingChapterIds(currentChapters, playheadMs()) }
    }
    val hasPlayhead by remember(playheadMs) { derivedStateOf { playheadMs() != null } }
    val listState = rememberLazyListState()
    val hasSuggestion = partSuggestion != null
    // A keyed list holds its place on the first chapter, so an offer arriving above it would land just
    // out of view. Brought in only from the top: a reader further down keeps their place.
    LaunchedEffect(hasSuggestion) {
        if (hasSuggestion && listState.firstVisibleItemIndex <= 1) listState.scrollToItem(0)
    }

    Column(
        modifier
            .clip(PANE_SHAPE)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ListenUpTextField(
            state = queryState,
            placeholder = stringResource(Res.string.chapter_editor_jump_to_title),
            leadingIcon = ListenUpIcons.SearchFilled,
            trailingIcon = if (queryState.text.isEmpty()) null else ListenUpIcons.CloseFilled,
            onTrailingClick = queryState::clearText,
            trailingIconContentDescription = stringResource(Res.string.chapter_editor_clear_search),
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )

        if (visible.isEmpty()) {
            Text(
                text = stringResource(Res.string.chapter_editor_no_matches, query.trim()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }

        // A search result is a flat set: a header says where a chapter sits in the book, and with
        // the rows around it filtered out it would be saying so about the wrong ones.
        val isBrowsing = query.isBlank()

        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // In the list rather than above it, so the offer scrolls away instead of taking height
            // from a phone's already-stacked panes.
            if (isBrowsing && partSuggestion != null) {
                item(key = "part-suggestion", contentType = "part-suggestion") {
                    PartSuggestionCard(
                        suggestion = partSuggestion,
                        onAccept = markers.onAcceptSuggestion,
                        onDismiss = markers.onDismissSuggestion,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
            }
            // Keyed by chapter id, not index: retiming re-sorts the list, and an index key would
            // make Compose reuse the wrong row's state — the selected row's highlight would jump
            // to whatever now occupies its old position.
            visible.forEach { numbered ->
                if (isBrowsing) chapterMarkerHeaders(numbered.chapter, markers)
                item(key = numbered.chapter.id, contentType = "chapter") {
                    ChapterEditRow(
                        chapter = numbered.chapter,
                        number = numbered.number,
                        isSelected = numbered.chapter.id == selectedChapterId,
                        isPlaying = numbered.chapter.id in playingIds,
                        onSelect = { onSelect(numbered.chapter.id) },
                        onNudge = { step -> rowEdits.onNudge(numbered.chapter.id, step) },
                        onSnapToPlayhead = { rowEdits.onSnapToPlayhead(numbered.chapter.id) },
                        onToggleLock = { rowEdits.onToggleLock(numbered.chapter.id) },
                        menu = rowMenu,
                        onEditTime = { rowEdits.onEditTime(numbered.chapter.id) },
                        isLocked = numbered.chapter.id in lockedChapterIds,
                    )
                }
            }
            // The list's last row is the way to add a chapter to a book that already has some —
            // the spec draws it here, and iOS and web offer the same control. Only the empty
            // state had it on Android, so a book missing one chapter could not gain it.
            // Absent, not disabled, without a playhead — the same call iOS and web made: with no
            // playhead the add would land on the first chapter's boundary and be refused silently.
            if (onAddAtPlayhead != null && hasPlayhead) {
                item(key = "add-at-playhead", contentType = "add-at-playhead") {
                    TextButton(
                        onClick = onAddAtPlayhead,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        Icon(ListenUpIcons.AddFilled, contentDescription = null)
                        Text(
                            text = stringResource(Res.string.chapter_editor_add_at_playhead),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The chapters the playhead is inside, or none without one.
 *
 * A set rather than a single id because a draft mid-edit can briefly overlap two spans, and every
 * row that contains the playhead has always said so.
 */
internal fun playingChapterIds(
    chapters: List<NumberedChapter>,
    playheadMs: Long?,
): Set<String> {
    if (playheadMs == null) return emptySet()
    return chapters.mapNotNullTo(mutableSetOf()) { numbered ->
        numbered.chapter.id.takeIf { playheadMs.isInside(numbered.chapter) }
    }
}

/** True when the playhead is inside [chapter]'s span — start inclusive, end exclusive. */
private fun Long.isInside(chapter: Chapter): Boolean =
    this >= chapter.startTime && this < chapter.startTime + chapter.duration
