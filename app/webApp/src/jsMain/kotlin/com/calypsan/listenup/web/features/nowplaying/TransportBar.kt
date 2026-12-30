package com.calypsan.listenup.web.features.nowplaying

import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.web.design.PanelPlacement
import com.calypsan.listenup.web.design.panelPlacementFor
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.playback.PlaybackPresets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerCards
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.SleepCountdowns
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import com.calypsan.listenup.client.presentation.player.MiniPlayerLine
import com.calypsan.listenup.client.presentation.player.MiniPlayerLines
import com.calypsan.listenup.client.presentation.player.PlayerBook
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LocalCompositionProbe
import com.calypsan.listenup.web.design.coverUrl
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.isPlainPrimaryClick
import com.calypsan.listenup.web.design.publishHeightAs
import kotlin.time.Duration.Companion.milliseconds
import org.w3c.dom.HTMLElement
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.disabled
import org.jetbrains.compose.web.css.percent
import org.jetbrains.compose.web.css.width
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.js.Date
import kotlin.math.roundToInt

/**
 * The bar under the shell: what is loaded, where it is, and the controls that change either.
 *
 * Presentational: every value comes from [state] and [progress], and every gesture leaves through a
 * callback, so a spec can drive any moment of a listening session without a player behind it. The session
 * that supplies those callbacks ([PlaybackSession]) is what reaches the real player. Only a loaded book has
 * a bar: an empty transport bar is chrome that lies about there being something to play, so the host draws
 * nothing for [PlayerUiState.NothingLoaded].
 *
 * The bar shows from the moment a book is asked for: while it prepares it already names the new book, with
 * a spinner on the main button. The main button is whatever [PlayerUiState.Loaded.primary] says
 * (Play, Pause, Retry, Listen again, …), and it acts through [onPrimary], so the bar never decides on its
 * own what a press means.
 *
 * The play control is a `<button>` with an `aria-label` rather than an icon alone: the icon is
 * `aria-hidden` by construction (see [Icon]), so without the label the single most important
 * control on the page announces itself as nothing at all.
 *
 * The scrubber holds its own drag position. Two problems, one fix: a fully controlled range
 * re-renders from the *player's* position on every tick, so mid-drag the thumb snaps back under
 * the finger to wherever the element had actually got to — and committing on `input` would issue
 * a seek per pointer sample, which on the HLS path means
 * [com.calypsan.listenup.web.playback.HtmlAudioPlayer] re-running `attach` per sample, destroying
 * and rebuilding an hls.js instance and re-fetching its playlists tens of times a second.
 * Committing once, on release, fixes both. On the bar and the phone Now Playing page it spans the chapter.
 */
