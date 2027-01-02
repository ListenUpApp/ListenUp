package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.features.nowplaying.PartInList
import com.calypsan.listenup.client.features.nowplaying.chapterLeftToTheMinute
import com.calypsan.listenup.client.features.nowplaying.placeOf
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.player.SleepCountdowns
import kotlin.math.abs
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_after
import listenup.composeapp.generated.resources.part_before
import listenup.composeapp.generated.resources.part_chapter_a11y
import listenup.composeapp.generated.resources.part_chapters_a11y
import listenup.composeapp.generated.resources.part_leaves
import listenup.composeapp.generated.resources.part_leaves_for_good
import listenup.composeapp.generated.resources.part_leaves_long
import listenup.composeapp.generated.resources.part_leaves_long_for_good
import listenup.composeapp.generated.resources.player_cancel_timer
import listenup.composeapp.generated.resources.player_chapters
import listenup.composeapp.generated.resources.player_extend_minutes
import listenup.composeapp.generated.resources.player_sheet_custom_minutes
import listenup.composeapp.generated.resources.player_sheet_left_at_speed
import listenup.composeapp.generated.resources.player_sheet_this_book_only
import listenup.composeapp.generated.resources.player_sleep_timer
import listenup.composeapp.generated.resources.player_speed
import listenup.composeapp.generated.resources.player_spoken_hours
import listenup.composeapp.generated.resources.player_spoken_hours_one
import listenup.composeapp.generated.resources.tv_faster
import listenup.composeapp.generated.resources.tv_place_of_all
import listenup.composeapp.generated.resources.tv_sleep_end_of_chapter
import listenup.composeapp.generated.resources.tv_sleep_fades
import listenup.composeapp.generated.resources.tv_sleep_pauses_in
import listenup.composeapp.generated.resources.tv_slower
import org.jetbrains.compose.resources.stringResource

private const val PAD_COLUMNS = 3
private const val SLEEP_COLUMNS = 2
private const val MINUTES_PER_HOUR = 60
private const val MINUTE_MS = 60_000L

/** Whole minutes, never fewer than there are: "1 min" until the very end. */
private fun minutesLeft(ms: Long): Int = ((ms + MINUTE_MS - 1) / MINUTE_MS).coerceAtLeast(1).toInt()

/** Until the chapter ends, rounded down like the time left in it that the player shows. */
private fun minutesLeftInChapter(ms: Long): Int = (ms / MINUTE_MS).coerceAtLeast(1).toInt()

