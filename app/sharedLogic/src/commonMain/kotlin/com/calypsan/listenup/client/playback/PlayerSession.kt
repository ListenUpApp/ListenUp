package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * The one owner of this device's loaded book.
 *
 * Owns the lifecycle (restore, load, supersede, close, the revoke/delete teardown), the phase, the reasons
 * a book can't play before Play is pressed, the sleep-timer wiring, and every playback command. A Koin
 * `single`, created at start, so system entry points that have no screen (Media3 resumption, Android Auto,
 * iOS App Intents, CarPlay) and every screen share one generation counter, one fade and one teardown.
 * `PlayerViewModel` projects it for the UI; non-UI holders call it directly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LongParameterList") // DI constructor: each param is a distinct domain responsibility.
class PlayerSession(
    private val engine: PlayerEngine,
    private val loadedBooks: LoadedBookRepository,
    bookRepository: BookRepository,
    downloadRepository: DownloadRepository,
    positionRepository: PlaybackPositionRepository,
    availability: BookAvailability,
    inboxRepository: InboxRepository,
    networkMonitor: NetworkMonitor,
    serverReachability: ServerReachability,
    authSession: AuthSession,
    private val sleepTimer: SleepTimerManager,
    private val playbackPreferences: PlaybackPreferences,
    /** True where the device keeps downloads; the browser does not, so it never says "offline, not downloaded". */
    val offlineCopiesSupported: Boolean,
    private val scope: CoroutineScope,
    /** Wall-clock read, epoch ms: when a held book's signed stream URLs have lapsed. Tests pass a virtual clock. */
    nowMillis: () -> Long = ::currentEpochMilliseconds,
) : LoadedBookPlayhead,
    LoadedBookRetry {
    private val stage = MutableStateFlow<SessionStage?>(null)
    private val restoring = MutableStateFlow(true)
    private var generation = 0
    private var loadJob: Job? = null

    private val callerClaim = CallerClaim()
    private val awaitedStarts = AwaitedStarts()
    private val sleep = PlayerSleep(engine = engine, sleepTimer = sleepTimer, scope = scope)

    /** The book a load is in flight for, set synchronously so a double tap is swallowed in the same tick. */
    val preparingBookId: StateFlow<BookId?>
        field = MutableStateFlow<BookId?>(null)

    /** [preparingBookId] behind a 250 ms debounce, for buttons that must not flash on a fast prepare. */
    val preparingBookIdUi: Flow<BookId?> = preparingBookIdUiFlow(preparingBookId)

    /** Where a not-prepared book will start when Play is pressed: picked, moved from, or the saved place. */
    private val pendingStart = MutableStateFlow<PlaybackStart>(PlaybackStart.Resume)

    /** Where the last load began, for a load called off before it got there. Touched only on the player scope. */
    private var loadingFrom: PlaybackStart = PlaybackStart.Resume

    private val readout =
        PlayerReadout(
            engine = engine,
            stage = stage,
            pendingStart = pendingStart,
            bookRepository = bookRepository,
            downloadRepository = downloadRepository,
            positionRepository = positionRepository,
            playbackPreferences = playbackPreferences,
            scope = scope,
        )
    private val stageBookId: Flow<BookId?> get() = readout.stageBookId

    private val placeKeeper = PlaceLeftKeeper(scope)

    /** Where the listener was before a long skip, for a while after it; null when there is no way back to offer. */
    val placeLeft: StateFlow<PlaceLeft?> get() = placeKeeper.place
    private val engineBound: StateFlow<Boolean> get() = readout.engineBound

    /** Where a not-prepared book shows it will start, or null for the saved position. */
    val pendingStartMs: StateFlow<Long?> get() = readout.pendingStartMs

    /** Book-relative playhead: the engine's while it holds the book, else the pending start or the saved position. Ticks. */
    val positionMs: StateFlow<Long> get() = readout.positionMs

    override val playhead: StateFlow<BookPlayhead?> get() = readout.playhead

    /** The loaded book's chapters: the engine's prepared list, or Room's before a prepare. */
    val chapters: StateFlow<List<Chapter>> get() = readout.chapters

    /** The loaded book's duration, in ms. */
    val durationMs: StateFlow<Long> get() = readout.durationMs

    /** The current chapter, from the one derivation ([chapterInfoAt]) whichever side holds the book. */
    val currentChapter: StateFlow<ChapterInfo?> get() = readout.currentChapter

    /** The rate: the engine's, else this book's saved rate, else the default. */
    val speed: StateFlow<Float> get() = readout.speed

    /** The boost in dB: the engine's, else this book's saved boost, else the default. */
    val boostDb: StateFlow<Float> get() = readout.boostDb

    /** Forward skip, in seconds. */
    val skipForwardSec: StateFlow<Int> get() = readout.skipForwardSec

    /** Back skip, in seconds. */
    val skipBackwardSec: StateFlow<Int> get() = readout.skipBackwardSec

    /** The sleep timer, as the shared manager holds it. */
    val sleepTimerState: StateFlow<SleepTimerState> get() = sleepTimer.state

    /** The finish and start instants on [bookId]'s position row (the finished state's "6 Sep – 10 Oct"). */
    internal fun finishDates(bookId: BookId): Flow<FinishDates> = readout.finishDates(bookId)

    private val unavailableReasons =
        UnavailableReasons(
            availability = availability,
            inboxRepository = inboxRepository,
            networkMonitor = networkMonitor,
            authSession = authSession,
            offlineCopiesSupported = offlineCopiesSupported,
        )

    private val derivation =
        PlayerStateDerivation(
            engine = engine,
            stage = stage,
            restoring = restoring,
            stageBookId = stageBookId,
            positionRepository = positionRepository,
            unavailableReasons = unavailableReasons,
            sleepTimer = sleepTimer,
            scope = scope,
        )

    private val retries =
        PlayerRetry(
            stage = stage,
            serverReachability = serverReachability,
            scope = scope,
            unavailableReason = unavailableReasons::observe,
            load = ::startLoad,
        )
    private val heldBookResume = HeldBookResume(engine, readout, nowMillis) { retries.goesOn(it) }

    /** The session's one state. Never re-emits on a position tick. */
    val state: StateFlow<PlayerSessionState> = derivation.state

    init {
        scope.launch { loadedBooks.observeLoadedBookId().collect(::onPersistedBookId) }
        scope.launch { engine.loadedBookId.collect(::onEngineBook) }
        scope.launch { watchLiveness() }
        scope.launch { haltSurfacedFailures() }
        scope.launch {
            reportStartsThatNeverSettle(
                state,
            ) { bookId -> stage.update { it.withStartThatNeverSettled(bookId) } }
        }
        scope.launch { heldBookResume.accountForOwnPositionWrites() }
        scope.launch { stageBookId.distinctUntilChanged().collect { placeKeeper.forget() } }
        sleep.start(loadedBookId = stageBookId)
    }

    // ── Lifecycle ────────────────────────────────────────────────────────────────────────────────────

    /** Key clears issued by [closeBook] that have not landed yet. Touched only on the player scope. */
    private var closeClearsInFlight = 0

    private fun onPersistedBookId(persisted: BookId?) {
        val current = stage.value
        when {
            persisted == null && closeClearsInFlight > 0 -> {
                // Stale: Close already unloaded in memory, and its clear writes back any book loaded since.
            }

            persisted == null && current != null && isHeldInMemory(current) -> {
                // A cleared key that lands under a load in flight or a book the engine plays is stale: the cold
                // start's first read, or Close's clear arriving after the next Play. Write the book back.
                scope.launch { loadedBooks.rememberLoaded(current.bookId) }
            }

            persisted == null -> {
                if (current != null) unloadInMemory()
            }

            current == null || (current.bookId != persisted && current !is SessionStage.Preparing) -> {
                stage.value = SessionStage.Idle(persisted)
                pendingStart.value = PlaybackStart.Resume
            }
        }
        restoring.value = false
    }

    /** A load in flight, or the engine holding the stage's book: what only Close (or sign-out's Close) unloads. */
    private fun isHeldInMemory(current: SessionStage): Boolean =
        current is SessionStage.Preparing ||
            (current is SessionStage.Engine && engine.loadedBookId.value == current.bookId)

    private fun onEngineBook(held: BookId?) {
        val current = stage.value
        when {
            current is SessionStage.Preparing -> {
                // The load in flight decides what is loaded; the engine's interim book must not interrupt it.
            }

            held == null -> {
                if (current is SessionStage.Engine) stage.value = SessionStage.Idle(current.bookId)
            }

            current == null || current.bookId != held -> {
                // The engine started this book itself: the listener's start, which a caller can't call off.
                callerClaim.release()
                awaitedStarts.replacedBy(held)
                stage.value = SessionStage.Engine(held)
                pendingStart.value = PlaybackStart.Resume
                scope.launch { loadedBooks.rememberLoaded(held) }
            }

            current is SessionStage.Idle || current is SessionStage.Failed -> {
                // The engine started this book itself (a headset Play, Media3 resumption): it plays, so a failed
                // prepare's error no longer stands, and it is the listener's start, not a caller's.
                callerClaim.release()
                stage.value = SessionStage.Engine(held)
                pendingStart.value = PlaybackStart.Resume
            }
        }
    }

    private suspend fun watchLiveness() {
        readout.liveness.collect { [_, verdict] ->
            when (verdict) {
                Liveness.Live -> Unit
                Liveness.RowGone -> closeBook()
                Liveness.Revoked -> tearDownRevoked()
            }
        }
    }

    /** Stop a revoked or deleted book but keep it loaded, so the bar can say why. */
    private fun tearDownRevoked() {
        val current = stage.value ?: return
        logger.info { "Loaded book ${current.bookId.value} left the library; stopping it" }
        cancelLoad()
        if (engine.loadedBookId.value == current.bookId) engine.stop()
        stage.value = SessionStage.Gone(current.bookId)
    }

    /** Close book (F1): stop, cancel the timer, forget the book on this device. */
    fun closeBook() {
        onPlayer {
            cancelLoad()
            sleep.close()
            engine.stop()
            unloadInMemory()
            closeClearsInFlight++
            scope.launch {
                try {
                    loadedBooks.clear()
                    // A book loaded while the clear was being written (Close, then Play at once) is the loaded
                    // book: the clear must not leave the device thinking nothing is loaded.
                    stage.value?.let { loadedBooks.rememberLoaded(it.bookId) }
                } finally {
                    closeClearsInFlight--
                }
            }
        }
    }

    /** How often a listener has signed out here. What one of them could undo is not the next one's to undo. */
    internal val signOuts: StateFlow<Int>
        field = MutableStateFlow(0)

    /** The listener is signing out: closes the book, and says so before anything of theirs is cleared. */
    internal fun signOut() {
        signOuts.update { it + 1 }
        closeBook()
    }

    private fun unloadInMemory() {
        // Whatever a caller began is gone with the book: a later start of it, from anywhere, is not the caller's.
        callerClaim.release()
        awaitedStarts.closed()
        retries.letGo()
        cancelLoad()
        stage.value = null
        pendingStart.value = PlaybackStart.Resume
    }

    private fun cancelLoad() {
        val wasLoading = loadJob?.isActive == true
        loadJob?.cancel()
        loadJob = null
        generation++
        preparingBookId.value = null
        if (wasLoading) engine.abandonLoad()
    }

    // ── Load ─────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Play [bookId] (the play entry for every surface and Home). [startAtMs] starts there (book ms);
     * null resumes from the saved position.
     *
     * - A plain repeat tap for the book already preparing is swallowed (a double tap).
     * - The book the engine already holds, not finished, not failed and not halted by a failure, is a resume: a
     *   seek when [startAtMs] is given (else to a newer place another device saved, [resumeHeldBook]), then play.
     *   A re-prepare only when the held stream's signed URLs have lapsed; otherwise never (the web rule, now
     *   everyone's).
     * - Anything else starts a load, which supersedes any load in flight. A plain Play of the loaded book starts
     *   where the listener moved it before Play.
     */
    fun playBook(
        bookId: BookId,
        startAtMs: Long?,
    ) {
        onPlayer {
            // The listener's Play, of any book, makes whatever a caller began the listener's: the caller can't call it off.
            callerClaim.release()
            // A plain repeat tap for the book already preparing is swallowed (a double tap).
            if (startAtMs == null && preparingBookId.value == bookId) return@onPlayer retries.askedAgain(bookId)
            beginPlay(bookId, startAtMs, isListener = true)
        }
    }

    /**
     * [playBook] for a caller that may call off what it began ([abandonStart]). A start already under way for the book
     * (the listener's, or another caller's) is not this caller's: it began nothing, so it has nothing to call off.
     */
    internal fun playBookFor(start: CallerStart) {
        onPlayer {
            awaitedStarts.add(start)
            if (preparingBookId.value == start.bookId) return@onPlayer
            val underWay = loadedOrNull()?.let { it.bookId == start.bookId && it.phase.isUnderWay } == true
            if (!underWay) retries.takenBack()
            beginPlay(start.bookId, startAtMs = null, isListener = false)
            if (!underWay) callerClaim.claim(start)
        }
    }

    /** [playBook]'s body once a repeat tap is ruled out: resume the held book, or start a load. */
    private fun beginPlay(
        bookId: BookId,
        startAtMs: Long?,
        isListener: Boolean,
    ) {
        awaitedStarts.replacedBy(bookId)
        // A plain Play of the loaded, not-prepared book honours where the listener moved it.
        val pending = pendingStart.value.takeIf { stage.value?.bookId == bookId }
        val start = startAtMs?.let(PlaybackStart::At) ?: pending ?: PlaybackStart.Resume
        if (isListener) retries.asked(bookId, start)
        if (loadedOrNull().resumesOnPlay(bookId, stage.value)) {
            resumeHeldBook(bookId, heldBookResume.plan(bookId, startAtMs, durationMs.value))
        } else {
            retries.listenOver()
            startLoad(bookId, start)
        }
    }

    /**
     * Load [bookId] at [start]. Synchronous up to the engine's first suspension, so the bar names the new book
     * and a browser's gesture is spent ([PlayerEngine.beginLoad]) inside the tap. Only the newest
     * generation may finish: a superseded load's `finally` cannot touch its successor's state.
     */
    private fun startLoad(
        bookId: BookId,
        start: PlaybackStart,
    ) {
        cancelLoad()
        // A fade belongs to the book it was started for: left running, it would pause this one.
        if (stage.value?.bookId != bookId) sleep.cancelFade()
        // cancelLoad() moved the generation on, so this load's generation is read after it.
        val myGeneration = generation
        preparingBookId.value = bookId
        stage.value = SessionStage.Preparing(bookId, myGeneration)
        loadingFrom = start
        pendingStart.value = PlaybackStart.Resume
        sleep.onBookChanged(bookId)
        engine.beginLoad(bookId)
        // A failure an earlier start left on the engine is that start's; left standing it would halt this one.
        engine.clearError()
        loadJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var handedOver = false
                try {
                    loadedBooks.rememberLoaded(bookId)
                    val result = engine.load(bookId, start)
                    // A failure while the book still has a proactive reason (offline and not downloaded, server
                    // unreachable, session lapsed) is that reason, not a generic one: back to Idle, which shows it
                    // and clears it when the cause does.
                    val knownReason =
                        if (result is AppResult.Failure) unavailableReasons.observe(bookId).first() else null
                    if (myGeneration != generation) return@launch
                    stage.value =
                        when (result) {
                            is AppResult.Success -> {
                                handedOver = true
                                pendingStart.value = engine.applySeekQueuedWhilePreparing(pendingStart.value)
                                SessionStage.Engine(bookId, serverConversion = result.data.serverConversion)
                            }

                            is AppResult.Failure -> {
                                retries.failed(knownReason ?: result.error)
                                unstarted(bookId, result.error, knownReason)
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Load of ${bookId.value} threw" }
                    if (myGeneration == generation) {
                        stage.value = SessionStage.Failed(bookId, PlaybackError.CouldNotStart(debugInfo = e.toString()))
                    }
                } finally {
                    if (myGeneration == generation) {
                        if (!handedOver) engine.abandonLoad()
                        preparingBookId.value = null
                        loadJob = null
                    }
                }
            }
    }

    /**
     * Call off [start] for a caller that stopped waiting (an assistant's window to start audio has closed): a load in
     * flight is cancelled and buffering is paused, so nothing starts late. Only a start [playBookFor] began and the
     * listener has not made theirs since is touched; anything else is left alone. The book playing before [start]
     * stays stopped: starting a book stops the one before it.
     */
    internal fun abandonStart(start: CallerStart) {
        onPlayer {
            if (!callerClaim.takeBack(start)) return@onPlayer
            val bookId = start.bookId
            val phase = loadedOrNull()?.takeIf { it.bookId == bookId }?.phase
            if (phase == PlayerPhase.Preparing) callOffLoad(bookId)
            if (phase == PlayerPhase.Buffering || phase == PlayerPhase.Reconnecting) togglePlayback()
        }
    }

    /** Stop [bookId]'s load before it plays. The book stays loaded, and Play starts it where the load would have. */
    private fun callOffLoad(bookId: BookId) {
        // A place picked while it loaded is already pending, and wins over the one it was loading at.
        if (pendingStart.value == PlaybackStart.Resume) pendingStart.value = loadingFrom
        cancelLoad()
        stage.value = SessionStage.Idle(bookId)
    }

    // ── Resume of a held book ────────────────────────────────────────────────────────────────────────

    /** Play the book the engine holds, paused, as [HeldBookResume.plan] decided. A load begins inside the tap. */
    private fun resumeHeldBook(
        bookId: BookId,
        plan: ResumePlan,
    ) {
        when (plan) {
            ResumePlan.DecideFinished -> {
                startLoad(bookId, PlaybackStart.Resume)
            }

            is ResumePlan.Reprepare -> {
                startLoad(bookId, PlaybackStart.At(plan.positionMs))
            }

            is ResumePlan.Resume -> {
                plan.seekToMs?.let(::seekEngineTo)
                engine.clearError()
                if (plan.isPicked) engine.playFromHere() else engine.play()
            }
        }
    }

    /**
     * Seek the engine for a move the listener made. The sleep timer hears the chapter it lands in first, so an
     * end-of-chapter timer counts from there instead of taking the move for a chapter that ended.
     */
    private fun seekEngineTo(positionMs: Long) {
        chapterInfoAt(positionMs, chapters.value, durationMs.value)?.let { landed -> sleep.onUserMovedTo(landed.index) }
        engine.seekTo(positionMs)
    }

    /**
     * Run [command] confined to the player scope: inline when the caller is already on its thread, so a tap's
     * synchronous work (a browser's gesture, a double tap swallowed in the same tick) happens inside the call;
     * otherwise hopped onto the scope. Sign-out, for one, calls Close from a background scope.
     */
    private inline fun onPlayer(crossinline command: () -> Unit) {
        if (scope.isOnPlayerThread()) command() else scope.launch { command() }
    }

    private fun loadedOrNull(): PlayerSessionState.Loaded? = stage.value.loadedBeside(state.value)

    // ── Undoing a jump ───────────────────────────────────────────────────────────────────────────────

    /** What is loaded and what it is doing, known at once: [state] follows a moment later. */
    internal val loadedNow: PlayerSessionState.Loaded? get() = loadedOrNull()

    /** The book the player was last given, known at once: [state] follows a moment later. */
    internal val currentBookId: BookId? get() = stage.value?.bookId

    /** The player as a jump leaves it, and the way back to that. */
    internal val wayBack =
        PlayerWayBack(
            engine = engine,
            stage = stage,
            loadedNow = ::loadedOrNull,
            takeOver = { playing ->
                callerClaim.release()
                if (playing == null) awaitedStarts.closed() else awaitedStarts.replacedBy(playing)
            },
            seek = ::seekEngineTo,
            play = { bookId ->
                retries.asked(bookId, PlaybackStart.GoOn)
                startLoad(bookId, PlaybackStart.GoOn)
            },
            rest = ::restAtSavedPlace,
        )

    /** Hold [bookId] at its saved place, ready for Play, whatever the engine has or was loading. */
    private fun restAtSavedPlace(bookId: BookId) {
        retries.takenBack()
        cancelLoad()
        if (stage.value?.bookId != bookId) sleep.cancelFade()
        engine.stop()
        stage.value = SessionStage.Idle(bookId)
        pendingStart.value = PlaybackStart.Resume
        scope.launch { loadedBooks.rememberLoaded(bookId) }
    }

    // ── Transport ────────────────────────────────────────────────────────────────────────────────────

    /**
     * The one play/pause intent: resume, pause, prepare a restored book, re-listen, or retry. A pause left by
     * a dismissed failure prepares the book again: the failure halted the engine, and on the web it tore the element's
     * source down, so resuming it would play nothing.
     */
    fun playPause() {
        onPlayer {
            loadedOrNull()?.takeIf { it.phase.isUnderWay && it.phase != PlayerPhase.Preparing }?.let {
                awaitedStarts.paused(it.bookId)
            }
            togglePlayback()
        }
    }

    /** [playPause], whoever asks: a caller giving up its own start ([abandonStart]) takes nobody else's over. */
    private fun togglePlayback() {
        // As with playBook: once the listener pauses or plays, a start a caller began is the listener's.
        callerClaim.release()
        val loaded = loadedOrNull() ?: return
        val start = heldBookResume.startOnPlay(loaded)
        retries.playPaused(loaded, start)
        when (val phase = loaded.phase) {
            PlayerPhase.Playing, PlayerPhase.SleepFading -> {
                engine.pause()
            }

            PlayerPhase.Buffering -> {
                pauseBuffering(isReconnecting = false)
            }

            PlayerPhase.Reconnecting -> {
                pauseBuffering(isReconnecting = true)
            }

            PlayerPhase.Paused -> {
                if ((stage.value as? SessionStage.Engine)?.halted == true) {
                    engine.clearError()
                    startLoad(loaded.bookId, heldBookResume.restart(loaded))
                } else {
                    resumeHeldBook(loaded.bookId, heldBookResume.plan(loaded.bookId, null, durationMs.value))
                }
            }

            PlayerPhase.Restored, PlayerPhase.Finished -> {
                startLoad(loaded.bookId, start)
            }

            is PlayerPhase.Failed -> {
                if (phase.error is PlaybackError.AutoplayBlocked ||
                    phase.error is PlaybackError.BlockedInBackground
                ) {
                    val picked = pendingStart.value as? PlaybackStart.At
                    pendingStart.value = PlaybackStart.Resume
                    resumeHeldBook(
                        loaded.bookId,
                        heldBookResume.plan(loaded.bookId, picked?.positionMs, durationMs.value),
                    )
                } else {
                    retry()
                }
            }

            is PlayerPhase.Unavailable -> {
                retry()
            }

            PlayerPhase.Preparing -> {
                // A load is in flight; its result decides.
            }
        }
    }

    /**
     * Pause what plays or is on its way to; a book at rest stays at rest. For a command that says Pause and may be old
     * by the time it is given, as a home-screen widget's, where [playPause] would start the book. A load in flight is
     * called off, so nothing plays after the listener said Pause.
     */
    fun pause() {
        onPlayer {
            val loaded = loadedOrNull() ?: return@onPlayer
            if (loaded.phase == PlayerPhase.Preparing) {
                callerClaim.release()
                awaitedStarts.paused(loaded.bookId)
                retries.takenBack()
                callOffLoad(loaded.bookId)
            } else if (loaded.phase.isUnderWay) {
                playPause()
            }
        }
    }

    /**
     * Pause a stalled book. Reconnecting, or with a failure the engine reported, the engine is recovering from a
     * network drop inside its grace; a pause there ends the drop as a pause, never an error later. The engine is told
     * to stop recovering and forget the failure, and Play prepares the book again (the engine may have let go of its
     * audio, as the web and iOS do, or be between two of its own fresh prepares).
     */
    private fun pauseBuffering(isReconnecting: Boolean) {
        val current = stage.value
        if ((isReconnecting || engine.error.value != null) && current is SessionStage.Engine) {
            engine.clearError()
            engine.pause()
            stage.value = current.copy(halted = true, failure = null)
        } else {
            engine.pause()
        }
    }

    /** Back by the user's interval × speed, clamped. */
    fun skipBack() {
        onPlayer {
            skipBy(skipBackwardSec.value, forward = false)
        }
    }

    /** Forward by the user's interval × speed, clamped. */
    fun skipForward() {
        onPlayer {
            skipBy(skipForwardSec.value, forward = true)
        }
    }

    private fun skipBy(
        seconds: Int,
        forward: Boolean,
    ) {
        val loaded = loadedOrNull() ?: return
        if (loaded.phase is PlayerPhase.Finished || loaded.phase is PlayerPhase.Preparing) return
        val duration = durationMs.value
        if (duration <= 0) return
        if (loaded.isEngineBound) {
            seekTo(
                skipTargetMs(
                    currentPositionMs = positionMs.value,
                    seconds = seconds,
                    speed = speed.value,
                    totalDurationMs = duration,
                    forward = forward,
                ),
            )
        } else {
            val distanceMs = skipDistanceMs(seconds, speed.value)
            carry(PlaybackMove.Skip(if (forward) distanceMs else -distanceMs))
        }
    }

    /** Restart the chapter after 3 s, else the previous one; chapter 1 restarts; a no-op in a chapterless book. */
    fun previousChapter() {
        onPlayer {
            if (movesThePlayhead()) {
                ChapterNavigation.previousStartMs(positionMs.value, chapters.value)?.let(::seekTo)
            } else {
                carry(PlaybackMove.PreviousChapter)
            }
        }
    }

    /** The next chapter's start; a no-op at the last chapter. */
    fun nextChapter() {
        onPlayer {
            if (movesThePlayhead()) {
                ChapterNavigation.nextStartMs(positionMs.value, chapters.value)?.let(::seekTo)
            } else {
                carry(PlaybackMove.NextChapter)
            }
        }
    }

    /** Whether a relative move seeks now: the engine holds the book, or it is finished (a move re-listens from there). */
    private fun movesThePlayhead(): Boolean {
        val loaded = loadedOrNull() ?: return false
        return loaded.isEngineBound || loaded.phase is PlayerPhase.Finished
    }

    /**
     * A relative move on a book that is not prepared: carried to Play, which replays it from the reconciled saved
     * position. Measured from this device's row alone it could resume from a stale place and overwrite another
     * device's newer progress (position is sacred).
     */
    private fun carry(move: PlaybackMove) {
        val loaded = loadedOrNull() ?: return
        if (loaded.phase is PlayerPhase.Preparing) return
        retries.takenBack()
        pendingStart.value = pendingStart.value.then(move, readout.roomChapters.value, readout.roomDurationMs.value)
    }

    /** The start of chapter [index]; an index the list no longer has is ignored, never clamped. */
    fun seekToChapter(index: Int) {
        onPlayer {
            chapters.value.getOrNull(index)?.let { seekTo(it.startTime) }
        }
    }

    /** [fraction] of the current chapter (the whole book when it has no chapters). */
    fun seekWithinChapter(fraction: Float) {
        onPlayer {
            seekTo(chapterWindowAt(positionMs.value, chapters.value, durationMs.value).bookPositionAtFraction(fraction))
        }
    }

    /**
     * Move the playhead. The engine seeks when it holds the book. A not-prepared book moves its pending start;
     * a book still preparing keeps it and seeks there when the load lands. A finished book plays
     * again from there, like Listen again. A book a failure stopped moves its pending start ([isStoppedByFailure]),
     * which goes on with the listen if the failure broke one off.
     */
    fun seekTo(positionMs: Long) {
        onPlayer {
            val loaded = loadedOrNull() ?: return@onPlayer
            val target = positionMs.coerceAtLeast(0L)
            val start = PlaybackStart.At(target, isGoingOn = retries.goesOn(loaded.bookId))
            retries.movedTo(loaded, start)
            placeKeeper.moved(loaded.bookId, fromMs = this.positionMs.value, toMs = target)
            when {
                loaded.phase is PlayerPhase.Finished -> startLoad(loaded.bookId, start)
                loaded.isEngineBound && !loaded.isStoppedByFailure(stage.value) -> seekEngineTo(target)
                else -> pendingStart.value = start
            }
        }
    }

    /** Undo a long skip: back to [placeLeft]. Nothing happens when that is no longer on offer. */
    fun returnToPlaceLeft() {
        onPlayer {
            val place = placeLeft.value ?: return@onPlayer
            if (place.bookId == currentBookId) seekTo(place.positionMs)
            placeKeeper.forget()
        }
    }

    /** Play at [speed], clamped to 0.5–3.0, as this book's own rate. Only while the engine holds the book. */
    fun setSpeed(speed: Float) {
        onPlayer {
            if (engineBound.value) engine.setSpeed(speed.coerceIn(PLAYBACK_SPEED_MIN, PLAYBACK_SPEED_MAX))
        }
    }

    /** ±0.05 within 0.5–3.0, with no float drift. */
    fun stepSpeed(direction: SpeedStep) {
        onPlayer {
            setSpeed(stepPlaybackSpeed(speed.value, up = direction == SpeedStep.Faster))
        }
    }

    /** Back to the user's default rate; this book stops being an exception. */
    fun resetSpeed() {
        onPlayer {
            if (!engineBound.value) return@onPlayer
            scope.launch { engine.resetSpeed(playbackPreferences.getDefaultPlaybackSpeed()) }
        }
    }

    /** Boost by [boostDb] as this book's own. */
    fun setBoost(boostDb: Float) {
        onPlayer {
            if (engineBound.value) engine.setBoost(boostDb)
        }
    }

    /** Back to the user's default boost. */
    fun resetBoost() {
        onPlayer {
            if (!engineBound.value) return@onPlayer
            scope.launch { engine.resetBoost(playbackPreferences.getDefaultVolumeBoostDb()) }
        }
    }

    // ── Errors ───────────────────────────────────────────────────────────────────────────────────────

    /**
     * Retry a failed or unavailable book: re-probe the server when the cause is transport, then
     * re-prepare and play from where the listener left the book ([HeldBookResume.restart]). Held, revoked and
     * session-expired books are not retried here: their primary control leads elsewhere (Open Inbox, Close, Sign in).
     */
    fun retry() {
        onPlayer {
            loadedOrNull()?.let {
                retries.fromBar(it, heldBookResume.restart(it), heldBookResume.startOnPlay(it))
            }
        }
    }

    override fun retryServerFor(bookId: BookId) {
        onPlayer { retries.fromPage(bookId) }
    }

    /**
     * The book whose listen a failure broke off, until it sounds or is paused again: a Play of it goes on with that
     * listen. For a Play that reaches the player past this session, as a headset's does on Android.
     */
    val brokenOffBookId: BookId? get() = retries.brokenOff

    /**
     * Dismiss the error card: the bar never hides. A failed prepare returns to Restored;
     * an engine failure mid-play clears and pauses.
     */
    fun dismissError() {
        onPlayer {
            val current = stage.value ?: return@onPlayer
            retries.takenBack()
            when {
                current is SessionStage.Failed -> {
                    stage.value = SessionStage.Idle(current.bookId)
                }

                current is SessionStage.Engine && current.failure != null -> {
                    stage.value = current.copy(failure = null)
                    engine.clearError()
                    engine.pause()
                }

                engine.error.value != null -> {
                    engine.clearError()
                    engine.pause()
                }
            }
        }
    }

    /**
     * Nothing plays while the bar says it's broken. Once a failure surfaces, the engine is told to stop trying: a
     * pause, which every engine treats as the end of its own recovery (Media3's re-prepare, hls.js's retries, the
     * iOS engine's fresh prepare). Only Retry or an explicit Play starts it again; a Play from the pause a Dismiss
     * leaves prepares the book again. A network drop that interrupts a listen surfaces only after
     * [PLAYBACK_DROP_GRACE] (the derivation shows Reconnecting until then), so a short one recovers without an error. A
     * failure the session surfaced with no engine error behind it is kept on the stage, so the halt goes on saying
     * why. An engine heard playing again (an autoplay block lifted) is no longer halted.
     */
    private suspend fun haltSurfacedFailures() {
        state
            .map { current -> (current as? PlayerSessionState.Loaded)?.takeIf { it.isEngineBound } }
            .distinctUntilChanged()
            .collect { bound ->
                val current = stage.value
                if (bound == null || current !is SessionStage.Engine || current.bookId != bound.bookId) return@collect
                retries.phaseChanged(bound, wasListening = derivation.isListening)
                val playing = bound.phase == PlayerPhase.Playing || bound.phase == PlayerPhase.SleepFading
                if (bound.phase is PlayerPhase.Failed) {
                    engine.pause()
                    val ownFailure = bound.phase.error.takeIf { engine.error.value == null }
                    stage.value = current.copy(halted = true, failure = ownFailure ?: current.failure)
                } else if (playing && current.halted) {
                    stage.value = current.copy(halted = false, failure = null)
                }
            }
    }

    // ── Sleep ────────────────────────────────────────────────────────────────────────────────────────

    /** Start a timer. A duration takes any whole minutes from 1 to 720 (the custom stepper). */
    fun setSleepTimer(mode: SleepTimerMode) {
        onPlayer { sleep.set(mode) }
    }

    /** +5 / +10 / +15 (and the notification's +10). */
    fun extendSleepTimer(minutes: Int) {
        onPlayer { sleep.extend(minutes) }
    }

    /** Cancel the timer. During the fade this is "Keep listening": the fade stops and full volume returns. */
    fun cancelSleepTimer() {
        onPlayer { sleep.cancel() }
    }
}

/** When a book was started and when it was finished, either of which may be unknown. */
internal data class FinishDates(
    val finishedAtMs: Long?,
    val startedAtMs: Long?,
)

/**
 * What is loaded, as a command must see it. [PlayerSession.state] follows the stage a moment later, so a command given
 * right after another would act on the book as it was: Play right after Undo would resume the book Undo let go of.
 * Until [state] has caught up with this stage, the answer is what it is about to say.
 */
private fun SessionStage?.loadedBeside(state: PlayerSessionState): PlayerSessionState.Loaded? {
    val loaded = state as? PlayerSessionState.Loaded
    return when (this) {
        null -> {
            null
        }

        is SessionStage.Preparing -> {
            PlayerSessionState.Loaded(bookId, PlayerPhase.Preparing, isEngineBound = false)
        }

        is SessionStage.Idle -> {
            val hasCaughtUp = loaded?.bookId == bookId && !loaded.isEngineBound && loaded.phase != PlayerPhase.Preparing
            if (hasCaughtUp) loaded else PlayerSessionState.Loaded(bookId, PlayerPhase.Restored, isEngineBound = false)
        }

        is SessionStage.Engine, is SessionStage.Failed, is SessionStage.Gone -> {
            loaded
        }
    }
}

/** The stage a failed load leaves [bookId] in: a known reason the book can't play shows itself, so nothing failed. */
private fun unstarted(
    bookId: BookId,
    error: AppError,
    knownReason: AppError?,
): SessionStage = if (knownReason != null) SessionStage.Idle(bookId) else SessionStage.Failed(bookId, error)

/**
 * Whether Play of [bookId] resumes this loaded book, which the engine holds and which is neither finished nor
 * stopped by a failure ([stage] halted), rather than loading it again.
 */
internal fun PlayerSessionState.Loaded?.resumesOnPlay(
    bookId: BookId,
    stage: SessionStage?,
): Boolean =
    this != null &&
        this.bookId == bookId &&
        isEngineBound &&
        phase !is PlayerPhase.Finished &&
        phase !is PlayerPhase.Failed &&
        (stage as? SessionStage.Engine)?.halted != true

/**
 * Whether a failure has stopped this engine-bound book: it shows the failure, or a dismissed one halted it. Nothing
 * playable is behind it, so a seek is where Retry starts rather than an engine seek (#1743).
 */
private fun PlayerSessionState.Loaded.isStoppedByFailure(stage: SessionStage?): Boolean =
    phase is PlayerPhase.Failed || (stage as? SessionStage.Engine)?.halted == true
