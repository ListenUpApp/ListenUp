package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.features.nowplaying.authorLine
import com.calypsan.listenup.client.features.nowplaying.chapterCounter
import com.calypsan.listenup.client.features.nowplaying.chapterLeftToTheMinute
import com.calypsan.listenup.client.features.nowplaying.chapterTitleLine
import com.calypsan.listenup.client.features.nowplaying.components.SkipGlyphs
import com.calypsan.listenup.client.features.nowplaying.isBusy
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.features.rest.LocalScreenRest
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PlayerBook
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.player.PlayerCard
import com.calypsan.listenup.client.presentation.player.PlayerCardAction
import com.calypsan.listenup.client.presentation.player.PlayerCards
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import com.calypsan.listenup.client.presentation.player.SleepCountdowns
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.part_back
import listenup.composeapp.generated.resources.part_left
import listenup.composeapp.generated.resources.part_end
import listenup.composeapp.generated.resources.part_back_to
import listenup.composeapp.generated.resources.part_back_to_a11y
import listenup.composeapp.generated.resources.part_back_to_chapter_a11y
import listenup.composeapp.generated.resources.player_chapter_number
import listenup.composeapp.generated.resources.player_chapters
import listenup.composeapp.generated.resources.player_extend_minutes
import listenup.composeapp.generated.resources.player_mini_keep_listening
import listenup.composeapp.generated.resources.player_mini_starting
import listenup.composeapp.generated.resources.player_next_chapter
import listenup.composeapp.generated.resources.player_pause
import listenup.composeapp.generated.resources.player_play
import listenup.composeapp.generated.resources.player_previous_chapter
import listenup.composeapp.generated.resources.player_sheet_custom_minutes
import listenup.composeapp.generated.resources.player_skip_backward
import listenup.composeapp.generated.resources.player_skip_forward
import listenup.composeapp.generated.resources.player_sleep
import listenup.composeapp.generated.resources.tv_back_to_place
import listenup.composeapp.generated.resources.tv_left_in_chapter
import listenup.composeapp.generated.resources.tv_skip_seconds
import org.jetbrains.compose.resources.stringResource

/** What the player asks for. */
internal data class TvPlayerActions(
    val playPause: () -> Unit,
    val skipBack: () -> Unit,
    val skipForward: () -> Unit,
    val seekTo: (positionMs: Long) -> Unit,
    val previousChapter: () -> Unit,
    val nextChapter: () -> Unit,
    val chapter: (index: Int) -> Unit,
    val returnToPlaceLeft: () -> Unit,
    val part: TvPartActions,
    val speed: (Float) -> Unit,
    val stepSpeed: (faster: Boolean) -> Unit,
    val sleep: SleepActions,
    val open: (PlayerOverlay) -> Unit,
    val closePanel: () -> Unit,
    val book: () -> Unit,
    val retry: () -> Unit,
    val card: (PlayerCardAction) -> Unit,
    val rate: (halfStars: Int) -> Unit,
    /** Out of the player, to where they came from. The book plays on. */
    val close: () -> Unit,
    /** Out of the player, to choose something else. */
    val home: () -> Unit,
)

/** What the player asks for while a part of a book plays, once it has ended, and once it was left. */
internal data class TvPartActions(
    val returnToIt: () -> Unit,
    val playNext: () -> Unit,
    val keepPlayingTheBook: () -> Unit,
    val listenAgain: () -> Unit,
    val markBookFinished: () -> Unit,
    val undoMarkBookFinished: () -> Unit,
)

/**
 * The player, seen from a sofa and worked in the dark.
 *
 * @param part The part of the book that plays, if it is not the book itself.
 */
