package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.PreparePurpose
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.datetime.TimeZone

private const val BOOK_MS = 7_200_000L

/** Where the listener is in A when they jump, and the place B keeps. */
internal const val PLACE_IN_A = 3_500_000L
internal const val PLACE_IN_B = 1_000_000L

/** The place in B the listener picks out of their history, and how far they get before Undo. */
internal const val JUMPED_TO = 5_000_000L
internal const val GOT_TO = 5_004_000L
internal const val LATER_JUMP_TO = 2_500_000L

/** Further on in the book, where another device got to. */
internal const val PLACE_ON_TABLET = 1_900_000L

/** When another device last played a book that nothing here can be newer than. */
internal const val NEWEST = Long.MAX_VALUE / 2

private val REFUSED = AppResult.Failure(PlaybackError.ConnectionLost())

private val bookA = BookId("book-a")
private val bookB = BookId("book-b")
private val bookC = BookId("book-c")

/** The server: it can be held up before it answers, and knows [places] this device may not. */
internal class HeldServer(
    private val answers: PlaybackPrepareRepository = testPlaybackPrepareRepository("af-a", "af-b", "af-c"),
) : PlaybackPrepareRepository by answers {
    val places = mutableMapOf<BookId, PlaybackPositionSyncPayload>()
    private var held: CompletableDeferred<Unit>? = null

    /** Whether it can't be reached to prepare a book. */
    var fails = false

    fun hold() {
        held = CompletableDeferred()
    }

    fun release() {
        held?.complete(Unit)
        held = null
    }

    override suspend fun prepare(
        bookId: BookId,
        forceTranscode: Boolean,
        purpose: PreparePurpose,
    ): AppResult<PreparedPlayback> {
        held?.await()
        if (fails) return AppResult.Failure(PlaybackError.ConnectionLost())
        return answers.prepare(bookId, forceTranscode, purpose).map { it.copy(resumePosition = places[bookId]) }
    }

    override suspend fun getPosition(bookId: BookId): AppResult<PlaybackPositionSyncPayload?> =
        AppResult.Success(places[bookId])
}

internal fun serverPlace(
    positionMs: Long,
    lastPlayedAt: Long,
    finishedAt: Long? = null,
    entryId: ReadingOrderEntryId? = null,
) = PlaybackPositionSyncPayload(
    id = "p",
    bookId = bookB.value,
    positionMs = positionMs,
    lastPlayedAt = lastPlayedAt,
    finished = finishedAt != null,
    playbackSpeed = 1f,
    currentChapterId = null,
    finishedAt = finishedAt,
    readingOrderEntryId = entryId?.value,
    revision = 1L,
    updatedAt = lastPlayedAt,
    createdAt = 1L,
    deletedAt = null,
)

internal fun jumpSpec(
    serviceSaves: Boolean = false,
    autoRewinds: Boolean = false,
    inBrowser: Boolean = false,
    keepsHistory: Boolean = false,
    block: suspend JumpRig.() -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
    try {
        seedBooks(db)
        withRig(
            db = db,
            serviceSaves = serviceSaves,
            autoRewinds = autoRewinds,
            inBrowser = inBrowser,
            keepsHistory = keepsHistory,
            block = block,
        )
    } finally {
        db.close()
    }
}

internal suspend fun seedBooks(db: ListenUpDatabase) =
    [bookA, bookB, bookC].forEach { seedPlayableBook(db, it, it.value.replace("book-", "af-")) }

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun TestScope.withRig(
    db: ListenUpDatabase,
    serviceSaves: Boolean = false,
    autoRewinds: Boolean = false,
    inBrowser: Boolean = false,
    keepsHistory: Boolean = false,
    block: suspend JumpRig.() -> Unit,
) {
    val rig =
        JumpRig(
            testScope = this,
            db = db,
            serviceSaves = serviceSaves,
            autoRewinds = autoRewinds,
            inBrowser = inBrowser,
            keepsHistory = keepsHistory,
        )
    try {
        [bookA, bookB, bookC].forEach { rig.session.withBook(it.value, durationMs = BOOK_MS) }
        runCurrent()
        rig.block()
    } finally {
        rig.session.close()
        // Whoever closes the database next finds nobody still using it.
        withContext(NonCancellable) {
            rig.session.scope.coroutineContext.job
                .cancelAndJoin()
        }
    }
}