@Composable
fun TransportBar(
    state: PlayerUiState.Loaded,
    progress: PlayerProgress,
    playingPart: PlayingPartUiState = PlayingPartUiState.WholeBook,
    onPrimary: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onResetSpeed: () -> Unit,
    onStepSpeed: (Boolean) -> Unit,
    onSeekToChapter: (Int) -> Unit,
    onSetSleepTimer: (SleepTimerMode) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onExtendSleepTimer: (Int) -> Unit,
    boostUnavailable: Boolean = false,
    onSetBoost: (Float) -> Unit,
    onResetBoost: () -> Unit,
    isNowPlayingOpen: Boolean = false,
    onOpenNowPlaying: (opener: HTMLElement?) -> Unit,
    onCloseNowPlaying: () -> Unit,
    onFocusChapters: (() -> Unit)? = null,
) {
    LocalCompositionProbe.current(TRANSPORT_BAR_PROBE)
    // Where each panel is open, or null: the bar's controls hang popovers from themselves, or open sheets where
    // the window is narrower than PANEL_POPOVER_MIN_WIDTH_PX (panelPlacementFor).
    val panels = remember { BarPanels() }
    var boostOpen by remember { mutableStateOf(false) }
    val bookSwitch = remember { BookSwitch() }
    val settings = state.settings
    val shown = playingPart.inBook(state)
    val part = shown.part
    val hasChapters = state.chapters.isNotEmpty()
    val sleepCountdownMs = SleepCountdowns.remainingMs(state.sleepTimer, progress, settings.speed)
    BarChapterPicker(state, shown, progress, panels, onSeekToChapter)
    SleepTimerPicker(
        open = panels.sleep != null,
        state = state.sleepTimer,
        chapter = state.chapter,
        chapterRemainingMs = progress.chapterRemainingMs,
        countdownMs = sleepCountdownMs,
        meterFraction = SleepCountdowns.meterFraction(state.sleepTimer, progress),
        nowMs = Date.now().toLong(),
        onSet = { mode ->
            onSetSleepTimer(mode)
            panels.sleep = null
        },
        onCancel = onCancelSleepTimer,
        onExtend = onExtendSleepTimer,
        onKeepListening = onCancelSleepTimer,
        defaultMinutes = settings.defaultSleepMinutes,
        bedtimeStartMinute = settings.bedtimeStartMinute,
        placement = panels.sleep ?: PanelPlacement.Sheet,
        onDismiss = { panels.sleep = null },
    )
    SpeedPicker(
        open = panels.speed != null,
        speed = settings.speed,
        defaultSpeed = settings.defaultSpeed,
        leftAtSpeedMs = progress.leftAtSpeedMs(settings.speed, part),
        onSet = onSetSpeed,
        onStep = onStepSpeed,
        onReset = onResetSpeed,
        placement = panels.speed ?: PanelPlacement.Sheet,
        onDismiss = { panels.speed = null },
    )
    BoostPicker(
        open = boostOpen,
        boostDb = settings.boostDb,
        defaultBoostDb = settings.defaultBoostDb,
        unavailable = boostUnavailable,
        onSet = onSetBoost,
        onReset = onResetBoost,
        placement = PanelPlacement.Sheet,
        onDismiss = { boostOpen = false },
    )
    ShortcutsSheet(
        open = panels.shortcuts != null,
        placement = panels.shortcuts ?: PanelPlacement.Sheet,
        onDismiss = { panels.shortcuts = null },
    )

    val line = MiniPlayerLines.of(state)
    val tinted = line is MiniPlayerLine.Problem && line.isTinted
    Div(attrs = {
        classes("tport")
        publishHeightAs("--player-h")
        if (tinted) classes("problem")
        // The book the bar shows: what its arrival motion is keyed on (see [BookSwitch]).
        attr("data-book", state.book.id)
        attr(ATTR_ROLE, "region")
        attr(ATTR_ARIA_LABEL, "Player")
    }) {
        BarBook(
            book = state.book,
            title = part?.name ?: state.book.title,
            line = line,
            progress = progress,
            sleepRemainingMs = sleepCountdownMs,
            bookSwitch = bookSwitch,
            onOpen = onOpenNowPlaying,
        )

        BarTransport(
            state = state,
            line = line,
            progress = progress,
            onPrimary = onPrimary,
            onSeek = onSeek,
            onSkipBack = onSkipBack,
            onSkipForward = onSkipForward,
            onKeepListening = onCancelSleepTimer,
        )

        Div(attrs = { classes("tport-settings") }) {
            SessionControls(
                speed = settings.speed,
                hasChapters = hasChapters,
                sleepTimer = state.sleepTimer,
                sleepCountdownMs = sleepCountdownMs,
                panels = panels,
                onOpenSpeed = { opener -> panels.speed = panels.speed.toggledFrom(opener) },
                // On the page, wider than a phone, the list is already there: Chapters takes focus to it.
                onOpenChapters = { opener ->
                    if (isNowPlayingOpen && onFocusChapters != null) {
                        onFocusChapters()
                    } else {
                        panels.chapters = panels.chapters.toggledFrom(opener)
                    }
                },
                onOpenSleep = { opener -> panels.sleep = panels.sleep.toggledFrom(opener) },
            )
            ShortcutsButton(panels)
        }

        ExpandButton(isNowPlayingOpen, onOpenNowPlaying, onCloseNowPlaying)
    }

    // In the same apply that swaps the book in, so its first painted frame is already the motion's first.
    DisposableEffect(state.book.id) {
        bookSwitch.show(state.book.id)
        onDispose { }
    }
}