@Composable
internal fun TvPlayerScreen(
    state: PlayerUiState.Loaded,
    part: PlayingPartUiState,
    progress: () -> PlayerProgress,
    placeLeftMs: Long?,
    overlay: PlayerOverlay,
    actions: TvPlayerActions,
) {
    val isPanelOpen = overlay != PlayerOverlay.None
    // Closing a panel leads back to the button that opened it.
    var opener by remember { mutableStateOf<PlayerOverlay>(PlayerOverlay.None) }
    if (isPanelOpen) SideEffect { opener = overlay }
    PlatformBackHandler(enabled = !isPanelOpen, onBack = actions.close)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(if (isPanelOpen) Modifier.clearAndSetSemantics {} else Modifier) {
            val card = PlayerCards.of(state)
            when {
                card is PlayerCard.Problem -> {
                    TvPlayerProblem(
                        state = state,
                        part = part.part,
                        progress = progress,
                        card = card,
                        actions = actions,
                        isCovered = isPanelOpen,
                    )
                }

                part.part != null && state.phase == PlayerPhase.Finished -> {
                    val ending = part.ending
                    if (ending == null) {
                        EndingOnItsWay(TvPageFrame(playing = null, isCovered = isPanelOpen, leave = actions.close))
                    } else {
                        TvPartFinished(book = state.book, ended = ending, actions = actions, isCovered = isPanelOpen)
                    }
                }

                card is PlayerCard.Finished -> {
                    TvPlayerFinished(book = state.book, card = card, actions = actions, isCovered = isPanelOpen)
                }

                state.phase == PlayerPhase.Reconnecting -> {
                    TvPlayerWaiting(
                        state = state,
                        part = part.part,
                        progress = progress,
                        actions = actions,
                        isCovered = isPanelOpen,
                    )
                }

                else -> {
                    Transport(
                        state = state,
                        part = part,
                        progress = progress,
                        placeLeftMs = placeLeftMs,
                        isPanelOpen = isPanelOpen,
                        opener = { opener },
                        actions = actions,
                    )
                }
            }
        }
        ChaptersPanel(
            isOpen = overlay == PlayerOverlay.ChapterPicker,
            state = state,
            part = part,
            progress = progress,
            onChapter = { index ->
                // The chapter plays now, so the play button is what they need next.
                opener = PlayerOverlay.None
                actions.chapter(index)
            },
            onClose = actions.closePanel,
        )
        SpeedPanel(
            isOpen = overlay == PlayerOverlay.SpeedPicker,
            state = state,
            progress = progress,
            onSpeed = actions.speed,
            onStep = actions.stepSpeed,
            onClose = actions.closePanel,
        )
        SleepPanel(
            isOpen = overlay == PlayerOverlay.SleepTimer,
            state = state,
            progress = progress,
            actions = actions.sleep,
            onClose = actions.closePanel,
        )
    }
}

private val StepsBackAfter = 10.seconds
private val ShiftsEvery = 10.seconds
private const val STEP_BACK_MS = 1_200

/** Where everything stands while the controls are away: never the same place for long. In dp. */
private val Shifts = [0 to 0, 9 to 5, 3 to 12, -7 to 8, -11 to 1, 6 to -4, 12 to 9, -4 to 11]

/** The controls step back when nobody has pressed anything for a while: what stays is what somebody may glance at. */
@Stable
private class Stage {
    var isBack by mutableStateOf(false)
    var presses by mutableIntStateOf(0)
    var shift by mutableIntStateOf(0)

    /** Whether [event] is used up by bringing the controls back. */
    fun takes(
        event: KeyEvent,
        isLastMinute: Boolean,
    ): Boolean {
        // Up and Down, and any key in the last minute, only bring the controls back.
        val onlyWakes = isBack && (event.key == Key.DirectionUp || event.key == Key.DirectionDown || isLastMinute)
        val counts = if (onlyWakes) KeyEventType.KeyUp else KeyEventType.KeyDown
        if (event.type == counts) presses++
        return onlyWakes && event.key != Key.Back
    }
}

/** What comes after a part is read in a moment, so only a wait that somebody would notice is mentioned. */
@Composable
private fun EndingOnItsWay(frame: TvPageFrame) {
    var isSlow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(NoticedAfter)
        isSlow = true
    }
    if (isSlow) TvLoadingPage(frame)
}

private val NoticedAfter = 500.milliseconds

/** Takes the controls away once nobody has pressed anything for a while, and gives them back at the next press. */
@Composable
private fun StepBack(
    stage: Stage,
    isAllowed: Boolean,
    play: FocusRequester,
) {
    LaunchedEffect(stage.presses, isAllowed) {
        stage.isBack = false
        if (!isAllowed) return@LaunchedEffect
        delay(StepsBackAfter)
        // OK pauses at once from here, whatever had the focus.
        play.requestFocus()
        stage.isBack = true
        while (true) {
            delay(ShiftsEvery)
            stage.shift++
        }
    }
}

