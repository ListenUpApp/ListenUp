package com.calypsan.listenup.client.features.nowplaying

import com.calypsan.listenup.client.features.readingorder.PartStarterMessages
import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import org.koin.compose.viewmodel.koinViewModel
import androidx.compose.animation.core.MutableTransitionState
import com.calypsan.listenup.client.features.nowplaying.morph.BarHome
import com.calypsan.listenup.client.features.nowplaying.morph.NowPlayingStage
import com.calypsan.listenup.client.features.nowplaying.morph.rememberEntryMotion
import com.calypsan.listenup.client.features.nowplaying.morph.LocalPlayerMorph
import com.calypsan.listenup.client.features.nowplaying.morph.morphHost
import com.calypsan.listenup.client.foldable.LocalFold
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.animatedClearance
import com.calypsan.listenup.client.features.tv.TvPlayerHost
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SpeedStep
import com.calypsan.listenup.client.presentation.player.ContributorPickerType
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.SleepCountdowns
import kotlin.time.Clock
import com.calypsan.listenup.client.presentation.player.PlayerEvent
import com.calypsan.listenup.client.presentation.player.PlayerCards
import com.calypsan.listenup.client.presentation.player.PlayerMenuItem
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel

/** Height of a standard snackbar for padding calculations */
private val SnackbarHeight = 48.dp

/**
 * Container that manages both NowPlayingBar and NowPlayingScreen.
 *
 * Handles expand/collapse animation between mini player and full screen.
 * Should be placed in the app shell, rendered above other content.
 *
 * Uses spring animations for natural, physical-feeling motion as per M3 Expressive.
 *
 * @param isShellShowing Whether the shell is the top destination: on a phone its bottom navigation is showing (and
 * the shell draws the bar itself); on a wide window its rail is, and the toolbar floats beside it.
 * @param isReaderShowing Whether the PDF reader is the top destination. It carries its own strip or listening pane, so
 * neither mini-player shows over it (see `isMiniPlayerShown`).
 */