/** The chapters of the book, or of the part that plays ([playingPart]), from the bar's Chapters. */
@Composable
private fun BarChapterPicker(
    state: PlayerUiState.Loaded,
    playingPart: PlayingPartUiState,
    progress: PlayerProgress,
    panels: BarPanels,
    onSeekToChapter: (Int) -> Unit,
) {
    ChapterPicker(
        open = panels.chapters != null,
        chapters = state.chapters,
        chapterRemainingMs = progress.chapterRemainingMs,
        bookDurationMs = state.book.durationMs,
        playingPart = playingPart,
        isOver = state.phase == PlayerPhase.Finished,
        onPick = { index ->
            onSeekToChapter(index)
            panels.chapters = null
        },
        placement = panels.chapters ?: PanelPlacement.Sheet,
        onDismiss = { panels.chapters = null },
    )
}

/** What [TransportBar] reports to [LocalCompositionProbe] each time it runs: a drag must not run it (the morph). */
internal const val TRANSPORT_BAR_PROBE = "transport-bar"

/**
 * The keyboard shortcuts (`?`): the one insertion in the bar's pinned order, between Chapters and Open. In the
 * settings group, so it steps aside with them below 760px, where the web phone has none.
 */
@Composable
private fun ShortcutsButton(panels: BarPanels) {
    Button(attrs = {
        classes("tport-keys")
        attr(ATTR_TYPE, VALUE_BUTTON)
        attr(ATTR_ARIA_LABEL, NowPlayingWords.KEYBOARD_SHORTCUTS)
        attr(ATTR_TITLE, NowPlayingWords.withKey(NowPlayingWords.KEYBOARD_SHORTCUTS, "?"))
        attr(ATTR_KEYSHORTCUTS, PlayerKeyAria.SHORTCUTS)
        attr(DATA_PLAYER_KEY, PlayerKeyAria.SHORTCUTS)
        attr(ATTR_EXPANDED, (panels.shortcuts != null).toString())
        onClick { event -> panels.shortcuts = panels.shortcuts.toggledFrom(event.currentTarget as? HTMLElement) }
    }) { Icon(WebIcon.Keyboard, size = CHAPTER_ICON_SIZE) }
}

/** Open ↔ Close: on the page it is the way back, and says so; P opens it, and P or Esc closes it. */
@Composable
private fun ExpandButton(
    isNowPlayingOpen: Boolean,
    onOpenNowPlaying: (opener: HTMLElement?) -> Unit,
    onCloseNowPlaying: () -> Unit,
) {
    val label = if (isNowPlayingOpen) "Close Now Playing" else "Open Now Playing"
    Button(attrs = {
        classes("tport-expand")
        attr(ATTR_TYPE, VALUE_BUTTON)
        attr(ATTR_ARIA_LABEL, label)
        attr(ATTR_TITLE, NowPlayingWords.withKey(label, if (isNowPlayingOpen) "P, Esc" else "P"))
        attr(ATTR_KEYSHORTCUTS, if (isNowPlayingOpen) PlayerKeyAria.CLOSE_PLAYER else PlayerKeyAria.OPEN_PLAYER)
        attr("aria-expanded", isNowPlayingOpen.toString())
        onClick { event ->
            if (isNowPlayingOpen) onCloseNowPlaying() else onOpenNowPlaying(event.currentTarget as? HTMLElement)
        }
    }) { Icon(if (isNowPlayingOpen) WebIcon.ChevronDown else WebIcon.ChevronUp, size = EXPAND_ICON_SIZE) }
}

/** Where each of the bar's panels is open, or null when it is closed. */
private class BarPanels {
    var speed by mutableStateOf<PanelPlacement?>(null)
    var sleep by mutableStateOf<PanelPlacement?>(null)
    var chapters by mutableStateOf<PanelPlacement?>(null)
    var shortcuts by mutableStateOf<PanelPlacement?>(null)
}

/** A control's press: closes its panel when open (the opener toggles it), else opens it where [opener] sits. */
private fun PanelPlacement?.toggledFrom(opener: HTMLElement?): PanelPlacement? =
    if (this == null) panelPlacementFor(opener) else null