private val SteppedBackTitle = Color(0xFFB3A6A1)
private val SteppedBackText = Color(0xFF978A85)
private val SteppedBackTrack = Color(0xFF1D1715)
private val SteppedBackLine = Color(0xFF7A4433)
private const val STEPPED_BACK_COVER = 0.45f

private const val LAST_MINUTE_MS = 60_000L

@Composable
private fun Transport(
    state: PlayerUiState.Loaded,
    part: PlayingPartUiState,
    progress: () -> PlayerProgress,
    placeLeftMs: Long?,
    isPanelOpen: Boolean,
    opener: () -> PlayerOverlay,
    actions: TvPlayerActions,
) {
    val stage = remember { Stage() }
    val play = remember { FocusRequester() }
    val keep = remember { FocusRequester() }
    val wayBack = remember { FocusRequester() }
    val openers =
        remember {
            mapOf(
                PlayerOverlay.ChapterPicker to FocusRequester(),
                PlayerOverlay.SpeedPicker to FocusRequester(),
                PlayerOverlay.SleepTimer to FocusRequester(),
            )
        }
    val scope = rememberCoroutineScope()
    val currentProgress by rememberUpdatedState(progress)
    val currentActions by rememberUpdatedState(actions)
    val held = remember { HeldSkip(scope, { currentProgress().bookPositionMs }) { currentActions.seekTo(it) } }
    val isScreenResting = LocalScreenRest.current?.isResting == true
    // Read through derived state, so that a tick changes nothing here until the last minute begins.
    val isLastMinute by remember(state.sleepTimer, state.settings.speed, state.phase) {
        derivedStateOf {
            val left = SleepCountdowns.remainingMs(state.sleepTimer, currentProgress(), state.settings.speed)
            state.phase == PlayerPhase.SleepFading || (left != null && left <= LAST_MINUTE_MS)
        }
    }

    LaunchedEffect(isPanelOpen) {
        if (!isPanelOpen) (openers[opener()].takeUnless { isLastMinute } ?: play).requestFocus()
    }
    val canStepBack = state.phase == PlayerPhase.Playing && !isPanelOpen && !isScreenResting
    StepBack(stage, isAllowed = canStepBack, play = play)
    // Somebody who reaches for the remote as the sound is about to fade wants one thing.
    LaunchedEffect(isLastMinute, isScreenResting, stage.isBack) {
        if (isLastMinute && !isScreenResting && !stage.isBack && !isPanelOpen) keep.requestFocus()
    }

    // A row that goes takes the focus with it, and a remote without a focus does nothing at all.
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(hasFocus, isPanelOpen, isScreenResting) {
        if (hasFocus || isPanelOpen || isScreenResting) return@LaunchedEffect
        // Whoever is about to take it goes first.
        withFrameNanos {}
        play.requestFocus()
    }

    // The way back to a part stands in for the one after a long skip: there is never more than one.
    val markedMs = placeLeftMs.takeIf { part.left == null }
    val hasWayBack = (part.left ?: placeLeftMs) != null
    val back by animateFloatAsState(if (stage.isBack) 1f else 0f, tween(STEP_BACK_MS))
    val [shiftX, shiftY] = if (stage.isBack) Shifts[stage.shift % Shifts.size] else 0 to 0
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(lerp(colors.surface, Color.Black, back))
                .onFocusChanged { hasFocus = it.hasFocus }
                .onPreviewKeyEvent { stage.takes(it, isLastMinute) }
                .offset(shiftX.dp, shiftY.dp)
                .padding(horizontal = TvEdge)
                .padding(top = 42.dp, bottom = 30.dp),
    ) {
        PlayerBookWords(
            state = state,
            part = part.part,
            progress = progress,
            title = lerp(colors.onSurface, SteppedBackTitle, back),
            text = lerp(colors.onSurface, SteppedBackText, back),
            coverAlpha = 1f - back * (1f - STEPPED_BACK_COVER),
        )
        Spacer(Modifier.weight(1f))
        ChapterLine(
            state = state,
            isInPart = part.part != null,
            progress = progress,
            targetMs = held.targetMs,
            placeLeftMs = markedMs,
            back = back,
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - back },
        ) {
            Spacer(Modifier.size(22.dp))
            PlayRow(
                state = state,
                part = part.part,
                progress = progress,
                held = held,
                play = play,
                // The way back is offered for a while only, so Down goes to it before anything else.
                below = if (hasWayBack && !isLastMinute) wayBack else FocusRequester.Default,
                actions = actions,
            )
            Spacer(Modifier.size(20.dp))
            if (isLastMinute) {
                LastMinuteRow(state = state, keep = keep, play = play, actions = actions)
            } else {
                ControlsRow(
                    state = state,
                    part = part,
                    progress = progress,
                    hasWayBack = hasWayBack,
                    play = play,
                    wayBack = wayBack,
                    openers = openers,
                    actions = actions,
                )
            }
        }
    }
}

