package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.assistant.PlayedName
import com.calypsan.listenup.client.data.repository.LoadedBookRepositoryImpl
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeBookAvailability
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakeHomeRepository
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.test.fake.FakeLoadedBookStore
import com.calypsan.listenup.client.test.fake.FakeNetworkMonitor
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakePlaybackPreferences
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.fake.FakeServerReachability
import com.calypsan.listenup.core.error.ErrorBus
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** Three 100 s chapters in a 300 s book. */
internal val threeChapters =
    [
        Chapter(id = "c1", title = "One", duration = 100_000, startTime = 0),
        Chapter(id = "c2", title = "Two", duration = 100_000, startTime = 100_000),
        Chapter(id = "c3", title = "Three", duration = 100_000, startTime = 200_000),
    ]

/** A [PlayerSession] over fakes, with its own cancellable scope on the test scheduler. */
internal class PlayerSessionRig(
    testScope: TestScope,
    storedBookId: String? = null,
    offlineCopiesSupported: Boolean = true,
    /** A real dispatcher for the session instead of the test scheduler (a JVM thread-confinement spec). */
    playerContext: CoroutineContext? = null,
    /** A real repository (over an in-memory database) in place of the fake [positions]. */
    positionRepository: PlaybackPositionRepository? = null,
    /** The parts of a real tracker, asked for once [playerEngine] has made it. */
    playingParts: () -> PlayingParts = ::PlayingParts,
    partsOnRecord: PartsOnRecord = NoPartsOnRecord,
    val errorBus: ErrorBus = ErrorBus(),
    /** A real engine (say a [ManagedPlayerEngine] over fakes) in place of [engine], built on the rig's scope. */
    playerEngine: ((CoroutineScope) -> PlayerEngine)? = null,
) {
    /** Simulates a caller off the player's thread (sign-out's background scope); the test body is on it otherwise. */
    var offPlayerThread = false

    /** The session's wall clock, epoch ms. */
    var nowMs = 0L

    val scope =
        CoroutineScope(
            playerContext ?: (StandardTestDispatcher(testScope.testScheduler) + PlayerThreadCheck { !offPlayerThread }),
        )
    val engine = FakePlayerEngine()
    private val activeEngine: PlayerEngine = playerEngine?.invoke(scope) ?: engine
    val parts =
        playingParts().also { parts ->
            engine.onLoaded = { bookId -> parts.handOver(parts.prepared(bookId, parts.of(bookId))) }
        }
    val store = FakeLoadedBookStore(storedBookId)
    val books = FakeBookRepository()
    val positions = FakePlaybackPositionRepository()
    private val activePositions: PlaybackPositionRepository = positionRepository ?: positions
    val downloads = FakeDownloadRepository()
    val inbox = FakeInboxRepository()
    val network = FakeNetworkMonitor()
    val reachability = FakeServerReachability()
    val availability = FakeBookAvailability()
    val auth = FakeAuthSession()
    val preferences = FakePlaybackPreferences()
    val sleep = SleepTimerManager(scope, nowMillis = { 0L }, elapsedMillis = { testScope.testScheduler.currentTime })
    val home = FakeHomeRepository()
    val loadedBooks =
        LoadedBookRepositoryImpl(store, books, activePositions, home, activeEngine, parts, partsOnRecord)
    val session =
        PlayerSession(
            engine = activeEngine,
            loadedBooks = loadedBooks,
            bookRepository = books,
            downloadRepository = downloads,
            positionRepository = activePositions,
            availability = availability,
            inboxRepository = inbox,
            networkMonitor = network,
            serverReachability = reachability,
            authSession = auth,
            sleepTimer = sleep,
            playbackPreferences = preferences,
            parts = parts,
            errorBus = errorBus,
            offlineCopiesSupported = offlineCopiesSupported,
            scope = scope,
            nowMillis = { nowMs },
        )

    val whatPlays = WhatPlays(session, activePositions, partsOnRecord)
    val playedName = PlayedName(whatPlays, books)

    /** Put [id] in the local mirror: a live row, its detail and its chapters. The engine prepares the same. */
    fun withBook(
        id: String,
        chapters: List<Chapter> = threeChapters,
        durationMs: Long = 300_000,
    ) {
        books.setBooks(books.currentBooks() + TestData.bookListItem(id = id, duration = durationMs))
        books.setBookDetail(TestData.bookDetail(id = id, duration = durationMs))
        books.setChapters(id, chapters)
        engine.preparedChapters = chapters
        engine.preparedDurationMs = durationMs
    }

    val loaded: PlayerSessionState.Loaded get() = session.state.value as PlayerSessionState.Loaded

    fun close() = scope.cancel()
}