/** The browser's gate, as `HtmlAudioStartGate` has it: the element is emptied at once, and is back at 0. */
private class BrowserStartGate(
    private val player: FakePlayer,
) : PlaybackStartGate {
    override fun prime() {
        player.advancePosition(0L)
        player.emitState(PlaybackState.Buffering)
    }

    override fun withdraw() = release()

    override fun release() = player.releasePlayer()
}

/** Android's controller: it gives the player its queue, and hears what became of it as it hears everything else. */
private class ServicePlayerController(
    private val player: FakePlayer,
    private val manager: PlaybackManagerImpl,
    private val give: (audioId: Long) -> Unit,
    private val land: suspend (queue: suspend () -> Unit) -> Unit,
) : PlaybackController by AudioPlayerController(player, manager) {
    override fun stop() = player.releasePlayer()

    override suspend fun startPlayback(prepareResult: PlaybackManager.PrepareResult) =
        land {
            prepareResult.audioId?.let(give)
            // A pause that takes is heard of before the next start is.
            yield()
            player.load([])
            player.setSpeed(prepareResult.resumeSpeed)
            manager.updateSpeed(prepareResult.resumeSpeed)
            player.seekTo(prepareResult.resumePositionMs)
            player.play()
        }
}

/**
 * The web and desktop wiring, where the manager drives the player itself and saves every pause it reports; with
 * [serviceSaves] it saves none of them, as on Android, where the playback service does. [inBrowser] a load empties the
 * player before the server is asked, to spend the tap. What was heard is recorded only when it [keepsHistory].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class JumpRig(
    val testScope: TestScope,
    val db: ListenUpDatabase,
    serviceSaves: Boolean = false,
    autoRewinds: Boolean = false,
    inBrowser: Boolean = false,
    keepsHistory: Boolean = false,
) {
    val player = FakePlayer()
    val support = FakeServerSupport()
    private val storedPositions =
        PlaybackPositionRepositoryImpl(
            dao = db.playbackPositionDao(),
            partMarks = partMarksOnSave(db),
            transactionRunner = RoomTransactionRunner(db),
            pendingQueue =
                PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) }),
            authSession = FakeAuthSession(userId = "u1"),
            serverSupport = support,
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
            saveDispatcher = testScope.ownDispatcher,
        )

    /** Whether marking a book as finished can't be saved. */
    var refusesFinishes = false

    /** Whether starting a book over from its page can't be saved. */
    var refusesStartsOver = false

    /** Every place and setting the player saved, in order. */
    val saves = mutableListOf<PlaybackUpdate>()
    val positions: PlaybackPositionRepository =
        object : PlaybackPositionRepository by storedPositions {
            override suspend fun savePlaybackState(
                bookId: BookId,
                update: PlaybackUpdate,
            ): AppResult<Unit> {
                if (update is PlaybackUpdate.FinishedByParts && refusesFinishes) {
                    return AppResult.Failure(PlaybackError.ConnectionLost())
                }
                saves += update
                return storedPositions.savePlaybackState(bookId, update)
            }

            override suspend fun restartBook(bookId: BookId): AppResult<Unit> =
                if (refusesStartsOver) REFUSED else storedPositions.restartBook(bookId)

            override suspend fun discardProgress(bookId: BookId): AppResult<Unit> =
                if (refusesStartsOver) REFUSED else storedPositions.discardProgress(bookId)

            override suspend fun markComplete(
                bookId: BookId,
                startedAt: Long?,
                finishedAt: Long?,
            ): AppResult<Unit> = savePlaybackState(bookId, PlaybackUpdate.MarkComplete(startedAt, finishedAt))
        }

    val errorBus = ErrorBus()
    val server = HeldServer()

    /** When set, the player can't be given a book before this completes: Android's controller is still connecting. */
    var playerIsReached: CompletableDeferred<Unit>? = null

    /** Whether Android's controller gives up connecting: it says so, and the player is given nothing. */
    var isPlayerOutOfReach = false

    /** The time, which only [heard] and [idle] move. */
    private var clockMs = 1_000_000L
    private val recorder =
        ListeningEventRecorder(
            listeningEventDao = db.listeningEventDao(),
            tentativeSpanDao = db.tentativeSpanDao(),
            transactionRunner = RoomTransactionRunner(db),
            enqueue = { _, _, _ -> },
            currentUserId = { "u1" },
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
            clock =
                object : Clock {
                    override fun now(): Instant = Instant.fromEpochMilliseconds(clockMs)
                },
            timeZone = { TimeZone.UTC },
        ).takeIf { keepsHistory }
    lateinit var tracker: ProgressTracker
    lateinit var manager: PlaybackManagerImpl
    private lateinit var controller: PlaybackController
    val session =
        PlayerSessionRig(
            testScope = testScope,
            playerEngine = { scope ->
                tracker =
                    ProgressTracker(
                        downloadRepository = FakeDownloadRepository(),
                        positionRepository = positions,
                        scope = scope,
                        errorBus = errorBus,
                        nowMillis = { clockMs },
                        saveDispatcher = scope.ownDispatcher,
                    )
                manager =
                    realPlaybackManager(
                        db = db,
                        tracker = tracker,
                        scope = scope,
                        persistTransitionsViaReporter = !serviceSaves,
                        prepareRepository = server,
                        autoRewinds = autoRewinds,
                        nowMillis = { clockMs },
                        recorder = recorder,
                        onReporter = { if (serviceSaves) rewindsPlayer(it) },
                    )
                controller =
                    if (serviceSaves) {
                        ServicePlayerController(player, manager, ::sessionGives, ::sessionGets)
                    } else {
                        AudioPlayerController(player, manager)
                    }
                ManagedPlayerEngine(
                    playbackManager = manager,
                    playbackController =
                        reachedLate(controller),
                    startGate = if (inBrowser) BrowserStartGate(player) else NoPlaybackStartGate,
                    progressTracker = tracker,
                    outputRoute = NoOutputRoute,
                    scope = scope,
                )
            },
            positionRepository = positions,
            playingParts = { tracker.parts },
            errorBus = errorBus,
            partsOnRecord = realPartsOnRecord(db),
        ).also { it.nowMs = clockMs }
    val jump =
        PlaceJump(
            session = session.session,
            progressTracker = tracker,
            positions = positions,
            server = server,
            support = support,
            books = session.books,
            authSession = session.auth,
            partsOnRecord = realPartsOnRecord(db),
        )

    init {
        if (serviceSaves) {
            val _ = session.scope.launch { player.state.collect(::appHears) }
            val _ = session.scope.launch { player.positionMs.collect(manager::updatePosition) }
        }
    }

    /** Signing out closes the book and clears the library; then another person signs in. */
    suspend fun changeListener() {
        session.session.closeBook()
        testScope.runCurrent()
        db.playbackPositionDao().deleteAll()
        session.auth.authState.value = AuthState.Authenticated(UserId("u2"), SessionId("s2"))
        testScope.runCurrent()
    }

    private fun reachedLate(controller: PlaybackController): PlaybackController =
        object : PlaybackController by controller {
            override suspend fun startPlayback(prepareResult: PlaybackManager.PrepareResult) {
                playerIsReached?.await()
                if (isPlayerOutOfReach) return manager.reportError(PlaybackError.CouldNotStart())
                controller.startPlayback(prepareResult)
            }
        }

    private var isServiceUp = false
    private var callsSettled = 0

    /** Whether an offer of [undo] still stands, each time this is asked. */
    fun standing(undo: JumpUndo): () -> Boolean {
        val spent = session.scope.launch { undo.awaitSpent() }
        return {
            testScope.runCurrent()
            spent.isActive
        }
    }

    /** [bookId] plays, and has got to [positionMs]. */
    fun playing(
        bookId: BookId,
        positionMs: Long,
    ) {
        session.session.playBook(bookId, null)
        testScope.runCurrent()
        player.advancePosition(positionMs)
        testScope.runCurrent()
        // Its load is over, so a seek that follows is one of its own to [settle].
        callsSettled = player.calls.size
    }

    private val playheadMs: Long get() = session.session.positionMs.value

    /** The loaded book plays on for [ms]. */
    fun heard(ms: Long) {
        idle(ms)
        player.advancePosition(player.positionMs.value + ms)
        testScope.runCurrent()
        if (isServiceUp && player.state.value == PlaybackState.Playing) {
            tracker.onPositionUpdate(checkNotNull(session.session.currentBookId), player.positionMs.value, speed = 1f)
        }
        testScope.runCurrent()
    }

    /** Android's playback service comes up, which reports each start, stop and end of the player, and a place as it plays. */
    fun startService() {
        isServiceUp = true
        val _ = session.scope.launch { manager.playing.collect(::serviceReports) }
        val _ =
            session.scope.launch {
                player.state.filter { it == PlaybackState.Ended }.collect {
                    val bookId = manager.currentBookId.value ?: return@collect
                    tracker.onBookFinished(bookId, player.positionMs.value, BOOK_MS)
                }
            }
        val _ = session.scope.launch { player.positionMs.collect { stopsAtTheEndOfThePart() } }
        val _ = session.scope.launch { player.positionMs.collect(::movedAtRest) }
    }

    /** Whether Android's session is slow to answer: the app has sent the player its queue, and [queueLands] later. */
    var isQueueLate = false
    private var lateQueue: (suspend () -> Unit)? = null

    private suspend fun sessionGets(queue: suspend () -> Unit) = if (isQueueLate) lateQueue = queue else queue()

    suspend fun queueLands() {
        checkNotNull(lateQueue).invoke()
        testScope.runCurrent()
    }

    /** Android's session answers with a new queue. What sounds under another name is paused first, and says so at once. */
    private fun sessionGives(audioId: Long) =
        tracker.parts.handOver(audioId) {
            if (player.state.value == PlaybackState.Playing) {
                player.pause()
                appHears(PlaybackState.Paused)
                serviceReports(isPlaying = false)
            }
        }

    /** The part the service takes the audio for, or null for the book itself. */
    val soundsAs: PlayingPart? get() = manager.currentBookId.value?.let(tracker.parts::heldAs)

    /** Android's service stops the player at the end of the part, whatever the app shows. */
    private fun stopsAtTheEndOfThePart() {
        val part = soundsAs?.takeIf { it.isAtEnd(player.positionMs.value) } ?: return
        if (player.state.value != PlaybackState.Playing) return
        player.pause()
        player.seekTo(part.stopMs)
    }

    private var wasAtTheEnd = false

    /** Android's service says when a paused player was moved to the end of the part, or away from it. */
    private fun movedAtRest(positionMs: Long) {
        val part = soundsAs
        val isAtTheEnd = part?.isAtEnd(positionMs) == true
        if (part != null && player.state.value == PlaybackState.Paused && isAtTheEnd != wasAtTheEnd) {
            tracker.onSeek(part.bookId, positionMs, speed = 1f, durationMs = BOOK_MS)
        }
        wasAtTheEnd = isAtTheEnd
    }

    /** A headset, the lock screen or a car says Play. It reaches the player itself, through the session's own rule. */
    fun headsetPlays() {
        soundsAs
            ?.startsOverAt(player.positionMs.value, hasEnded = player.state.value == PlaybackState.Ended)
            ?.let(player::seekTo)
        player.play()
        testScope.runCurrent()
        // The service tells the app the place a moment later, and as it plays.
        manager.updatePosition(player.positionMs.value)
        testScope.runCurrent()
    }

    /** A car or the Assistant picks [bookId], which the service prepares and starts past the app's own session. */
    suspend fun carPicks(bookId: BookId) {
        val prepared =
            manager
                .prepareForPlayback(bookId, PlaybackStart.Resume)
                .shouldBeInstanceOf<AppResult.Success<PlaybackManager.PrepareResult>>()
                .data
        manager.activateBook(bookId)
        controller.startPlayback(prepared)
        testScope.runCurrent()
    }

    /** A headset, the lock screen or a car says Pause. */
    fun headsetPauses() {
        player.pause()
        testScope.runCurrent()
    }

    private fun rewindsPlayer(reporter: PlaybackProgressReporter) {
        reporter.onAutoRewindSeek = { rewindMs ->
            val bookId = checkNotNull(manager.currentBookId.value)
            player.seekTo(reporter.withinPart(bookId, player.positionMs.value - rewindMs))
        }
    }

    /** What Android's app hears from the player's session, whoever asked for it. */
    private fun appHears(state: PlaybackState) {
        if (state is PlaybackState.Error) manager.reportError(state.error) else manager.setPlaybackState(state)
        manager.setBuffering(state == PlaybackState.Buffering)
        manager.setPlaying(state == PlaybackState.Playing)
    }

    private var wasPlaying: Boolean? = null

    private fun serviceReports(isPlaying: Boolean) {
        if (!isServiceUp || isPlaying == wasPlaying) return
        wasPlaying = isPlaying
        val bookId = manager.currentBookId.value ?: return
        val positionMs = player.positionMs.value
        if (isPlaying) {
            tracker.onPlaybackStarted(bookId, positionMs, speed = 1f, durationMs = BOOK_MS)
        } else {
            tracker.onPlaybackPaused(bookId, positionMs, speed = 1f, durationMs = BOOK_MS)
        }
    }

    /**
     * The stream breaks where Android's player is, in the last second of the book, and the service ends [part] there:
     * the player is silent already, so it moves it to the end and says where it is.
     */
    suspend fun streamBreaksAtTheEndOf(part: PlayingPart) {
        val brokeAtMs = playheadMs
        player.emitState(PlaybackState.Paused)
        testScope.runCurrent()
        tracker.savePositionNow(part.bookId, brokeAtMs, durationMs = 0L)
        manager.updatePosition(part.stopMs)
        tracker.onBookFinished(part.bookId, brokeAtMs, BOOK_MS)
        testScope.runCurrent()
    }

    /** What was asked of the player so far has happened. Media3 stops for a moment at a seek, and the service says so. */
    fun settle() {
        testScope.runCurrent()
        val asked = player.calls.drop(callsSettled)
        callsSettled = player.calls.size
        val isSeek = asked.any { it is FakePlayer.Call.SeekTo } && asked.none { it is FakePlayer.Call.Load }
        if (isServiceUp && isSeek && manager.playing.value) serviceWaitsForAudio()
        testScope.runCurrent()
    }

    /** Android's player runs out of audio and gets more, and the service says so. */
    fun waitForAudio() {
        serviceWaitsForAudio()
        testScope.runCurrent()
    }

    private fun serviceWaitsForAudio() {
        val bookId = checkNotNull(session.session.currentBookId)
        tracker.onPositionUpdate(bookId, playheadMs, speed = 1f)
        tracker.onPlaybackWentOn(bookId, playheadMs, speed = 1f, durationMs = BOOK_MS)
    }

    /** The listener pauses the book that plays. */
    fun pause() {
        session.session.playPause()
        testScope.runCurrent()
        manager.playing.value shouldBe false
    }

    /** [ms] go by, with nothing playing unless [heard] says so. */
    fun idle(ms: Long) {
        clockMs += ms
        session.nowMs = clockMs
    }

    /** What a screen that offers [undo] is told, once it is. */
    fun playsFrom(undo: JumpUndo): Deferred<Boolean> = session.scope.async { undo.awaitPlaying() }

    /** The place of [bookId] waiting to go to the server. */
    suspend fun queued(bookId: BookId): RecordPositionRequest =
        db
            .pendingOperationV2Dao()
            .observePending()
            .first()
            .single { it.entityId == bookId.value }
            .let { contractJson.decodeFromString(RecordPositionRequest.serializer(), it.payload) }

    /** [bookId] plays from its place and is paused a minute on: the pause must be saved. */
    suspend fun savesAgain(bookId: BookId) {
        val target = place(bookId).positionMs + 60_000
        playing(bookId, target)
        session.session.playPause()
        testScope.runCurrent()
        place(bookId).positionMs shouldBe target
    }

    suspend fun savePlace(
        bookId: BookId,
        positionMs: Long,
        finishedAt: Long? = null,
        startedAt: Long = 1_000L,
        lastPlayedAt: Long = 3_000L,
        entryId: ReadingOrderEntryId? = null,
    ) = db.playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = bookId,
            positionMs = positionMs,
            playbackSpeed = 1f,
            hasCustomSpeed = false,
            updatedAt = 3_000L,
            syncedAt = 3_000L,
            lastPlayedAt = lastPlayedAt,
            isFinished = finishedAt != null,
            finishedAt = finishedAt,
            startedAt = startedAt,
            readingOrderEntryId = entryId?.value,
        ),
    )

    suspend fun place(bookId: BookId): PlaybackPositionEntity =
        db.playbackPositionDao().getLive(bookId).shouldNotBeNull()
}