/** The cover, and beside it what the book is, or the [part] of it that plays, and how much of that is left. */
@Composable
internal fun PlayerBookWords(
    state: PlayerUiState.Loaded,
    part: PlayingPart?,
    progress: () -> PlayerProgress,
    title: Color = MaterialTheme.colorScheme.onSurface,
    text: Color = MaterialTheme.colorScheme.onSurface,
    coverAlpha: Float = 1f,
) {
    val book = state.book.onTelevision(part)
    val leftMs = part?.leftMs(progress()) ?: progress().bookRemainingMs
    val leftWords = if (part == null) Res.string.book_time_left else Res.string.part_left
    val leftSpoken = stringResource(leftWords, spokenDuration(leftMs.milliseconds))
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
        TvCover(
            book = book,
            size = playerCover(),
            isFocused = false,
            modifier = Modifier.graphicsLayer { alpha = coverAlpha },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = book.name,
                style = if (book.name.length > LONG_PLAYER_TITLE) TvText.title else TvText.hero,
                color = title,
                maxLines = TITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = book.byline().orEmpty(),
                style = TvText.lead,
                color = text.copy(alpha = text.alpha * BYLINE_ALPHA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(leftWords, shortDuration(leftMs)),
                style = TvText.body,
                color = text,
                modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = leftSpoken },
            )
        }
    }
}

/** @param part The part of it that plays, or null for the book itself. */
internal fun PlayerBook.onTelevision(part: PlayingPart? = null): TvBook =
    TvBook(
        id = id,
        title = title,
        authors = authorLine,
        coverPath = coverPath,
        coverHash = coverHash,
        part = part?.name,
    )

private val PlayerCover = 200.dp
private val PlayerCoverBesideLargeText = 180.dp

/** Larger words need some of its room. */
@Composable
internal fun playerCover(): Dp = if (isLargeText()) PlayerCoverBesideLargeText else PlayerCover

/** Longer titles than this step down one size. */
internal const val LONG_PLAYER_TITLE = 42
private const val TITLE_LINES = 3
private const val BYLINE_ALPHA = 0.72f

/** The chapter, what is left of it, and a line for it. A light post marks a place that was left by a long skip. */
@Composable
private fun ChapterLine(
    state: PlayerUiState.Loaded,
    isInPart: Boolean,
    progress: () -> PlayerProgress,
    targetMs: Long?,
    placeLeftMs: Long?,
    back: Float,
) {
    val colors = MaterialTheme.colorScheme
    val chapter = state.chapter
    val text = lerp(colors.onSurface, SteppedBackText, back)
    // How many chapters the book has says nothing about how far the part goes.
    val counter =
        state.chapterCounter()?.let { ofAll ->
            val number = state.chapter.number
            if (isInPart && number != null) stringResource(Res.string.player_chapter_number, number) else ofAll
        }
    val name = state.chapterTitleLine()
    val isStarting = state.isBusy
    val words =
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(if (isStarting) stringResource(Res.string.player_mini_starting) else counter ?: name)
            }
            if (!isStarting && counter != null) {
                withStyle(SpanStyle(color = text.copy(alpha = BYLINE_ALPHA * (1f - back)))) { append("  $name") }
            }
        }

    // Where the line stands: ahead of the book while a key is held.
    fun positionInChapter(): Long = targetMs?.minus(chapter.startMs) ?: progress().chapterPositionMs

    fun fractionOf(inChapterMs: Long): Float =
        if (chapter.durationMs <= 0) 0f else (inChapterMs.toFloat() / chapter.durationMs).coerceIn(0f, 1f)

    val left = shortDuration((chapter.durationMs - positionInChapter()).coerceAtLeast(0))
    val post = placeLeftMs?.minus(chapter.startMs)?.takeIf { it in 0..chapter.durationMs }?.let(::fractionOf)
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = words,
            style = TvText.body,
            color = text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!isStarting && !chapter.isWholeBook) {
            Text(stringResource(Res.string.tv_left_in_chapter, left), style = TvText.body, color = text)
        }
    }
    TvLine(
        progress = { fractionOf(positionInChapter()) },
        height = 7.dp,
        track = lerp(colors.surfaceContainerHighest, SteppedBackTrack, back),
        fill = lerp(colors.primary, SteppedBackLine, back),
        modifier =
            Modifier.padding(top = 12.dp).drawWithContent {
                drawContent()
                if (post != null) {
                    val width = 4.dp.toPx()
                    val height = 19.dp.toPx()
                    drawRoundRect(
                        color = colors.onSurface,
                        topLeft = Offset(post * size.width - width / 2, (size.height - height) / 2),
                        size = Size(width, height),
                        cornerRadius = CornerRadius(width / 2),
                    )
                }
            },
    )
}

