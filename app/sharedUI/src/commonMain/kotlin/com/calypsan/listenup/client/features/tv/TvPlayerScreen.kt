package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.features.nowplaying.authorLine
import com.calypsan.listenup.client.features.nowplaying.chapterCounter
import com.calypsan.listenup.client.features.nowplaying.chapterTitleLine
import com.calypsan.listenup.client.features.nowplaying.components.SkipGlyphs
import com.calypsan.listenup.client.features.nowplaying.isBusy
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.rest.LocalScreenRest
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.PlayerBook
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

/** The player, seen from a sofa and worked in the dark. */
@Composable
internal fun TvPlayerScreen(
    state: PlayerUiState.Loaded,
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
                    TvPlayerProblem(state = state, progress = progress, card = card, actions = actions)
                }

                card is PlayerCard.Finished -> {
                    TvPlayerFinished(state.book, card, actions)
                }

                state.phase == PlayerPhase.Reconnecting -> {
                    TvPlayerWaiting(state, progress, actions)
                }

                else -> {
                    Transport(
                        state = state,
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
            progress = progress,
            title = lerp(colors.onSurface, SteppedBackTitle, back),
            text = lerp(colors.onSurface, SteppedBackText, back),
            coverAlpha = 1f - back * (1f - STEPPED_BACK_COVER),
        )
        Spacer(Modifier.weight(1f))
        ChapterLine(
            state = state,
            progress = progress,
            targetMs = held.targetMs,
            placeLeftMs = placeLeftMs,
            back = back,
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - back },
        ) {
            Spacer(Modifier.size(22.dp))
            PlayRow(
                state = state,
                held = held,
                play = play,
                // The way back is offered for a while only, so Down goes to it before anything else.
                below = if (placeLeftMs != null && !isLastMinute) wayBack else FocusRequester.Default,
                actions = actions,
            )
            Spacer(Modifier.size(20.dp))
            if (isLastMinute) {
                LastMinuteRow(state = state, keep = keep, play = play, actions = actions)
            } else {
                ControlsRow(
                    state = state,
                    progress = progress,
                    placeLeftMs = placeLeftMs,
                    play = play,
                    wayBack = wayBack,
                    openers = openers,
                    actions = actions,
                )
            }
        }
    }
}

/** The cover, and beside it what the book is and how much of it is left. */
@Composable
internal fun PlayerBookWords(
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    title: Color = MaterialTheme.colorScheme.onSurface,
    text: Color = MaterialTheme.colorScheme.onSurface,
    coverAlpha: Float = 1f,
) {
    val book = state.book
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
        TvCover(
            book = book.onTelevision(),
            size = PlayerCover,
            isFocused = false,
            modifier = Modifier.graphicsLayer { alpha = coverAlpha },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = book.title,
                style = if (book.title.length > LONG_TITLE) TvText.title else TvText.hero,
                color = title,
                maxLines = TITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = book.authorLine,
                style = TvText.lead,
                color = text.copy(alpha = text.alpha * BYLINE_ALPHA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(Res.string.book_time_left, shortDuration(progress().bookRemainingMs)),
                style = TvText.body,
                color = text,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

internal fun PlayerBook.onTelevision(): TvBook =
    TvBook(id = id, title = title, authors = authorLine, coverPath = coverPath, coverHash = coverHash)

internal val PlayerCover = 200.dp
private const val TITLE_LINES = 3
private const val LONG_TITLE = 42
private const val BYLINE_ALPHA = 0.72f

/** The chapter, what is left of it, and a line for it. A light post marks a place that was left by a long skip. */
@Composable
private fun ChapterLine(
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    targetMs: Long?,
    placeLeftMs: Long?,
    back: Float,
) {
    val colors = MaterialTheme.colorScheme
    val chapter = state.chapter
    val text = lerp(colors.onSurface, SteppedBackText, back)
    val counter = state.chapterCounter()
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

@Composable
private fun PlayButton(
    state: PlayerUiState.Loaded,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val pauses = state.primary == PrimaryControl.Pause || state.primary == PrimaryControl.Busy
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
            contentDescription = stringResource(if (pauses) Res.string.player_pause else Res.string.player_play),
            tint = focusedContent(isFocused),
            modifier = Modifier.size(44.dp),
        )
    }
}

/** Under the play button: chapters, speed and the sleep timer, and after a long skip the way back first. */
@Composable
private fun ControlsRow(
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    placeLeftMs: Long?,
    play: FocusRequester,
    wayBack: FocusRequester,
    openers: Map<PlayerOverlay, FocusRequester>,
    actions: TvPlayerActions,
) {
    var isOnWayBack by remember { mutableStateOf(false) }
    // The way back is only there for a while, and takes the focus with it when it goes.
    if (placeLeftMs == null && isOnWayBack) {
        LaunchedEffect(Unit) {
            isOnWayBack = false
            play.requestFocus()
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.focusProperties { up = play }) {
        if (placeLeftMs != null) {
            RemoteButton(
                text = stringResource(Res.string.tv_back_to_place),
                onClick = actions.returnToPlaceLeft,
                icon = ListenUpIcons.Undo,
                modifier = Modifier.focusRequester(wayBack).onFocusChanged { isOnWayBack = it.isFocused },
            )
        }
        if (!state.chapter.isWholeBook) {
            RoundButton(
                icon = ListenUpIcons.SkipPreviousFilled,
                spoken = stringResource(Res.string.player_previous_chapter),
                onClick = actions.previousChapter,
            )
            RoundButton(
                icon = ListenUpIcons.SkipNextFilled,
                spoken = stringResource(Res.string.player_next_chapter),
                onClick = actions.nextChapter,
                isEnabled = state.canSkipToNextChapter,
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

@Composable
private fun RoundButton(
    icon: ImageVector,
    spoken: String,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .size(46.dp)
                .focusLift(isFocused, lifted = 1.06f)
                .graphicsLayer { alpha = if (isEnabled) 1f else DISABLED_ALPHA }
                .background(focusContainer(isFocused), CircleShape)
                .clickable(
                    interactionSource = interactions,
                    indication = null,
                    enabled = isEnabled,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics { contentDescription = spoken },
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = focusedContent(isFocused),
            modifier = Modifier.size(24.dp),
        )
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