/**
 * The bar's book: the phone's chapter line, the polite Reconnecting announcement, and the body — cover, title and
 * line — which is one link to Now Playing, `/playing` (M1): a plain click opens it in-app, a modified one in a new tab.
 */
@Composable
private fun BarBook(
    book: PlayerBook,
    /** What plays: the book, or the part of it that a reading order plays. */
    title: String,
    line: MiniPlayerLine,
    progress: PlayerProgress,
    sleepRemainingMs: Long?,
    bookSwitch: BookSwitch,
    onOpen: (HTMLElement?) -> Unit,
) {
    val authorLine = book.authors.joinToString(", ") { it.name }
    // Phone only (CSS): the chapter line along the bar's top edge. Passive; the body's line says the time.
    Div(attrs = {
        classes("tport-line")
        attr(ATTR_ARIA_HIDDEN, VALUE_TRUE)
    }) {
        Div(attrs = {
            classes("tport-line-fill")
            style { width((progress.chapterFraction * PERCENT).percent) }
        })
    }

    // Polite, and empty except while reconnecting: inserting the word is what a screen reader announces, once.
    Span(attrs = {
        classes("sr-only")
        attr(ATTR_ROLE, "status")
    }) { if (line == MiniPlayerLine.Reconnecting) Text("Reconnecting…") }

    // Named for the book and where it is in it.
    A(href = PLAYING_HREF, attrs = {
        classes("tport-body")
        attr(ATTR_ARIA_LABEL, "Open Now Playing: $title, ${miniLineLabel(line, progress, sleepRemainingMs)}")
        // Below 760px a finger, pen or mouse drags the bar up into Now Playing (MorphDrag): never the browser's own
        // link drag, which would carry off the URL instead.
        attr("draggable", "false")
        onClick { event ->
            if (event.isPlainPrimaryClick()) {
                event.preventDefault()
                onOpen(event.currentTarget as? HTMLElement)
            }
        }
        ref { element ->
            bookSwitch.body = element
            onDispose { bookSwitch.body = null }
        }
    }) {
        Span(attrs = { classes("tport-cover") }) {
            Cover(
                title = book.title,
                imageUrl = coverUrl(book.id, book.coverHash, BAR_COVER_RUNG),
                size = null,
                radius = BAR_COVER_RADIUS,
                decorative = true,
            )
        }
        Span(attrs = { classes("tport-text") }) {
            Span(attrs = { classes("tport-t") }) { Text(title) }
            Span(
                attrs = { classes("tport-sub", "desk") },
            ) { Text(miniLineText(line, progress, MiniLineFit.Desktop, authorLine, sleepRemainingMs)) }
            Span(
                attrs = { classes("tport-sub", "phone") },
            ) { Text(miniLineText(line, progress, MiniLineFit.Phone, authorLine, sleepRemainingMs)) }
        }
    }
}

/** Back N · the main button · forward over the chapter scrubber: where the book is, and the controls that move it. */
@Composable
private fun BarTransport(
    state: PlayerUiState.Loaded,
    line: MiniPlayerLine,
    progress: PlayerProgress,
    onPrimary: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onKeepListening: () -> Unit,
) {
    val settings = state.settings
    Div(attrs = { classes("tport-mid") }) {
        Div(attrs = { classes("tport-transport") }) {
            // Its slot is kept while hidden, so the main button never moves under the cursor.
            SkipButton(
                icon = WebIcon.SkipBack,
                seconds = settings.skipBackSec,
                label = "Skip back ${settings.skipBackSec} seconds",
                key = "←",
                ariaKeys = PlayerKeyAria.SKIP_BACK,
                extraClass = "tport-back",
                shown = state.showsSkipBack,
                onClick = onSkipBack,
            )
            BarPrimary(state = state, line = line, onPrimary = onPrimary, onKeepListening = onKeepListening)
            SkipButton(
                icon = WebIcon.SkipForward,
                seconds = settings.skipForwardSec,
                label = "Skip forward ${settings.skipForwardSec} seconds",
                key = "→",
                ariaKeys = PlayerKeyAria.SKIP_FORWARD,
                extraClass = "tport-fwd",
                onClick = onSkipForward,
            )
        }
        Div(attrs = { classes("tport-head") }) {
            Playhead(
                positionMs = progress.chapterPositionMs,
                durationMs = progress.chapterDurationMs,
                timeClass = "tport-time",
                scrubClass = "tport-scrub",
                startMs = state.chapter.startMs,
                label = "Chapter position",
                showsRemaining = true,
                onSeek = onSeek,
                enabled = PlayerCards.allowsSeeking(state),
            )
        }
    }
}

