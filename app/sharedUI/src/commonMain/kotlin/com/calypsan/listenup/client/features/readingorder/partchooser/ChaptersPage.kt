package com.calypsan.listenup.client.features.readingorder.partchooser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpSearchField
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.components.listenUpOutlinedBorder
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.features.readingorder.Announcement
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.chapter_editor_marker_edit_part
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.common_save
import listenup.composeapp.generated.resources.part_chooser_add
import listenup.composeapp.generated.resources.part_chooser_chapters_title
import listenup.composeapp.generated.resources.part_chooser_name_too_long
import listenup.composeapp.generated.resources.part_chooser_search
import listenup.composeapp.generated.resources.part_chooser_search_no_matches
import listenup.composeapp.generated.resources.part_chooser_tap_first
import listenup.composeapp.generated.resources.part_chooser_tap_last
import listenup.composeapp.generated.resources.part_chooser_use
import listenup.composeapp.generated.resources.series_order_chapters_changed
import listenup.composeapp.generated.resources.series_order_name_label
import org.jetbrains.compose.resources.stringResource

/** The chapter to bring into view, by its place in the book, and with [takesFocus] to put a screen reader on. */
private data class Landing(
    val index: Int,
    val takesFocus: Boolean,
)

/** Where the reader says which chapters are the part, by the first and the last one, and what it is called. */
@Composable
internal fun ChaptersPage(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
    onBack: () -> Unit,
) {
    var isSearching by rememberSaveable { mutableStateOf(state.query.isNotEmpty()) }
    // The search has a list of its own, so that closing it finds the whole one where it was.
    val wholeList = rememberLazyListState()
    val foundList = rememberLazyListState()
    val focus = remember { ChapterFocus() }
    var landing by remember { mutableStateOf<Landing?>(null) }
    var hasPicked by rememberSaveable { mutableStateOf(false) }
    val total = rememberChapterTotal(state)

    ShowChosenAtFirst(state, wholeList)
    LandOnChapter(state = state, landing = landing, list = wholeList, focus = focus, onLanded = { landing = null })
    val closeSearch = {
        isSearching = false
        onEvent(PartChooserEvent.ChangeQuery(""))
    }
    PlatformBackHandler(enabled = isSearching) { closeSearch() }

    ChooserLayout(
        list = if (isSearching) foundList else wholeList,
        topBar = {
            if (isSearching) {
                ChapterSearchBar(query = state.query, onEvent = onEvent, onClose = closeSearch)
            } else {
                ChaptersBar(state = state, onBack = onBack, onSearch = { isSearching = true })
            }
        },
        above = {
            if (!isSearching) NameAndNote(state, onEvent)
        },
        controls = {
            overlapLabel(state.overlaps)?.let { ChooserNote(it) }
            PartEnds(state) { end ->
                onEvent(PartChooserEvent.MoveMarker(end))
                val chosen = if (end == PartEnd.First) state.first else state.last
                if (chosen != null) {
                    if (isSearching) closeSearch()
                    landing = Landing(chosen.index, takesFocus = true)
                }
            }
        },
        finish = { FinishPart(state, onDone = { onEvent(PartChooserEvent.Done) }) },
    ) {
        if (state.chapters.isEmpty()) item(key = "none", contentType = "note") { NoChapters() }
        items(state.chapters, key = { it.index }, contentType = { "chapter" }) { chapter ->
            ChapterRow(
                chapter = chapter,
                end = state.endAt(chapter.index),
                becomes = state.marker,
                total = total,
                focus = focus.of(chapter.index),
                onPick = {
                    hasPicked = true
                    if (isSearching) {
                        isSearching = false
                        landing = Landing(chapter.index, takesFocus = true)
                    }
                    onEvent(PartChooserEvent.PickChapter(chapter.index))
                },
            )
        }
    }
    // Not on opening a part to change it: nothing has been chosen yet by then.
    if (hasPicked) Announcement(state.spokenChoice().orEmpty())
}

