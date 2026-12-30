package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.UnavailableControl
import com.calypsan.listenup.client.design.components.rememberOverlayErrors
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.bookdetail.components.formatBookDay
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.seriesdetail.components.META_SEPARATOR
import com.calypsan.listenup.client.features.seriesdetail.components.entryLine
import com.calypsan.listenup.client.features.seriesdetail.components.spokenEntryLine
import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.readingorder.PartSheetViewModel
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_finished_on
import listenup.composeapp.generated.resources.book_detail_mark_as_finished
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.common_percent
import listenup.composeapp.generated.resources.common_play
import listenup.composeapp.generated.resources.discover_activity_open
import listenup.composeapp.generated.resources.part_finished_with
import listenup.composeapp.generated.resources.part_mark_not_finished
import listenup.composeapp.generated.resources.part_start_over
import listenup.composeapp.generated.resources.series_continue
import listenup.composeapp.generated.resources.series_listen_again
import listenup.composeapp.generated.resources.series_not_started
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** What the sheet of a part asks for. */
internal data class PartSheetActions(
    val onPlay: () -> Unit,
    val onStartOver: () -> Unit,
    val onOpenBook: (bookId: String) -> Unit,
    val onMarkFinished: (isFinished: Boolean) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * A part of a book has no page of its own. This sheet says what it is and how far the listener is, starts it at the
 * right place, and marks it as finished.
 *
 * @param book the book it is a part of, for its cover.
 * @param onPlay plays it from where it was left; [onStartOver] from its beginning. Both close the sheet.
 */
@Composable
internal fun PartSheet(
    entryId: String,
    book: BookListItem?,
    onPlay: () -> Unit,
    onStartOver: () -> Unit,
    onOpenBook: (bookId: String) -> Unit,
    onDismiss: () -> Unit,
    viewModel: PartSheetViewModel = koinViewModel(key = "part-sheet/$entryId") { parametersOf(entryId) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    PartSheet(
        state = state,
        book = book,
        actions =
            PartSheetActions(
                onPlay = {
                    onDismiss()
                    onPlay()
                },
                onStartOver = {
                    onDismiss()
                    onStartOver()
                },
                onOpenBook = { bookId ->
                    onDismiss()
                    onOpenBook(bookId)
                },
                // The sheet changes in place, and what it then offers is the way back.
                onMarkFinished = viewModel::markFinished,
                onDismiss = onDismiss,
            ),
    )
}

/** [PartSheet] without its view model. */
@Composable
internal fun PartSheet(
    state: PartSheetUiState,
    book: BookListItem?,
    actions: PartSheetActions,
) {
    val close by rememberUpdatedState(actions.onDismiss)
    val isGone = state is PartSheetUiState.Gone
    LaunchedEffect(isGone) { if (isGone) close() }
    val errors = rememberOverlayErrors()
    AdaptiveSheet(title = null, onDismiss = actions.onDismiss, errors = errors) { _ ->
        when (state) {
            is PartSheetUiState.Ready -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                ) {
                    PartHeader(state, book)
                    PartState(state)
                    PartButtons(
                        state = state,
                        actions = actions,
                        onMark = { isFinished ->
                            errors.clear()
                            actions.onMarkFinished(isFinished)
                        },
                    )
                }
            }

            is PartSheetUiState.Loading, is PartSheetUiState.Gone -> {
                Box(Modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
                    ListenUpLoadingIndicator()
                }
            }
        }
    }
}

/** Its book's cover, its name, and where it is from. */
@Composable
private fun PartHeader(
    state: PartSheetUiState.Ready,
    book: BookListItem?,
) {
    val spoken = spokenEntryLine(state.note, state.chapters)
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // At a large font the name needs the room.
        if (book != null && !isLargeFontScale()) {
            BookCoverImage(
                bookId = book.id.value,
                coverPath = book.coverPath,
                coverHash = book.coverHash,
                contentDescription = null,
                title = book.title,
                author = book.authors.firstOrNull()?.name,
                modifier = Modifier.size(COVER_SIZE).clip(MaterialTheme.shapes.small),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                text = state.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = entryLine(state.note, state.chapters),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = spoken },
            )
        }
    }
}

/** How far the listener is. A screen reader hears it change when the part is marked. */
@Composable
private fun PartState(state: PartSheetUiState.Ready) {
    Text(
        text = state.stateLabel(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** "39% · 3h 50m left", "Finished · 23 Dec 2026", "Finished with Winter Tales", or "Not started · 5h 3m". */
@Composable
private fun PartSheetUiState.Ready.stateLabel(): String {
    val finishedAt = finishedAtMs
    val begun = progress as? EntryProgressUi.InProgress
    return when {
        isFinishedWithBook -> {
            stringResource(Res.string.part_finished_with, bookTitle)
        }

        finishedAt != null -> {
            stringResource(Res.string.book_detail_finished_on, formatBookDay(finishedAt))
        }

        begun != null -> {
            [
                stringResource(Res.string.common_percent, begun.percent),
                stringResource(Res.string.book_time_left, shortDuration(begun.remainingMs)),
            ].joinToString(META_SEPARATOR)
        }

        else -> {
            [stringResource(Res.string.series_not_started), shortDuration(durationMs)].joinToString(META_SEPARATOR)
        }
    }
}

@Composable
private fun PartButtons(
    state: PartSheetUiState.Ready,
    actions: PartSheetActions,
    onMark: (isFinished: Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        ListenUpButton(
            text =
                stringResource(
                    when (state.play) {
                        PartPlayOffer.Play -> Res.string.common_play
                        PartPlayOffer.Continue, PartPlayOffer.ContinueOrStartOver -> Res.string.series_continue
                        PartPlayOffer.ListenAgain -> Res.string.series_listen_again
                    },
                ),
            onClick = actions.onPlay,
            leadingIcon = ListenUpIcons.PlayArrowFilled,
        )
        if (state.play == PartPlayOffer.ContinueOrStartOver) {
            SheetTextButton(stringResource(Res.string.part_start_over), onClick = actions.onStartOver)
        }
        SheetTextButton(
            text = stringResource(Res.string.discover_activity_open, state.bookTitle),
            onClick = { actions.onOpenBook(state.bookId) },
        )
        if (state.offersMark) {
            val mark =
                stringResource(
                    if (state.isFinished) Res.string.part_mark_not_finished else Res.string.book_detail_mark_as_finished,
                )
            if (state.marking.isAvailable) {
                SheetTextButton(text = mark, onClick = { onMark(!state.isFinished) })
            } else {
                UnavailableControl(
                    name = mark,
                    availability = state.marking,
                    alignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SheetTextButton(text = mark, onClick = {}, isEnabled = false)
                }
            }
        }
    }
}

@Composable
private fun SheetTextButton(
    text: String,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
) {
    val haptics = LocalHaptics.current
    TextButton(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = isEnabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
    ) { Text(text, textAlign = TextAlign.Center) }
}

private val COVER_SIZE = 72.dp