/** The speeds as a pad. A choice is heard at once and the pad stays, so the next one is a press away. */
@Composable
internal fun SpeedPanel(
    isOpen: Boolean,
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    onSpeed: (Float) -> Unit,
    onStep: (faster: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val speed = state.settings.speed
    TvPanel(
        isOpen = isOpen,
        title = stringResource(Res.string.player_speed),
        onClose = onClose,
        under = {
            stringResource(
                Res.string.player_sheet_left_at_speed,
                shortDuration(progress().bookRemainingAtSpeedMs(speed)),
            )
        },
        note = stringResource(Res.string.player_sheet_this_book_only),
    ) {
        val start = remember { PlaybackPresets.SPEEDS.minBy { abs(it - speed) } }
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocus() }
        for (row in PlaybackPresets.SPEEDS.chunked(PAD_COLUMNS)) {
            Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
                for (choice in row) {
                    PadKey(
                        text = PlaybackPresets.speedLabel(choice),
                        onClick = { onSpeed(choice) },
                        isChosen = PlaybackPresets.speedLabel(choice) == PlaybackPresets.speedLabel(speed),
                        modifier =
                            Modifier
                                .weight(1f)
                                .then(if (choice == start) Modifier.focusRequester(first) else Modifier),
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
            PadKey(stringResource(Res.string.tv_slower), onClick = { onStep(false) }, modifier = Modifier.weight(1f))
            PadKey(stringResource(Res.string.tv_faster), onClick = { onStep(true) }, modifier = Modifier.weight(1f))
        }
    }
}

/** The sleep timer as a pad: choosing one starts it and closes; while it runs, more time or no timer. */
@Composable
internal fun SleepPanel(
    isOpen: Boolean,
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    actions: SleepActions,
    onClose: () -> Unit,
) {
    val timer = state.sleepTimer as? SleepTimerState.Active
    TvPanel(
        isOpen = isOpen,
        title = stringResource(Res.string.player_sleep_timer),
        onClose = onClose,
        under =
            timer?.let {
                { stringResource(Res.string.tv_sleep_pauses_in, sleepMinutesLeft(state, progress())) }
            },
        note = stringResource(Res.string.tv_sleep_fades),
    ) {
        val first = remember { FocusRequester() }
        LaunchedEffect(timer == null) { first.requestFocus() }
        if (timer == null) {
            SleepChoices(state, progress, first) { mode ->
                actions.set(mode)
                onClose()
            }
        } else {
            val canExtend = timer.mode is SleepTimerMode.Duration
            if (canExtend) {
                Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
                    SleepTimerChoices.EXTEND_MINUTES.forEachIndexed { index, minutes ->
                        PadKey(
                            text = stringResource(Res.string.player_extend_minutes, minutes),
                            onClick = { actions.extend(minutes) },
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                        )
                    }
                }
            }
            PadKey(
                text = stringResource(Res.string.player_cancel_timer),
                onClick = {
                    actions.cancel()
                    onClose()
                },
                modifier = Modifier.fillMaxWidth().then(if (canExtend) Modifier else Modifier.focusRequester(first)),
            )
        }
    }
}

/** What can be done with a sleep timer. */
internal data class SleepActions(
    val set: (SleepTimerMode) -> Unit,
    val extend: (minutes: Int) -> Unit,
    val cancel: () -> Unit,
)

/** Until the timer pauses the book, by the clock. */
internal fun sleepMinutesLeft(
    state: PlayerUiState.Loaded,
    progress: PlayerProgress,
): Int {
    val left = SleepCountdowns.remainingMs(state.sleepTimer, progress, state.settings.speed) ?: 0
    val isEndOfChapter = (state.sleepTimer as? SleepTimerState.Active)?.mode == SleepTimerMode.EndOfChapter
    return if (isEndOfChapter) minutesLeftInChapter(left) else minutesLeft(left)
}

@Composable
private fun SleepChoices(
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    first: FocusRequester,
    onChoose: (SleepTimerMode) -> Unit,
) {
    val offersEnd = SleepTimerChoices.offersEndOfChapter(state.chapter.isWholeBook)
    // Their usual length, set in the settings, is where the choice starts.
    val usual = state.settings.defaultSleepMinutes?.takeIf { it in SleepTimerChoices.DURATION_MINUTES }
    val startsAtEnd = offersEnd && usual == null
    val startMinutes = usual ?: SleepTimerChoices.DURATION_MINUTES.first()
    if (offersEnd) {
        val left = progress().chapterRemainingMs / state.settings.speed.coerceAtLeast(MIN_SPEED)
        PadKey(
            text = stringResource(Res.string.tv_sleep_end_of_chapter, minutesLeftInChapter(left.toLong())),
            onClick = { onChoose(SleepTimerMode.EndOfChapter) },
            modifier = Modifier.fillMaxWidth().then(if (startsAtEnd) Modifier.focusRequester(first) else Modifier),
        )
    }
    SleepTimerChoices.DURATION_MINUTES.chunked(SLEEP_COLUMNS).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
            for (minutes in row) {
                val isFirst = !startsAtEnd && minutes == startMinutes
                PadKey(
                    text = sleepLabel(minutes),
                    onClick = { onChoose(SleepTimerMode.Duration(minutes)) },
                    modifier = Modifier.weight(1f).then(if (isFirst) Modifier.focusRequester(first) else Modifier),
                )
            }
        }
    }
}

private const val MIN_SPEED = 0.1f

@Composable
private fun sleepLabel(minutes: Int): String =
    when {
        minutes < MINUTES_PER_HOUR -> stringResource(Res.string.player_sheet_custom_minutes, minutes)
        minutes == MINUTES_PER_HOUR -> stringResource(Res.string.player_spoken_hours_one)
        else -> stringResource(Res.string.player_spoken_hours, minutes / MINUTES_PER_HOUR)
    }

/**
 * Every chapter, open on the one being played, or where the book or its part has ended. Choosing one plays it and closes.
 */