/**
 * Speed · Sleep · Chapters: the three that change how this book plays rather than where it is. Volume boost is not on the bar; it lives in More.
 */
@Composable
private fun SessionControls(
    speed: Float,
    hasChapters: Boolean,
    sleepTimer: SleepTimerState,
    /** The armed timer's wall-clock countdown (`SleepCountdowns`): an end-of-chapter timer's included, never 0:00. */
    sleepCountdownMs: Long?,
    panels: BarPanels,
    onOpenSpeed: (HTMLElement?) -> Unit,
    onOpenChapters: (HTMLElement?) -> Unit,
    onOpenSleep: (HTMLElement?) -> Unit,
) {
    // Opens the picker rather than cycling. Cycling made one move cheap and every other one
    // expensive — nine rungs meant eight taps to go down one — and could not reach a rate
    // between rungs at all. `aria-label` carries the current rate because the visible text is
    // the terse form: a screen reader saying "one point five ex" is not it.
    Button(attrs = {
        classes("tport-speed")
        attr(ATTR_TYPE, VALUE_BUTTON)
        attr(ATTR_ARIA_LABEL, "Playback speed, ${PlaybackPresets.speedNumber(speed)} times")
        attr(ATTR_TITLE, NowPlayingWords.withKey("Playback speed", "< >"))
        attr(ATTR_KEYSHORTCUTS, PlayerKeyAria.SPEED)
        attr(ATTR_EXPANDED, (panels.speed != null).toString())
        onClick { event -> onOpenSpeed(event.currentTarget as? HTMLElement) }
    }) { Text("${compactSpeedText(speed)}\u00D7") }

    // Always offered, unlike chapters: a duration timer needs nothing from the book. Armed, the countdown IS the
    // control, in gold: a timer nobody can see is one the listener forgets setting — and finding out it was
    // armed by having the book stop is the one way this feature can feel broken rather than kind.
    val countdown = sleepCountdownMs?.takeIf { sleepTimer is SleepTimerState.Active }?.let(PlayerSheetWords::countdown)
    val sleepLabel = countdown?.let { "Sleep timer, $it left" } ?: "Sleep timer"
    Button(attrs = {
        classes("tport-sleep")
        if (countdown != null) classes("armed")
        attr(ATTR_TYPE, VALUE_BUTTON)
        attr(ATTR_ARIA_LABEL, sleepLabel)
        attr(ATTR_TITLE, NowPlayingWords.withKey(sleepLabel, "T"))
        attr(ATTR_KEYSHORTCUTS, PlayerKeyAria.SLEEP)
        attr(DATA_PLAYER_KEY, PlayerKeyAria.SLEEP)
        attr(ATTR_EXPANDED, (panels.sleep != null).toString())
        onClick { event -> onOpenSleep(event.currentTarget as? HTMLElement) }
    }) {
        Icon(WebIcon.Moon, size = SLEEP_ICON_SIZE)
        if (countdown != null) {
            Span(attrs = { attr(ATTR_ARIA_HIDDEN, VALUE_TRUE) }) { Text(countdown) }
        }
    }

    // Only when the book actually has marks. A control that opens an empty list is a promise
    // the book cannot keep, and plenty of audiobooks ship without chapters at all.
    // ⛔ Its own class, not `.tport-skip`: the skips step aside on a phone, and this used to wear
    // their class and vanish with them.
    if (hasChapters) {
        Button(attrs = {
            classes("tport-ch")
            attr(ATTR_TYPE, VALUE_BUTTON)
            attr(ATTR_ARIA_LABEL, "Chapters")
            attr(ATTR_TITLE, NowPlayingWords.withKey("Chapters", "C"))
            attr(ATTR_KEYSHORTCUTS, PlayerKeyAria.CHAPTERS)
            attr(DATA_PLAYER_KEY, PlayerKeyAria.CHAPTERS)
            attr(ATTR_EXPANDED, (panels.chapters != null).toString())
            onClick { event -> onOpenChapters(event.currentTarget as? HTMLElement) }
        }) { Icon(WebIcon.ListOrdered, size = CHAPTER_ICON_SIZE) }
    }
}