private val PlaySize = 76.dp
private val WingWidth = 130.dp
private val WingLightsFor = 400.milliseconds

/**
 * One round button that does what every remote does: OK pauses, Left goes back, Right goes on. The words beside it say
 * how far. A screen reader finds three buttons here.
 */
@Composable
private fun PlayRow(
    state: PlayerUiState.Loaded,
    part: PlayingPart?,
    progress: () -> PlayerProgress,
    held: HeldSkip,
    play: FocusRequester,
    below: FocusRequester,
    actions: TvPlayerActions,
) {
    val settings = state.settings
    val span = ChapterSpan(state.chapter.startMs, state.chapter.startMs + state.chapter.durationMs)
    var lit by remember { mutableIntStateOf(0) }
    LaunchedEffect(lit, held.targetMs == null) {
        if (lit != 0 && held.targetMs == null) {
            delay(WingLightsFor)
            lit = 0
        }
    }

    fun skip(direction: Int) {
        lit = direction
        if (direction < 0) actions.skipBack() else actions.skipForward()
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Wing(
            seconds = settings.skipBackSec,
            icon = SkipGlyphs.backward(settings.skipBackSec),
            spoken = stringResource(Res.string.player_skip_backward, settings.skipBackSec.toString()),
            isLit = lit < 0,
            isBack = true,
            onClick = { skip(-1) },
        )
        PlayButton(
            state = state,
            about = part?.let { aboutPart(it, state, progress) },
            onClick = actions.playPause,
            modifier =
                Modifier
                    .padding(horizontal = TvGap)
                    .focusRequester(play)
                    .focusProperties { down = below }
                    .onFocusChanged { if (!it.isFocused) held.released() }
                    .onPreviewKeyEvent { event ->
                        val direction =
                            when (event.key) {
                                Key.DirectionLeft -> -1
                                Key.DirectionRight -> 1
                                else -> 0
                            }
                        val seconds = if (direction < 0) settings.skipBackSec else settings.skipForwardSec
                        when {
                            direction == 0 -> {}

                            event.type == KeyEventType.KeyUp -> {
                                held.released()
                            }

                            held.pressed(direction * seconds * 1_000L, span) -> {
                                skip(direction)
                            }
                        }
                        val isUp = event.key == Key.DirectionUp
                        if (isUp && event.type == KeyEventType.KeyDown) actions.book()
                        direction != 0 || isUp
                    },
        )
        Wing(
            seconds = settings.skipForwardSec,
            icon = SkipGlyphs.forward(settings.skipForwardSec),
            spoken = stringResource(Res.string.player_skip_forward, settings.skipForwardSec.toString()),
            isLit = lit > 0,
            isBack = false,
            onClick = { skip(1) },
        )
    }
}

