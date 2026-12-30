package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.partNote
import com.calypsan.listenup.client.features.home.finishedDaysAgo
import com.calypsan.listenup.client.features.home.finishedEyebrow
import com.calypsan.listenup.client.features.home.finishedMeta
import com.calypsan.listenup.client.features.nowplaying.PartActions
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.home_next_in_order
import listenup.composeapp.generated.resources.part_book_marked_finished_named
import listenup.composeapp.generated.resources.part_heard_every_named
import listenup.composeapp.generated.resources.part_keep_playing
import listenup.composeapp.generated.resources.part_keep_playing_named
import listenup.composeapp.generated.resources.part_last_in_order
import listenup.composeapp.generated.resources.part_mark_book_finished
import listenup.composeapp.generated.resources.part_next_a11y
import listenup.composeapp.generated.resources.part_play_next
import listenup.composeapp.generated.resources.part_timer_stopped
import listenup.composeapp.generated.resources.part_undo
import listenup.composeapp.generated.resources.player_mini_listen_again
import listenup.composeapp.generated.resources.series_x_of_y
import org.jetbrains.compose.resources.stringResource

/**
 * The end of a part of the book, in the transport's place: when it was heard, what the reading order goes on with, and
 * the rest of the book. Nothing starts by itself. Once every part has been heard it asks whether the book is finished,
 * under what comes next, and leaving that alone answers nothing.
 */
@Composable
internal fun PartEndedCard(
    ended: PartEnded,
    bookTitle: String,
    actions: PartActions,
    modifier: Modifier = Modifier,
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
) {
    FlatCard(
        container = MaterialTheme.colorScheme.surfaceContainer,
        ink = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        Text(
            text = ended.heardLine(nowMs, zone),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (ended.isTimerUp) CardText(stringResource(Res.string.part_timer_stopped))
        val next = ended.next
        if (next != null) {
            NextEntry(next)
        } else {
            ended.completedOrder?.let { CardText(stringResource(Res.string.part_last_in_order, it)) }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            if (next != null) {
                MainButton(stringResource(Res.string.part_play_next), actions.playNext)
            } else {
                MainButton(stringResource(Res.string.player_mini_listen_again), actions.listenAgain)
            }
            if (ended.book == PartEndedBook.KeepPlaying) {
                OtherButton(keepPlayingLabel(ended.part.name, bookTitle), actions.keepPlayingTheBook)
            }
        }
        WholeBookQuestion(book = ended.book, bookTitle = bookTitle, actions = actions)
    }
}

/** "Finished today · 6h 17m · 8 Dec – 14 Dec", or the length alone when it isn't known when it was heard. */
@Composable
private fun PartEnded.heardLine(
    nowMs: Long,
    zone: TimeZone,
): String {
    val heard = listened
    val meta =
        finishedMeta(
            durationMs = part.endMs - part.startMs,
            startedAtMs = heard?.startedAtMs,
            finishedAtMs = heard?.finishedAtMs ?: nowMs,
            zone = zone,
        )
    return if (heard == null) meta else "${finishedEyebrow(finishedDaysAgo(heard.finishedAtMs, nowMs, zone))} · $meta"
}

/** "Next in Ultimate Read Order", over the book or the part and its place there, heard as one sentence. */
@Composable
private fun NextEntry(next: PartEndedNext) {
    val name = next.partName ?: next.bookTitle
    val spoken = stringResource(Res.string.part_next_a11y, next.orderName, name, next.number, next.total)
    val place = stringResource(Res.string.series_x_of_y, next.number, next.total)
    NextRow(
        bookId = next.bookId,
        coverPath = next.coverPath,
        coverHash = next.coverHash,
        label = stringResource(Res.string.home_next_in_order, next.orderName),
        bookTitle = next.bookTitle,
        title = name,
        place = listOfNotNull(next.partName?.let { fromBook(it, next.bookTitle) }, place).joinToString(" · "),
        titleLines = Int.MAX_VALUE,
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
    )
}

/** "Keep playing Winter Tales"; "the book" for a part that has its name, or it would read as playing the part again. */
@Composable
private fun keepPlayingLabel(
    partName: String,
    bookTitle: String,
): String =
    if (partNote(partName, bookTitle) == EntryNote.PartOfTheBook) {
        stringResource(Res.string.part_keep_playing)
    } else {
        stringResource(Res.string.part_keep_playing_named, bookTitle)
    }

/** Whether the whole book is finished, and once that is answered, the way to take it back. */
@Composable
private fun WholeBookQuestion(
    book: PartEndedBook,
    bookTitle: String,
    actions: PartActions,
) {
    when (book) {
        PartEndedBook.MarkFinished -> {
            CardText(stringResource(Res.string.part_heard_every_named, bookTitle))
            OtherButton(stringResource(Res.string.part_mark_book_finished), actions.markBookFinished)
        }

        PartEndedBook.MarkedFinished -> {
            CardText(
                stringResource(Res.string.part_book_marked_finished_named, bookTitle),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            OtherButton(stringResource(Res.string.part_undo), actions.undoMarkBookFinished)
        }

        PartEndedBook.KeepPlaying, PartEndedBook.Over -> {}
    }
}

@Composable
private fun CardText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MainButton(
    label: String,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Button(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.heightIn(min = MinTouchTarget),
    ) { Text(label, textAlign = TextAlign.Center) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OtherButton(
    label: String,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    FilledTonalButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.heightIn(min = MinTouchTarget),
    ) { Text(label, textAlign = TextAlign.Center) }
}