@Suppress("LongMethod")
@Composable
internal fun NowPlayingHost(
    isShellShowing: Boolean,
    isReaderShowing: Boolean,
    snackbarHostState: SnackbarHostState?,
    onNavigateToSeries: (String) -> Unit,
    onNavigateToContributor: (String) -> Unit,
    navigation: PlayerNavigation,
    viewModel: PlayerViewModel,
    parts: PlayingPartViewModel,
    onBarFootprintChanged: (Dp) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val overlay by viewModel.overlay.collectAsStateWithLifecycle()
    val isExpanded by viewModel.expanded.collectAsStateWithLifecycle()
    val progressState = viewModel.progress.collectAsStateWithLifecycle()
    // Pass progress as a deferred lambda so the 4 Hz position tick only recomposes the leaf
    // scrubber + time labels that actually read it — never this host or the player chrome.
    val provideProgress = { progressState.value }

    PlayerEventsEffect(viewModel = viewModel, navigation = navigation)
    PartStarterMessages(viewModel.storyStarts)
    PartStarterMessages(parts.storyStarts)
    OnEndingOutOfSight(isOpen = viewModel.expanded, onLeft = parts::leaveEnding, onStopped = parts::keepMark)
    val isSnackbarVisible = snackbarHostState?.currentSnackbarData != null

    // Pick the bar by the *live* window width, not a static device label: a foldable folded to its
    // cover screen is compact and gets the phone bar, not the floating toolbar.
    val useToolbar =
        currentWindowAdaptiveInfoV2()
            .windowSizeClass
            .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)

    val loaded = state as? PlayerUiState.Loaded
    // The user's configured transport skips — they drive the icon and the content description as
    // well as the seek, so the button can never claim a number the press does not honour.
    val skipBackwardSec = loaded?.run { settings.skipBackSec } ?: 0

    // A revoked book closes Now Playing; the mini player then says "No longer in your library" with ✕.
    val closesNowPlaying = PlayerCards.closesNowPlaying(state)
    LaunchedEffect(closesNowPlaying, isExpanded) {
        if (closesNowPlaying && isExpanded) viewModel.collapse()
    }

    // One progress for the open and close: the morph from the phone bar into the stacked player, a fade-through
    // everywhere else (EntryMotion).
    val morph = LocalPlayerMorph.current
    val layout = nowPlayingLayout(currentWindowAdaptiveInfoV2().windowSizeClass, LocalFold.current)
    val playerVisibility = remember { MutableTransitionState(false) }
    val barHome =
        when {
            isReaderShowing -> BarHome.Reader
            isShellShowing -> BarHome.Shell
            else -> BarHome.Detail
        }
    val entryMotion =
        rememberEntryMotion(
            usesPhoneBar = !useToolbar,
            layout = layout,
            home = barHome,
            isExpanded = isExpanded,
            isPresented = playerVisibility.currentState || playerVisibility.targetState,
        )

    // A chapter sheet left open as the window grows (a phone unfolded, a tablet rotated) gives way to the panel.
    var showsChapterPanel by remember { mutableStateOf(false) }
    LaunchedEffect(overlay, isExpanded, showsChapterPanel) {
        if (closesChapterSheet(overlay, isExpanded, showsChapterPanel)) viewModel.hideOverlay()
    }

    Box(modifier = modifier.fillMaxSize().morphHost()) {
        // Mini player: the floating toolbar on wide windows, the docked phone bar otherwise — and neither over
        // the PDF reader, whose own player replaces it (nothing to measure then; the navigation root reserves no space).
        if (useToolbar && !isReaderShowing) {
            FloatingToolbar(
                viewModel = viewModel,
                state = state,
                progress = provideProgress,
                isExpanded = isExpanded,
                onFootprintChanged = onBarFootprintChanged,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(nowPlayingToolbarPadding(besideRail = isShellShowing)),
            )
        } else if (!isShellShowing && !isReaderShowing) {
            // Detail screens: no navigation bar under it, so the docked bar sits at the bottom edge and runs under the
            // gesture area, padding its own row clear of it. Its measured footprint therefore already includes that
            // inset, which is what LocalNowPlayingInsets must span for ListenUpScaffold to clear it. (On the shell the
            // bar lives in AppShell's bottomBar, above the navigation bar, which pads the tab content itself.)
            val snackbarPadding = if (isSnackbarVisible) SnackbarHeight + 8.dp else 0.dp
            val bottomPadding = animatedClearance(snackbarPadding, label = "miniPlayerPosition")
            val density = LocalDensity.current
            NowPlayingBar(
                state = state,
                progress = provideProgress,
                isExpanded = isExpanded,
                onTap = viewModel::expand,
                onPrimary = viewModel::onPrimary,
                onSkipBack = { viewModel.skipBack() },
                onKeepListening = viewModel::cancelSleepTimer,
                skipBackwardSec = skipBackwardSec,
                bottomInset = WindowInsets.navigationBars,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { size ->
                            // Measured outside the snackbar lift below. A visible snackbar lifts the bar; reporting
                            // that would reflow every detail screen for the snackbar's lifetime, so those
                            // measurements are skipped.
                            if (!isSnackbarVisible) {
                                onBarFootprintChanged(with(density) { size.height.toDp() })
                            }
                        }.padding(bottom = bottomPadding),
            )
        }

        // Now Playing over the bar, which it rises out of (or fades through over), with the flying parts above both.
        // Only when a book is loaded: expanding into nothing has no meaningful UI.
        NowPlayingStage(
            morph = morph,
            entryMotion = entryMotion,
            isExpanded = isExpanded,
            loaded = loaded,
            progress = provideProgress,
            skipBackwardSec = skipBackwardSec,
            visibility = playerVisibility,
        ) { shown ->
            NowPlayingScreen(
                state = shown,
                progress = provideProgress,
                onCollapse = viewModel::collapse,
                onPrimary = viewModel::onPrimary,
                onSeek = viewModel::seekWithinChapter,
                onSkipBack = { viewModel.skipBack() },
                onSkipForward = { viewModel.skipForward() },
                onPreviousChapter = viewModel::previousChapter,
                onNextChapter = viewModel::nextChapter,
                onSpeedClick = viewModel::showSpeedPicker,
                onChaptersClick = viewModel::showChapterPicker,
                onSeekToChapter = chapterPicker(viewModel),
                onSleepTimerClick = viewModel::showSleepTimer,
                onGoToContributor = { contributorId ->
                    viewModel.collapse()
                    onNavigateToContributor(contributorId)
                },
                onShowAuthorPicker = { viewModel.showContributorPicker(ContributorPickerType.AUTHORS) },
                onShowNarratorPicker = { viewModel.showContributorPicker(ContributorPickerType.NARRATORS) },
                onMenuItem = { item -> viewModel.onMenuItem(item, onNavigateToSeries, onNavigateToContributor) },
                onCardAction = viewModel::onCardAction,
                onRate = viewModel::rate,
                onChapterPanelShown = { showsChapterPanel = it },
            )
        }

        OverlayDispatch(
            overlay = overlay,
            progress = provideProgress,
            loaded = loaded,
            viewModel = viewModel,
            onNavigateToContributor = onNavigateToContributor,
        )
    }
}