/** The last chapter's number, or null where none has one. The state lists only what a search finds, so it is kept. */
@Composable
private fun rememberChapterTotal(state: PartChooserUiState.Chapters): Int? {
    var total by rememberSaveable { mutableIntStateOf(0) }
    if (state.query.isEmpty()) total = state.chapters.mapNotNull { it.number }.maxOrNull() ?: 0
    return total.takeIf { it > 0 }
}

/** What the part is called, and a word where its chapters were lost. */
@Composable
private fun NameAndNote(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (state.hasLostChapters) ChooserNote(stringResource(Res.string.series_order_chapters_changed))
        if (state.first != null) PartNameField(state, onEvent)
    }
}

/** Brings the chapter of [landing] into view, once the whole list is there. */
@Composable
private fun LandOnChapter(
    state: PartChooserUiState.Chapters,
    landing: Landing?,
    list: LazyListState,
    focus: ChapterFocus,
    onLanded: () -> Unit,
) {
    LaunchedEffect(landing, state.query) {
        if (landing == null || state.query.isNotEmpty()) return@LaunchedEffect
        list.bringIntoView(state.chapters.indexOfFirst { it.index == landing.index })
        if (landing.takesFocus) focus.moveTo(landing.index)
        onLanded()
    }
}

/** Opens at the chapters that are chosen already, as they are when a part is being changed. */
@Composable
private fun ShowChosenAtFirst(
    state: PartChooserUiState.Chapters,
    list: LazyListState,
) {
    var hasShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (hasShown) return@LaunchedEffect
        hasShown = true
        state.first?.let { list.scrollToItem(it.index + CHOOSER_HEADERS) }
    }
}

/** Which end of the part the chapter at [index] is; a part of one chapter calls it the first. */
private fun PartChooserUiState.Chapters.endAt(index: Int): PartEnd? =
    when (index) {
        first?.index -> PartEnd.First
        last?.index -> PartEnd.Last
        else -> null
    }

/** Scrolls to the chapter at [position] in the list, unless it is whole on screen. */
private suspend fun LazyListState.bringIntoView(position: Int) {
    if (position < 0) return
    // The list may have just come back from a search; it lays its rows out in this frame.
    withFrameNanos {}
    val index = position + CHOOSER_HEADERS
    val layout = layoutInfo
    val isWhole =
        layout.visibleItemsInfo.any { item ->
            item.index == index &&
                item.offset >= layout.viewportStartOffset &&
                item.offset + item.size <= layout.viewportEndOffset
        }
    if (!isWhole) scrollToItem(index)
    withFrameNanos {}
}

/** Puts a screen reader on a chapter. */
private class ChapterFocus {
    private val rows = mutableMapOf<Int, FocusRequester>()

    fun of(index: Int): FocusRequester = rows.getOrPut(index) { FocusRequester() }

    fun moveTo(index: Int) {
        val _ = of(index).requestFocus()
    }
}

@Composable
private fun ChaptersBar(
    state: PartChooserUiState.Chapters,
    onBack: () -> Unit,
    onSearch: () -> Unit,
) {
    val haptics = LocalHaptics.current
    ChooserBar(
        title =
            stringResource(
                if (state.purpose == PartChooserPurpose.Change) {
                    Res.string.chapter_editor_marker_edit_part
                } else {
                    Res.string.part_chooser_chapters_title
                },
            ),
        stepsBack = state.stepsBack,
        onBack = onBack,
    ) {
        IconButton(
            onClick = {
                haptics.press()
                onSearch()
            },
        ) { Icon(ListenUpIcons.SearchFilled, stringResource(Res.string.part_chooser_search)) }
    }
}