@Composable
private fun Wing(
    seconds: Int,
    icon: ImageVector,
    spoken: String,
    isLit: Boolean,
    isBack: Boolean,
    onClick: () -> Unit,
) {
    val color = if (isLit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp, if (isBack) Alignment.End else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.width(WingWidth).clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            },
    ) {
        val glyph = @Composable {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        }
        if (isBack) glyph()
        Text(stringResource(Res.string.tv_skip_seconds, seconds), style = TvText.label, color = color)
        if (!isBack) glyph()
    }
}

/** "The Ferryman's Bell, from Low Water. Chapter 11, The Far Bank, 18 minutes left in chapter." */
@Composable
private fun aboutPart(
    part: PlayingPart,
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
): String {
    // To the minute: a tick changes nothing here.
    val leftInChapter by remember(progress) { derivedStateOf { progress().chapterLeftToTheMinute } }
    val counter =
        state.chapter.number
            ?.takeIf { state.chapterCounter() != null }
            ?.let { stringResource(Res.string.player_chapter_number, it) }
    val left = stringResource(Res.string.tv_left_in_chapter, spokenDuration(leftInChapter))
    val name = "${part.name}, ${fromBook(part.name, state.book.title)}"
    return "$name. ${listOfNotNull(counter, state.chapterTitleLine(), left).joinToString()}."
}

/** @param about What a screen reader says of what plays, after what the button does. */
@Composable
private fun PlayButton(
    state: PlayerUiState.Loaded,
    about: String?,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val pauses = state.primary == PrimaryControl.Pause || state.primary == PrimaryControl.Busy
    val does = stringResource(if (pauses) Res.string.player_pause else Res.string.player_play)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .size(PlaySize)
                .focusLift(isFocused, lifted = 1.06f)
                .focusRing(isFocused, corner = PlaySize / 2)
                .background(focusContainer(isFocused), CircleShape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick),
    ) {
        Icon(
            imageVector = if (pauses) ListenUpIcons.PauseFilled else ListenUpIcons.PlayArrowFilled,
            contentDescription = if (about == null) does else "$does. $about",
            tint = focusedContent(isFocused),
            modifier = Modifier.size(44.dp),
        )
    }
}