/** The toolbar over a page, for windows with room for it. Reports how much of the page it covers. */
@Composable
private fun FloatingToolbar(
    viewModel: PlayerViewModel,
    state: PlayerUiState,
    progress: () -> PlayerProgress,
    isExpanded: Boolean,
    onFootprintChanged: (Dp) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val settings = (state as? PlayerUiState.Loaded)?.settings
    NowPlayingToolbar(
        state = state,
        progress = progress,
        isExpanded = isExpanded,
        onTap = viewModel::expand,
        onPrimary = viewModel::onPrimary,
        onSkipBack = { viewModel.skipBack() },
        onSkipForward = { viewModel.skipForward() },
        onSeek = viewModel::seekWithinChapter,
        onSpeedClick = viewModel::showSpeedPicker,
        onSleepClick = viewModel::showSleepTimer,
        onChaptersClick = viewModel::showChapterPicker,
        onKeepListening = viewModel::cancelSleepTimer,
        skipBackwardSec = settings?.skipBackSec ?: 0,
        skipForwardSec = settings?.skipForwardSec ?: 0,
        // Measured outside its margins and the gesture inset, so LocalNowPlayingInsets spans from the window's bottom
        // to the toolbar's top (the footprint the old docked bar never reported).
        modifier = Modifier.onSizeChanged { onFootprintChanged(with(density) { it.height.toDp() }) }.then(modifier),
    )
}

/**
 * [NowPlayingHost] on a television: its own player when it is open, and the toolbar over the pages that have not got a
 * layout for a television yet.
 *
 * @param showsPlayerItself Whether the page that is up has its own way to the playing book.
 */
@Composable
internal fun TvNowPlayingHost(
    showsPlayerItself: Boolean,
    isReaderShowing: Boolean,
    onNavigateToContributor: (String) -> Unit,
    navigation: PlayerNavigation,
    onOpenHome: () -> Unit,
    viewModel: PlayerViewModel,
    parts: PlayingPartViewModel,
    onBarFootprintChanged: (Dp) -> Unit,
    partStarter: PartStarterViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val overlay by viewModel.overlay.collectAsStateWithLifecycle()
    val isExpanded by viewModel.expanded.collectAsStateWithLifecycle()
    val progress = viewModel.progress.collectAsStateWithLifecycle()
    PlayerEventsEffect(viewModel = viewModel, navigation = navigation)

    Box(Modifier.fillMaxSize()) {
        if (!showsPlayerItself && !isReaderShowing) {
            FloatingToolbar(
                viewModel = viewModel,
                state = state,
                progress = { progress.value },
                isExpanded = isExpanded,
                onFootprintChanged = onBarFootprintChanged,
                modifier =
                    Modifier.align(Alignment.BottomCenter).padding(nowPlayingToolbarPadding(besideRail = false)),
            )
        }
        TvPlayerHost(viewModel = viewModel, parts = parts, partStarter = partStarter, onHome = onOpenHome)
        // The open player has panels of its own.
        if (!isExpanded) {
            OverlayDispatch(
                overlay = overlay,
                progress = { progress.value },
                loaded = state as? PlayerUiState.Loaded,
                viewModel = viewModel,
                onNavigateToContributor = onNavigateToContributor,
            )
        }
    }
}