/**
 * The bar's one main button, as the shared primary says: a coral circle, a labelled pill for a way out, or ✕.
 *
 * ⛔ The spinner replaces the glyph rather than sitting beside it: the control keeps its size and
 * position, so a stall does not shuffle the transport row sideways under the reader's cursor.
 * ⛔ Announced, not merely drawn: a spinner is invisible to a screen reader, and "Pause" while the
 * player is stalled is a lie about what pressing it would achieve. A browser that refused to start
 * the audio ([PrimaryControl.TapToPlay]) gets Play with a ring: one more tap is all it needs.
 *
 * During the sleep fade ([MiniPlayerLine.FadingOut]) the mini player's button is Keep listening, which cancels
 * the timer and restores full volume ([onKeepListening]); Now Playing keeps its Pause (Simon, 2026-10-14).
 */
@Composable
private fun BarPrimary(
    state: PlayerUiState.Loaded,
    line: MiniPlayerLine,
    onPrimary: () -> Unit,
    onKeepListening: () -> Unit,
) {
    val primary = state.primary
    when {
        line == MiniPlayerLine.FadingOut -> {
            BarPill("Keep listening", label = null, quiet = true, onClick = onKeepListening)
        }

        primary == PrimaryControl.Retry -> {
            BarPill("Retry", label = null, quiet = false, onClick = onPrimary)
        }

        primary == PrimaryControl.SignIn -> {
            BarPill("Sign in", label = null, quiet = false, onClick = onPrimary)
        }

        primary == PrimaryControl.OpenInbox -> {
            BarPill("Open Inbox", label = null, quiet = false, onClick = onPrimary)
        }

        primary == PrimaryControl.ListenAgain -> {
            BarPill("Listen again", label = "Listen again to ${state.book.title}", quiet = true, onClick = onPrimary)
        }

        primary == PrimaryControl.Close -> {
            Button(attrs = {
                classes("tport-close")
                attr(ATTR_TYPE, VALUE_BUTTON)
                attr(ATTR_ARIA_LABEL, "Close book")
                attr(ATTR_TITLE, "Close book")
                onClick { onPrimary() }
            }) { Icon(WebIcon.X, size = TRANSPORT_ICON_SIZE) }
        }

        else -> {
            val label = primaryLabel(primary, state.phase)
            Button(attrs = {
                classes("tport-b")
                if (primary == PrimaryControl.TapToPlay) classes("ring")
                attr(ATTR_TYPE, VALUE_BUTTON)
                attr(ATTR_ARIA_LABEL, label)
                attr(ATTR_TITLE, NowPlayingWords.withKey(label, "Space"))
                attr(ATTR_KEYSHORTCUTS, PlayerKeyAria.PLAY_PAUSE)
                onClick { onPrimary() }
            }) {
                if (primary == PrimaryControl.Busy) {
                    Div(attrs = {
                        classes("tport-wait")
                        attr(ATTR_ARIA_HIDDEN, VALUE_TRUE)
                    })
                } else {
                    Icon(primaryIcon(primary), size = TRANSPORT_ICON_SIZE)
                }
            }
        }
    }
}

/** A way out that needs its word: Retry, Sign in, Open Inbox, Listen again, Keep listening. [quiet] is outlined. */
@Composable
private fun BarPill(
    text: String,
    label: String?,
    quiet: Boolean,
    onClick: () -> Unit,
) {
    Button(attrs = {
        classes("tport-pill")
        if (quiet) classes("quiet")
        attr(ATTR_TYPE, VALUE_BUTTON)
        if (label != null) attr(ATTR_ARIA_LABEL, label)
        onClick { onClick() }
    }) { Text(text) }
}

/**
 * What the main button says it will do: its accessible name and its tooltip. A stall the network caused says so,
 * and that Pause still works (en.json's `player.mini_reconnecting_a11y`, the `Reconnecting` board); any other
 * stall is "Loading. Pause".
 */