/** Under the play button: chapters, speed and the sleep timer, and before them the way back while there is one. */
@Composable
private fun ControlsRow(
    state: PlayerUiState.Loaded,
    part: PlayingPartUiState,
    progress: () -> PlayerProgress,
    hasWayBack: Boolean,
    play: FocusRequester,
    wayBack: FocusRequester,
    openers: Map<PlayerOverlay, FocusRequester>,
    actions: TvPlayerActions,
) {
    var isOnWayBack by remember { mutableStateOf(false) }
    // The way back is only there for a while, and takes the focus with it when it goes.
    if (!hasWayBack && isOnWayBack) {
        LaunchedEffect(Unit) {
            isOnWayBack = false
            play.requestFocus()
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.focusProperties { up = play }) {
        if (hasWayBack) {
            WayBack(
                left = part.left,
                actions = actions,
                modifier = Modifier.focusRequester(wayBack).onFocusChanged { isOnWayBack = it.isFocused },
            )
        }
        if (!state.chapter.isWholeBook) {
            RoundButton(
                icon = ListenUpIcons.SkipPreviousFilled,
                spoken = stringResource(Res.string.player_previous_chapter),
                onClick = actions.previousChapter,
            )
            val endsPart = part.part?.isInLastChapter(state) == true
            val end = stringResource(Res.string.part_end)
            RoundButton(
                icon = ListenUpIcons.SkipNextFilled,
                spoken = if (endsPart) end else stringResource(Res.string.player_next_chapter),
                onClick = actions.nextChapter,
                isEnabled = endsPart || state.canSkipToNextChapter,
                words = end.takeIf { endsPart },
            )
            RemoteButton(
                text = stringResource(Res.string.player_chapters),
                onClick = { actions.open(PlayerOverlay.ChapterPicker) },
                icon = ListenUpIcons.ListFilled,
                modifier = Modifier.focusRequester(openers.getValue(PlayerOverlay.ChapterPicker)),
            )
        }
        RemoteButton(
            text = PlaybackPresets.speedLabel(state.settings.speed),
            onClick = { actions.open(PlayerOverlay.SpeedPicker) },
            icon = ListenUpIcons.SpeedFilled,
            modifier = Modifier.focusRequester(openers.getValue(PlayerOverlay.SpeedPicker)),
        )
        RemoteButton(
            text =
                if (state.sleepTimer is SleepTimerState.Active) {
                    stringResource(Res.string.player_sheet_custom_minutes, sleepMinutesLeft(state, progress()))
                } else {
                    stringResource(Res.string.player_sleep)
                },
            onClick = { actions.open(PlayerOverlay.SleepTimer) },
            icon = ListenUpIcons.BedtimeFilled,
            modifier = Modifier.focusRequester(openers.getValue(PlayerOverlay.SleepTimer)),
        )
    }
}

/** Back to the part that was [left] for another chapter, or else to where a long skip began. */
@Composable
private fun WayBack(
    left: PartLeft?,
    actions: TvPlayerActions,
    modifier: Modifier,
) {
    if (left == null) {
        RemoteButton(
            text = stringResource(Res.string.tv_back_to_place),
            onClick = actions.returnToPlaceLeft,
            icon = ListenUpIcons.Undo,
            modifier = modifier,
        )
        return
    }
    val named = stringResource(Res.string.part_back_to, left.name)
    val room = with(LocalDensity.current) { (if (isLargeText()) RoomBesideLargeText else RoomForName).toPx() }
    val fits =
        left.name.length <= LONG_NAME_ON_BUTTON &&
            rememberTextMeasurer().measure(named, TvText.label, maxLines = 1).size.width <= room
    val number = left.chapterNumber
    val spoken =
        if (number == null) {
            stringResource(Res.string.part_back_to_a11y, left.name)
        } else {
            stringResource(Res.string.part_back_to_chapter_a11y, left.name, number)
        }
    RemoteButton(
        text = if (fits) named else stringResource(Res.string.part_back),
        onClick = actions.part.returnToIt,
        icon = ListenUpIcons.Undo,
        modifier = modifier.padding(end = 8.dp).semantics { contentDescription = spoken },
    )
}

/** The way back shares its line with five more buttons, which leave its words this much of it. */
private const val LONG_NAME_ON_BUTTON = 24
private val RoomForName = 226.dp
private val RoomBesideLargeText = 182.dp

/** The sleep timer's last minute, and while the sound fades. */
@Composable
private fun LastMinuteRow(
    state: PlayerUiState.Loaded,
    keep: FocusRequester,
    play: FocusRequester,
    actions: TvPlayerActions,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.focusProperties { up = play }) {
        RemoteButton(
            text = stringResource(Res.string.player_mini_keep_listening),
            onClick = {
                actions.sleep.cancel()
                play.requestFocus()
            },
            icon = ListenUpIcons.BedtimeFilled,
            modifier = Modifier.focusRequester(keep),
        )
        if ((state.sleepTimer as? SleepTimerState.Active)?.mode is SleepTimerMode.Duration) {
            RemoteButton(
                text = stringResource(Res.string.player_extend_minutes, MORE_SLEEP_MINUTES),
                onClick = {
                    actions.sleep.extend(MORE_SLEEP_MINUTES)
                    play.requestFocus()
                },
            )
        }
    }
}

private const val MORE_SLEEP_MINUTES = 15

/** @param words Shown beside the icon while it has the focus, where the icon alone would say something else. */
@Composable
private fun RoundButton(
    icon: ImageVector,
    spoken: String,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
    words: String? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val saysMore = isFocused && words != null
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .height(46.dp)
                .widthIn(min = 46.dp)
                .focusLift(isFocused, lifted = 1.06f)
                .graphicsLayer { alpha = if (isEnabled) 1f else DISABLED_ALPHA }
                .background(focusContainer(isFocused), CircleShape)
                .clickable(
                    interactionSource = interactions,
                    indication = null,
                    enabled = isEnabled,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics { contentDescription = spoken }
                .padding(horizontal = if (saysMore) 20.dp else 0.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = focusedContent(isFocused),
            modifier = Modifier.size(24.dp),
        )
        if (words != null && isFocused) {
            Text(
                text = words,
                style = TvText.label,
                color = focusedContent(isFocused),
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

private const val DISABLED_ALPHA = 0.4f

/** The column every page of the player without its controls is laid out in. */
@Composable
internal fun PlayerPage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = TvEdge).padding(top = 42.dp, bottom = 30.dp),
        content = content,
    )
}