/**
 * Where the player's one-shot navigation events lead: the same places from every surface that hosts a
 * [PlayerViewModel] (`playerNavigation()` on the back stack builds it).
 */
internal data class PlayerNavigation(
    val onNavigateToBook: (String) -> Unit,
    val onNavigateToDocument: (localPath: String, title: String, opensFromNowPlaying: Boolean) -> Unit,
    val onOpenSignIn: () -> Unit,
    val onOpenInbox: () -> Unit,
)

/**
 * Consumes the [viewModel]'s one-shot navigation events, routing each through [navigation]. Each surface that owns a
 * [PlayerViewModel] instance collects its own: Now Playing here, and the PDF reader for its entry's player.
 */
@Composable
internal fun PlayerEventsEffect(
    viewModel: PlayerViewModel,
    navigation: PlayerNavigation,
) {
    LaunchedEffect(viewModel, navigation) {
        viewModel.events.collect { event ->
            navigation.follow(
                event = event,
                isPlayerOpen = viewModel.expanded.value,
                // Titled with the playing book's name, as iOS titles the reader it opens from Now Playing.
                playingTitle = (viewModel.uiState.value as? PlayerUiState.Loaded)?.run { book.title }.orEmpty(),
                closePlayer = viewModel::collapse,
            )
        }
    }
}

/** Plays the chapter at an index. One outside the part that plays leaves it, with a way back. */
@Composable
private fun chapterPicker(viewModel: PlayerViewModel): (index: Int) -> Unit =
    LocalPlayerPart.current?.run { actions.goToChapter } ?: viewModel::seekToChapter

/** Goes where [event] leads. Every page opens under the open player, so that closes first. */
internal fun PlayerNavigation.follow(
    event: PlayerEvent,
    isPlayerOpen: Boolean,
    playingTitle: String,
    closePlayer: () -> Unit,
) {
    if (isPlayerOpen) closePlayer()
    when (event) {
        // The player comes back when a reader it opened closes.
        is PlayerEvent.OpenDocumentViewer -> onNavigateToDocument(event.localPath, playingTitle, isPlayerOpen)

        is PlayerEvent.NavigateToBook -> onNavigateToBook(event.bookId)

        PlayerEvent.OpenSignIn -> onOpenSignIn()

        PlayerEvent.OpenInbox -> onOpenInbox()
    }
}