internal fun primaryLabel(
    primary: PrimaryControl,
    phase: PlayerPhase,
): String = if (phase == PlayerPhase.Reconnecting) "Reconnecting. Pause" else primaryActionLabel(primary)

private fun primaryActionLabel(primary: PrimaryControl): String =
    when (primary) {
        PrimaryControl.Pause -> "Pause"
        PrimaryControl.Play, PrimaryControl.TapToPlay -> "Play"
        PrimaryControl.Busy -> "Loading. Pause"
        PrimaryControl.Retry -> "Retry"
        PrimaryControl.ListenAgain -> "Listen again"
        PrimaryControl.SignIn -> "Sign in"
        PrimaryControl.OpenInbox -> "Open the Inbox"
        PrimaryControl.Close -> "Close book"
    }

/** The glyph for every state but [PrimaryControl.Busy], which draws a spinner instead. */
internal fun primaryIcon(primary: PrimaryControl): WebIcon =
    when (primary) {
        PrimaryControl.Pause -> WebIcon.Pause
        PrimaryControl.Retry -> WebIcon.Refresh
        PrimaryControl.SignIn -> WebIcon.LogIn
        PrimaryControl.OpenInbox -> WebIcon.Inbox
        PrimaryControl.Close -> WebIcon.X
        PrimaryControl.Play, PrimaryControl.TapToPlay, PrimaryControl.ListenAgain, PrimaryControl.Busy -> WebIcon.Play
    }

/**
 * One skip control: the rotation arrow with the interval written inside it.
 *
 * The number is rendered rather than baked into the glyph because the interval is the listener's
 * own setting — a fixed "30" drawn into the icon would be a lie the moment they changed it.
 */
@Composable
private fun SkipButton(
    icon: WebIcon,
    seconds: Int,
    label: String,
    /** The key that presses it, as the tooltip names it; [ariaKeys] as `aria-keyshortcuts` spells it. */
    key: String,
    ariaKeys: String,
    extraClass: String,
    shown: Boolean = true,
    onClick: () -> Unit,
) {
    Button(attrs = {
        classes("tport-skip", extraClass)
        attr(ATTR_TYPE, VALUE_BUTTON)
        attr(ATTR_ARIA_LABEL, label)
        attr(ATTR_TITLE, NowPlayingWords.withKey(label, key))
        attr(ATTR_KEYSHORTCUTS, ariaKeys)
        // Hidden, it keeps its box (`.off` is `visibility:hidden`) and leaves the tab order and the
        // accessibility tree, so the main button beside it never moves.
        if (!shown) {
            classes("off")
            attr(ATTR_ARIA_HIDDEN, VALUE_TRUE)
            attr("tabindex", "-1")
            disabled()
        }
        onClick { onClick() }
    }) {
        Icon(icon, size = TRANSPORT_ICON_SIZE)
        // aria-hidden: the button's own label already says "Skip back 10 seconds", and without this a
        // screen reader appends a bare "10" to it.
        Span(attrs = {
            classes("tport-skip-n")
            attr(ATTR_ARIA_HIDDEN, VALUE_TRUE)
        }) { Text(seconds.toString()) }
    }
}

/**
 * A speed for the transport bar's 40px control: `1×` is `1`, `1.5` and `1.25` as they are, the sign added by the caller.
 *
 * The one place a speed is not written as [PlaybackPresets.speedLabel] ("1.0×"): the control is 40px wide, and the
 * trailing ".0" spends a quarter of it saying nothing. It is built from the shared number, so it cannot drift from it.
 */
internal fun compactSpeedText(speed: Float): String = PlaybackPresets.speedNumber(speed).removeSuffix(".0")

/**
 * The element's own `value` string as a position, or null when it is not one.
 *
 * Read off the element rather than the event's `valueAsNumber` so there is exactly one parse to
 * reason about, and null rather than coerced to zero — sending a listener to the start of the book
 * is the worst available guess at what an unreadable value meant.
 */
private fun scrubbedMs(raw: String): Long? = raw.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()