/** The search in the bar's place, ready to type in. */
@Composable
private fun ChapterSearchBar(
    query: String,
    onEvent: (PartChooserEvent) -> Unit,
    onClose: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val keyboard = LocalFocusManager.current
    val field = rememberForwardingTextFieldState(query) { onEvent(PartChooserEvent.ChangeQuery(it)) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { val _ = focus.requestFocus() }
    Row(
        modifier =
            Modifier
                .windowInsetsPadding(
                    WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).padding(start = Spacing.xs, end = Spacing.lg, top = Spacing.sm, bottom = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = {
                haptics.press()
                onClose()
            },
        ) { Icon(ListenUpIcons.ArrowBack, stringResource(Res.string.common_back)) }
        ListenUpSearchField(
            state = field,
            onSubmit = { keyboard.clearFocus() },
            placeholder = stringResource(Res.string.part_chooser_search),
            clearable = true,
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
    }
}

/** What the part is called: its first chapter's name until something is typed. */
@Composable
private fun PartNameField(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
) {
    val focus = LocalFocusManager.current
    // Another first chapter suggests another name, so the field starts over from the state's: that holds what was typed.
    val name =
        rememberForwardingTextFieldState(initial = state.name, key = state.suggestedName) {
            onEvent(PartChooserEvent.Rename(it))
        }
    ListenUpTextField(
        state = name,
        label = stringResource(Res.string.series_order_name_label),
        placeholder = state.suggestedName,
        shape = OutlinedTextFieldDefaults.shape,
        // What is typed while the part is on its way wouldn't be in it.
        enabled = !state.isSaving,
        isError = state.isNameTooLong,
        supportingText =
            ifOrNull(state.isNameTooLong) {
                stringResource(Res.string.part_chooser_name_too_long, ReadingOrderPartName.MAX_LENGTH)
            },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        onKeyboardAction = { focus.clearFocus() },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The two ends side by side, or one under the other at a large font. The one the next tap sets is outlined. */
@Composable
private fun PartEnds(
    state: PartChooserUiState.Chapters,
    onChoose: (PartEnd) -> Unit,
) {
    val end = @Composable { which: PartEnd, modifier: Modifier ->
        PartEndButton(
            label = stringResource(which.label),
            chosen = state.chosenAt(which),
            isNext = state.marker == which,
            onClick = { onChoose(which) },
            modifier = modifier,
        )
    }
    if (isLargeFontScale()) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            PartEnd.entries.forEach { end(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            PartEnd.entries.forEach { end(it, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun PartEndButton(
    label: String,
    chosen: String,
    isNext: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier =
            modifier.selectable(selected = isNext, role = Role.Button) {
                haptics.selectionTick()
                onClick()
            },
        shape = shape,
        color = if (isNext) colors.surface else Color.Transparent,
        border = if (isNext) listenUpOutlinedBorder(enabled = true).copy(width = 2.dp) else null,
    ) {
        Column(
            Modifier.heightIn(min = END_HEIGHT).padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text(
                text = chosen,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
        }
    }
}

/** What to tap next while an end is missing; else how much was chosen. The button is there from the first tap on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FinishPart(
    state: PartChooserUiState.Chapters,
    onDone: () -> Unit,
) {
    val hint =
        when {
            state.first == null -> stringResource(Res.string.part_chooser_tap_first)
            state.last == null -> stringResource(Res.string.part_chooser_tap_last)
            else -> state.totalLabel()
        }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = Spacing.md),
        )
        if (state.first != null) {
            ListenUpButton(
                text =
                    stringResource(
                        when (state.purpose) {
                            PartChooserPurpose.Add -> Res.string.part_chooser_add
                            PartChooserPurpose.Use -> Res.string.part_chooser_use
                            PartChooserPurpose.Change -> Res.string.common_save
                        },
                    ),
                onClick = onDone,
                enabled = state.canFinish || state.isSaving,
                isLoading = state.isSaving,
                fillMaxWidth = false,
            )
        }
    }
}

@Composable
private fun NoChapters() {
    Text(
        text = stringResource(Res.string.part_chooser_search_no_matches),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(Spacing.lg).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private val END_HEIGHT = 56.dp