/** The [viewModel]'s open picker or sheet, for Now Playing and the reader's listening pane alike. */
@Composable
internal fun OverlayDispatch(
    overlay: PlayerOverlay,
    progress: () -> PlayerProgress,
    loaded: PlayerUiState.Loaded?,
    viewModel: PlayerViewModel,
    onNavigateToContributor: (String) -> Unit,
) {
    val goToChapter = chapterPicker(viewModel)
    when (overlay) {
        PlayerOverlay.None -> { /* no overlay */ }

        PlayerOverlay.ChapterPicker -> {
            if (loaded != null) {
                ChapterPickerSheet(
                    chapters = loaded.chapters,
                    playingLeft = { progress().chapterLeftToTheMinute },
                    part = loaded.partState(),
                    isOver = loaded.phase == PlayerPhase.Finished,
                    onChapterSelected = { index ->
                        goToChapter(index)
                        viewModel.hideOverlay()
                    },
                    onDismiss = viewModel::hideOverlay,
                )
            }
        }

        PlayerOverlay.SleepTimer -> {
            if (loaded != null) {
                SleepTimerSheet(
                    state = loaded.sleepSheetState(progress),
                    onSetTimer = viewModel::setSleepTimer,
                    onCancelTimer = viewModel::cancelSleepTimer,
                    onExtendTimer = viewModel::extendSleepTimer,
                    onKeepListening = viewModel::cancelSleepTimer,
                    onDismiss = viewModel::hideOverlay,
                )
            }
        }

        is PlayerOverlay.ContributorPicker -> {
            if (loaded != null) {
                PlayerContributorPicker(
                    type = overlay.type,
                    book = loaded.book,
                    onContributorClick = { contributorId ->
                        viewModel.collapse()
                        onNavigateToContributor(contributorId)
                    },
                    onDismiss = viewModel::hideOverlay,
                )
            }
        }

        PlayerOverlay.SpeedPicker -> {
            if (loaded != null) {
                PlaybackSpeedSheet(
                    currentSpeed = loaded.settings.speed,
                    defaultSpeed = loaded.settings.defaultSpeed,
                    bookRemainingAtSpeedMs = { progress().bookRemainingAtSpeedMs(loaded.settings.speed) },
                    onSpeedChange = viewModel::setSpeed,
                    onStep = { up -> viewModel.stepSpeed(if (up) SpeedStep.Faster else SpeedStep.Slower) },
                    onResetToDefault = viewModel::resetSpeed,
                    onDismiss = viewModel::hideOverlay,
                )
            }
        }

        PlayerOverlay.BoostPicker -> {
            if (loaded != null) {
                VolumeBoostSheet(
                    currentBoostDb = loaded.settings.boostDb,
                    defaultBoostDb = loaded.settings.defaultBoostDb,
                    onBoostChange = viewModel::setBoost,
                    onResetToDefault = viewModel::resetBoost,
                    onDismiss = viewModel::hideOverlay,
                )
            }
        }
    }
}

/**
 * The sleep sheet's view of the loaded book: the timer's countdown and meter from [SleepCountdowns] (wall time),
 * the chapter's content remainder for "in 8m", and the wall clock for "Pauses at". Each is read in the leaf that shows
 * it, so the position tick never recomposes the sheet.
 */
private fun PlayerUiState.Loaded.sleepSheetState(progress: () -> PlayerProgress): SleepSheetState =
    SleepSheetState(
        timer = sleepTimer,
        chapter = chapter,
        chapterRemainingMs = { progress().chapterRemainingMs },
        countdownMs = { SleepCountdowns.remainingMs(sleepTimer, progress(), settings.speed) },
        meterFraction = { SleepCountdowns.meterFraction(sleepTimer, progress()) },
        nowMs = { Clock.System.now().toEpochMilliseconds() },
        defaultMinutes = settings.defaultSleepMinutes,
        bedtimeStartMinute = settings.bedtimeStartMinute,
    )

/**
 * Whether an open chapter sheet should close because expanded Now Playing now shows the chapter panel, which lists the
 * same chapters. Collapsed there is no panel, so the tablet toolbar's Chapters still opens the sheet. Pure.
 */
internal fun closesChapterSheet(
    overlay: PlayerOverlay,
    isExpanded: Boolean,
    showsChapterPanel: Boolean,
): Boolean = overlay == PlayerOverlay.ChapterPicker && isExpanded && showsChapterPanel

/** Now Playing's More menu: each row forwards to the view-model action it names. */
private fun PlayerViewModel.onMenuItem(
    item: PlayerMenuItem,
    onNavigateToSeries: (String) -> Unit,
    onNavigateToContributor: (String) -> Unit,
) {
    when (item) {
        PlayerMenuItem.GoToBook -> {
            goToBook()
        }

        is PlayerMenuItem.GoToSeries -> {
            collapse()
            onNavigateToSeries(item.seriesId)
        }

        is PlayerMenuItem.GoToAuthor -> {
            collapse()
            onNavigateToContributor(item.authorId)
        }

        PlayerMenuItem.ChooseAuthor -> {
            showContributorPicker(ContributorPickerType.AUTHORS)
        }

        is PlayerMenuItem.OpenPdf -> {
            openCurrentPdf()
        }

        is PlayerMenuItem.VolumeBoost -> {
            showBoostPicker()
        }

        PlayerMenuItem.KeyboardShortcuts -> {
            // Android asks the menu for no shortcuts row; there is nothing to open.
        }

        PlayerMenuItem.CloseBook -> {
            closeBook()
        }
    }
}