/**
 * Elapsed time, the seek range, and total time — the three things that always move together.
 *
 * One implementation, used by the docked bar and the phone Now Playing page. The drag position lives HERE
 * rather than in either caller, because it is the reason this is a component at all: a fully
 * controlled range re-renders from the *player's* position on every tick, so mid-drag the thumb
 * snaps back under the finger. Two copies of that fix would be two chances to get it wrong, and
 * the elapsed label has to read the same held value the thumb does or they disagree while dragging.
 *
 * [timeClass] and [scrubClass] are the caller's, because the bar and the page size these very
 * differently and the geometry is the only thing that differs between them.
 */
@Composable
internal fun Playhead(
    positionMs: Long,
    durationMs: Long,
    timeClass: String,
    scrubClass: String,
    startMs: Long = 0L,
    label: String = "Seek",
    showsRemaining: Boolean = false,
    onSeek: (Long) -> Unit,
    /** False under a problem card: there is nothing to seek in a book that cannot play. */
    enabled: Boolean = true,
) {
    var dragPositionMs by remember { mutableStateOf<Long?>(null) }
    val shownPositionMs = dragPositionMs ?: positionMs

    Span(attrs = { classes("mono", timeClass) }) { Text(DurationFormatter.playbackClock(shownPositionMs.milliseconds)) }

    // A place in the story, never in a file: both ranges span the chapter
    // ([startMs] is where that span begins in the book, so a release seeks book-relative either way).
    Input(type = InputType.Range) {
        classes(scrubClass)
        attr("min", "0")
        // A zero-length range collapses the thumb onto the track and reports every drag as 0.
        attr("max", durationMs.coerceAtLeast(1L).toString())
        // Without this the range keeps its default step of 1 — one MILLISECOND per arrow key,
        // so a keyboard listener would need thirty thousand presses to skip half a minute.
        attr("step", STEP_MS.toString())
        if (!enabled) disabled()
        attr(ATTR_ARIA_LABEL, label)
        // The implicit `aria-valuenow` is the raw millisecond count, which a screen reader
        // reads out as "four hundred and twenty thousand". Same courtesy the play button gets.
        // "3:30 of 42:00", not just "3:30": where you are only means something against the whole.
        attr(
            "aria-valuetext",
            "${DurationFormatter.playbackClock(shownPositionMs.milliseconds)} of " +
                DurationFormatter.playbackClock(durationMs.milliseconds),
        )
        value(shownPositionMs.toString())
        onInput { event -> dragPositionMs = scrubbedMs(event.target.value) }
        onChange { event ->
            val target = scrubbedMs(event.target.value) ?: positionMs
            dragPositionMs = null
            onSeek(startMs + target)
        }
    }

    // The chapter's remaining, counted down; otherwise its length.
    val trailing =
        if (showsRemaining) {
            "\u2212" +
                DurationFormatter.playbackClock((durationMs - shownPositionMs).coerceAtLeast(0L).milliseconds)
        } else {
            DurationFormatter.playbackClock(durationMs.milliseconds)
        }
    Span(attrs = { classes("mono", timeClass) }) { Text(trailing) }
}

/** One second per keyboard step — the unit a listener actually thinks in. */
private const val STEP_MS = 1_000L

private const val TRANSPORT_ICON_SIZE = 18

private const val EXPAND_ICON_SIZE = 18

/** Attribute names, named once: four buttons in this file set the same three. */
private const val ATTR_TYPE = "type"

private const val ATTR_ARIA_LABEL = "aria-label"

private const val ATTR_TITLE = "title"

private const val ATTR_ARIA_HIDDEN = "aria-hidden"

private const val ATTR_EXPANDED = "aria-expanded"

private const val ATTR_KEYSHORTCUTS = "aria-keyshortcuts"

private const val ATTR_ROLE = "role"

private const val VALUE_TRUE = "true"

private const val CHAPTER_ICON_SIZE = 18

private const val SLEEP_ICON_SIZE = 17

private const val VALUE_BUTTON = "button"

/** Now Playing's route, the bar body's link. */
private const val PLAYING_HREF = "/playing"

/** 2× the bar's 56px cover. */
private const val BAR_COVER_RUNG = 112

private const val BAR_COVER_RADIUS = 6

private const val PERCENT = 100
