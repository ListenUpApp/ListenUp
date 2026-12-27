package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.features.nowplaying.chapterLeftToTheMinute
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.SleepCountdowns
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_time_left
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
import com.calypsan.listenup.client.features.nowplaying.components.currentChapterLabel
import com.calypsan.listenup.client.features.nowplaying.components.playFromChapterLabel
import androidx.compose.foundation.layout.width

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
    if (offersEnd) {
        val left = progress().chapterRemainingMs / state.settings.speed.coerceAtLeast(MIN_SPEED)
        PadKey(
            text = stringResource(Res.string.tv_sleep_end_of_chapter, minutesLeftInChapter(left.toLong())),
            onClick = { onChoose(SleepTimerMode.EndOfChapter) },
            modifier = Modifier.fillMaxWidth().focusRequester(first),
        )
    }
    SleepTimerChoices.DURATION_MINUTES.chunked(SLEEP_COLUMNS).forEachIndexed { rowIndex, row ->
        Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
            row.forEachIndexed { index, minutes ->
                val isFirst = !offersEnd && rowIndex == 0 && index == 0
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

/** How many chapters stand above the one being played when the list opens. */
private const val BEFORE_CURRENT = 2
private const val LEAP = 10
private val LeapsAfter = 2.seconds
private val LeapEvery = 200.milliseconds

/** Every chapter, open on the one being played. Choosing one plays it and closes. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChaptersPanel(
    isOpen: Boolean,
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    onChapter: (index: Int) -> Unit,
    onClose: () -> Unit,
) {
    val count = state.chapters.size
    TvPanel(
        isOpen = isOpen,
        title = stringResource(Res.string.player_chapters),
        onClose = onClose,
        // Left out in a chapter without a number, as the player leaves out "Chapter 3 of 11".
        under =
            state.chapter.number?.let { number ->
                { stringResource(Res.string.tv_place_of_all, number, state.chapter.total) }
            },
    ) {
        val current = remember { state.chapter.index }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - BEFORE_CURRENT).coerceAtLeast(0))
        val scope = rememberCoroutineScope()
        val leaps = remember { Leaps() }
        var focused by remember { mutableIntStateOf(current) }
        // The chapter that is to get the focus as soon as it is on the screen.
        var wanted by remember { mutableStateOf<Int?>(current) }
        val margin = with(LocalDensity.current) { RowHeight.toPx() }
        CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }) {
            LazyColumn(
                state = list,
                modifier =
                    Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                        val by = leaps.leap(event.key, isDown = event.type == KeyEventType.KeyDown)
                        if (by == null) {
                            false
                        } else {
                            val target = (focused + by).coerceIn(0, count - 1)
                            if (by != 0 && target != focused) {
                                scope.launch {
                                    list.scrollToItem((target - BEFORE_CURRENT).coerceAtLeast(0))
                                    wanted = target
                                }
                            }
                            true
                        }
                    },
            ) {
                itemsIndexed(state.chapters, key = { _, chapter -> chapter.index }) { index, chapter ->
                    val requester = remember { FocusRequester() }
                    if (wanted == index) {
                        LaunchedEffect(Unit) {
                            requester.requestFocus()
                            wanted = null
                        }
                    }
                    ChapterRow(
                        chapter = chapter,
                        progress = progress,
                        onClick = {
                            onChapter(index)
                            onClose()
                        },
                        modifier =
                            Modifier
                                .focusRequester(requester)
                                .onFocusChanged { if (it.isFocused) focused = index },
                    )
                }
            }
        }
    }
}

/** Up or Down held in a long list: after two seconds it goes by ten. */
private class Leaps(
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private var since: TimeMark? = null
    private var last: TimeMark? = null

    /** How far to go now, 0 to stay between two leaps, or null when the list moves by itself. */
    fun leap(
        key: Key,
        isDown: Boolean,
    ): Int? {
        val by =
            when (key) {
                Key.DirectionDown -> LEAP
                Key.DirectionUp -> -LEAP
                else -> return null
            }
        if (!isDown) {
            since = null
            return null
        }
        val start = since ?: clock.markNow().also { since = it }
        if (start.elapsedNow() < LeapsAfter) return null
        if (last?.let { it.elapsedNow() < LeapEvery } == true) return 0
        last = clock.markNow()
        return by
    }
}

private val RowHeight = 48.dp

private val EmptyNumberWidth = 16.dp

@Composable
private fun ChapterRow(
    chapter: PlayerChapterRow,
    progress: () -> PlayerProgress,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    val weight = if (isFocused || chapter.isCurrent) FontWeight.SemiBold else FontWeight.Normal
    val left = if (chapter.isCurrent) progress().chapterLeftToTheMinute else null
    val spoken =
        if (left != null) {
            currentChapterLabel(chapter.number, chapter.title, spokenDuration(left))
        } else {
            playFromChapterLabel(chapter.number, chapter.title, spokenDuration(chapter.durationMs.milliseconds))
        }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .background(
                    focusContainer(isFocused, resting = MaterialTheme.colorScheme.surfaceContainer),
                    RoundedCornerShape(16.dp),
                ).clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = spoken }
                .heightIn(min = RowHeight)
                .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = chapter.number?.toString().orEmpty(),
            style = TvText.body.copy(fontWeight = weight),
            color = content,
            // The place stays when there is no number, so the name does not stand where the numbers do.
            modifier = if (chapter.number == null) Modifier.width(EmptyNumberWidth) else Modifier,
        )
        Text(
            text = chapter.title,
            style = TvText.body.copy(fontWeight = weight),
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (left != null) PlayingBars(color = if (isFocused) content else MaterialTheme.colorScheme.primary)
        Text(
            text =
                left?.let { stringResource(Res.string.book_time_left, shortDuration(it.inWholeMilliseconds)) }
                    ?: shortDuration(chapter.durationMs),
            style = TvText.label.copy(fontWeight = weight),
            color = if (left != null || isFocused) content else quietColor(),
        )
    }
}