@Composable
internal fun ChaptersPanel(
    isOpen: Boolean,
    state: PlayerUiState.Loaded,
    part: PlayingPartUiState,
    progress: () -> PlayerProgress,
    onChapter: (index: Int) -> Unit,
    onClose: () -> Unit,
) {
    val list = state.chapters.placeOf(part.part)
    val isOmnibus = remember(state.chapters) { state.chapters.any { it.book != null } }
    var isOutside by remember(isOpen, list) { mutableStateOf(false) }
    TvPanel(
        isOpen = isOpen,
        title = stringResource(Res.string.player_chapters),
        onClose = onClose,
        place = state.chapters.headingsAround(state.chapter.index),
        // Left out in a chapter without a number, as the player leaves out "Chapter 3 of 11".
        under =
            state.chapter.number?.let { number ->
                { stringResource(Res.string.tv_place_of_all, number, state.chapter.total) }
            },
        note = list?.takeIf { isOutside }?.run { whatLeavingDoes(this.part, part.canComeBack) },
    ) {
        LongList(count = state.chapters.size, start = state.chapter.index) { index, modifier ->
            val chapter = state.chapters[index]
            val leaves = list?.takeUnless { it.holds(index) }?.run { this.part.name }
            val isPlaying = chapter.isCurrent && state.phase != PlayerPhase.Finished
            val left = if (isPlaying) progress().chapterLeftToTheMinute else null
            val play = {
                onChapter(index)
                onClose()
            }
            val rowModifier = modifier.onFocusChanged { if (it.isFocused) isOutside = leaves != null }
            BesidePart(list, index, state.chapters) {
                ChapterHeadings(chapter.headingsOver(), isOmnibus = isOmnibus, isFirst = index == 0)
                val opens = chapter.part
                if (opens?.mergedTrack != null) {
                    PartRow(
                        part = opens,
                        isOmnibus = isOmnibus,
                        onClick = play,
                        modifier = rowModifier,
                        isFirst = index == 0 && chapter.book == null,
                        left = left,
                        leaves = leaves,
                    )
                } else {
                    ChapterRow(
                        number = chapter.number,
                        title = chapter.title,
                        durationMs = chapter.durationMs,
                        left = left,
                        isPlaying = isPlaying,
                        onClick = play,
                        modifier = rowModifier,
                        leaves = leaves,
                    )
                }
            }
        }
    }
}

/** A chapter's row, and over it the heading that begins there. A line runs down beside those of the part. */
@Composable
private fun BesidePart(
    list: PartInList?,
    index: Int,
    chapters: List<PlayerChapterRow>,
    row: @Composable () -> Unit,
) {
    if (list == null) return row()
    val line = MaterialTheme.colorScheme.primary
    Column(if (list.holds(index)) Modifier.besideLine(line) else Modifier) {
        val chapter = chapters[index]
        val opens = listOfNotNull(chapter.book?.title, chapter.part?.title)
        when (index) {
            // The book's own marker may already say it.
            list.first -> if (list.part.name !in opens) PartHeading(list, chapters)

            0 -> if (opens.isEmpty()) QuietHeading(stringResource(Res.string.part_before))

            list.last + 1 -> if (opens.isEmpty()) QuietHeading(stringResource(Res.string.part_after))
        }
        row()
    }
}

/** What stands over this chapter's row. A part whose own track this is stands in the row instead. */
private fun PlayerChapterRow.headingsOver(): List<ChapterOutlineRow> =
    listOfNotNull(book, part?.takeIf { it.mergedTrack == null })

/** The names of the book and the part that the chapter at [index] is in, as far as the audiobook has them. */
internal fun List<PlayerChapterRow>.headingsAround(index: Int): List<String> {
    val before = take(index + 1)
    val book = before.indexOfLast { it.book != null }
    val part = before.indexOfLast { it.part != null }.takeIf { it >= book } ?: -1
    return listOfNotNull(before.getOrNull(book)?.book?.title, before.getOrNull(part)?.part?.title)
}

private const val HEADING_LINES = 3

@Composable
private fun PartHeading(
    list: PartInList,
    chapters: List<PlayerChapterRow>,
) {
    val name = list.part.name
    val numbers = chapters.subList(list.first, list.last + 1).mapNotNull { it.number }
    val spoken =
        when (numbers.size) {
            0 -> name
            1 -> stringResource(Res.string.part_chapter_a11y, name, numbers.first())
            else -> stringResource(Res.string.part_chapters_a11y, name, numbers.first(), numbers.last())
        }
    Text(
        text = name,
        style = TvText.label,
        maxLines = HEADING_LINES,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .clearAndSetSemantics {
                    heading()
                    contentDescription = spoken
                }.padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun QuietHeading(text: String) {
    Text(
        text = text,
        style = TvText.label,
        color = quietColor(),
        modifier = Modifier.semantics { heading() }.padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

/** Said before a chapter outside [part] is picked: that plays the book, and the player keeps a way back if it can. */
@Composable
private fun whatLeavingDoes(
    part: PlayingPart,
    canComeBack: Boolean,
): String {
    val isLong = part.name.length > LONG_PART_NAME
    return when {
        isLong && canComeBack -> stringResource(Res.string.part_leaves_long)
        isLong -> stringResource(Res.string.part_leaves_long_for_good)
        canComeBack -> stringResource(Res.string.part_leaves, part.name)
        else -> stringResource(Res.string.part_leaves_for_good, part.name)
    }
}
