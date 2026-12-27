package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import com.calypsan.listenup.client.features.nowplaying.components.currentChapterLabel
import com.calypsan.listenup.client.features.nowplaying.components.playFromChapterLabel
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_leaves_a11y
import listenup.composeapp.generated.resources.book_time_left
import org.jetbrains.compose.resources.stringResource

/** How many rows stand above the one a list opens on. */
private const val BEFORE_START = 2
private const val LEAP = 10
private val LeapsAfter = 2.seconds
private val LeapEvery = 200.milliseconds

/**
 * A list that may be hundreds long, open on [start]. Held, Up and Down go through it ten at a time.
 *
 * @param row Draws one, with any headings that stand over it. The modifier it is given holds the focus; the headings
 *   can't have it, and are scrolled into sight together with the row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LongList(
    count: Int,
    start: Int,
    row: @Composable ColumnScope.(index: Int, modifier: Modifier) -> Unit,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (start - BEFORE_START).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val leaps = remember { Leaps() }
    var focused by remember { mutableIntStateOf(start) }
    // The one that is to get the focus as soon as it is on the screen.
    var wanted by remember { mutableStateOf<Int?>(start) }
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
                                list.scrollToItem((target - BEFORE_START).coerceAtLeast(0))
                                wanted = target
                            }
                        }
                        true
                    }
                },
        ) {
            items(count) { index ->
                val requester = remember { FocusRequester() }
                if (wanted == index) {
                    LaunchedEffect(Unit) {
                        requester.requestFocus()
                        wanted = null
                    }
                }
                val whole = remember { BringIntoViewRequester() }
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(whole)) {
                    row(
                        index,
                        Modifier.focusRequester(requester).onFocusChanged { state ->
                            if (state.isFocused) {
                                focused = index
                                scope.launch { whole.bringIntoView() }
                            }
                        },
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

/**
 * One chapter.
 *
 * @param number The number it is shown with, or null for one that is its part's heading: its name stands where the
 *   numbers do, and stands out.
 * @param left What is left of the one they are in, which is said instead of how long it is.
 * @param isPlaying Whether it is being heard now.
 * @param leaves The part of the book that playing it leaves, for a screen reader to say.
 */
@Composable
internal fun ChapterRow(
    number: Int?,
    title: String,
    durationMs: Long,
    left: Duration?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    leaves: String? = null,
) {
    val plays =
        if (left != null) {
            currentChapterLabel(number, title, spokenDuration(left))
        } else {
            playFromChapterLabel(number, title, spokenDuration(durationMs.milliseconds))
        }
    val spoken = if (leaves == null) plays else stringResource(Res.string.part_leaves_a11y, plays, leaves)
    ListStop(spoken = spoken, onClick = onClick, modifier = modifier) { isFocused ->
        val content = focusedContent(isFocused)
        val isMarked = isFocused || isPlaying || left != null || number == null
        val weight = if (isMarked) FontWeight.SemiBold else FontWeight.Normal
        if (number != null) {
            Text(number.toString(), style = TvText.body.copy(fontWeight = weight), color = content)
        }
        Text(
            text = title,
            style = TvText.body.copy(fontWeight = weight),
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isPlaying) PlayingBars(color = if (isFocused) content else MaterialTheme.colorScheme.primary)
        Text(
            text =
                left?.let { stringResource(Res.string.book_time_left, shortDuration(it.inWholeMilliseconds)) }
                    ?: shortDuration(durationMs),
            style = TvText.label.copy(fontWeight = weight),
            color = if (left != null || isFocused) content else quietColor(),
        )
    }
}

/**
 * Something in a long list that can be chosen: the whole line is one button.
 *
 * @param spoken What it is called instead of the words in it.
 */
@Composable
internal fun ListStop(
    spoken: String,
    onClick: () -> Unit,
    modifier: Modifier,
    content: @Composable RowScope.(isFocused: Boolean) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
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
    ) { content(isFocused) }
}
