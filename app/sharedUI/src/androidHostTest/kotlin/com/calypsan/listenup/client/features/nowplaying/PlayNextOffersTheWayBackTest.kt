package com.calypsan.listenup.client.features.nowplaying

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.StandingOffer
import com.calypsan.listenup.client.design.components.StandingOfferArea
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.features.documentviewer.DocumentViewerScreen
import com.calypsan.listenup.client.features.documentviewer.READER_LISTENING_PANE_TAG
import com.calypsan.listenup.client.features.nowplaying.morph.LocalPlayerMorph
import com.calypsan.listenup.client.features.nowplaying.morph.rememberPlayerMorph
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.playback.ChapterInfo
import com.calypsan.listenup.client.playback.EngineLoad
import com.calypsan.listenup.client.playback.EnginePhase
import com.calypsan.listenup.client.playback.PlaybackStart
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.ServerConversion
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import com.calypsan.listenup.client.testing.AppGraph
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.core.BookId
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val MINUTE_MS = 60_000L
private const val BOOK_MS = 600 * MINUTE_MS
private const val WAIT_MS = 15_000L
private const val TICK_MS = 50L

/** Where the listener is in the book of each story: outside the story. */
private const val PLACE_MS = 5 * MINUTE_MS

/**
 * Play next, on both end cards, takes the listener to a story whose book they were somewhere else in. The player that
 * the button is on offers the way back, and the place is what it was once they take it.
 *
 * Runs the app's own graph, storage included. Only the audio and the server are made up.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Windows.PHONE)
@RunWith(RobolectricTestRunner::class)
class PlayNextOffersTheWayBackTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val messages = SnackbarHostState()
    private val standing = StandingOffer()
    private val nowhere = PlayerNavigation({}, { _, _, _ -> }, {}, {})
    private var isReading by mutableStateOf(false)
    private val engine = PlayingEngine()
    private val graph: AppGraph =
        AppGraph(
            module {
                single<PlayerEngine> { engine }
                single<ServerReachability> { WithinReach }
                single<PlaybackPrepareRepository> {
                    mock { everySuspend { getPosition(any()) } returns AppResult.Failure(TransportError.NetworkUnavailable()) }
                }
            },
        )
    private val positions: PlaybackPositionRepository get() = graph.koin.get()
    private lateinit var player: PlayerViewModel
    private lateinit var parts: PlayingPartViewModel

    @Before
    fun start() {
        graph.start()
        engine.tracker = graph.koin.get()
        // The first read makes the database.
        placeIn("harbour") shouldBe null
        val path = ApplicationProvider.getApplicationContext<Context>().getDatabasePath("listenup.db").path
        BundledSQLiteDriver().open(path).use { it.fillLibrary() }
        // The end card says who else finished the book, so it waits to know who is listening.
        runBlocking { graph.koin.get<AuthSession>().saveAuthTokens(AccessToken("a"), RefreshToken("r"), "session", "me") }
        player = graph.koin.get()
        parts = graph.koin.get()
    }

    @After
    fun stop() {
        graph.stop()
    }

    private fun placeIn(bookId: String): Long? = runBlocking { (positions.get(BookId(bookId)) as AppResult.Success).data?.positionMs }

    /** Plays something by [start], with the player open: it opens once there is a book to show. */
    private fun listen(start: () -> Unit) {
        composeRule.showForPicture(isDark = false) { App() }
        composeRule.runOnIdle(start)
        waitUntil("something plays") { player.uiState.value is PlayerUiState.Loaded && engine.phase.value == EnginePhase.PLAYING }
        composeRule.runOnIdle { player.expand() }
        waitUntil("the player is open") { isPlayerOpen() }
    }

    /** The app around the player: the page under it, and its two snackbars. */
    @Composable
    private fun App() {
        var bar by remember { mutableStateOf(0.dp) }
        CompositionLocalProvider(
            LocalNowPlayingInsets provides WindowInsets(bottom = bar),
            LocalSnackbarHostState provides messages,
            LocalStandingOffer provides standing,
            LocalPlayerMorph provides rememberPlayerMorph(player),
            LocalPlayerPart provides rememberPlayerPart(parts),
        ) {
            Box(Modifier.fillMaxSize()) {
                StandingOfferArea(isShellUp = false, isAllowed = !isReading) {
                    if (isReading) DocumentViewerScreen("/no/such.pdf", "The Fen Atlas", onBack = {}, playerNavigation = nowhere)
                }
                NowPlayingHost(
                    isShellShowing = false,
                    isReaderShowing = isReading,
                    snackbarHostState = messages,
                    onNavigateToSeries = {},
                    onNavigateToContributor = {},
                    navigation = nowhere,
                    viewModel = player,
                    parts = parts,
                    onBarFootprintChanged = { bar = it },
                )
            }
        }
    }

    private fun waitFor(text: String) =
        waitUntil("\"$text\" shows") { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntil(
        what: String,
        condition: () -> Boolean,
    ) = composeRule.waitUntil(what, WAIT_MS) {
        // The player waits on the system's clock, which stands still in a test unless it is moved.
        shadowOf(Looper.getMainLooper()).idleFor(TICK_MS, TimeUnit.MILLISECONDS)
        // What plays moves on for as long as it does: whoever starts to listen late, on a slow machine, still hears it.
        engine.tick()
        condition()
    }

    private fun playNext() {
        waitFor("Play next")
        val button = composeRule.onNodeWithText("Play next")
        if (!button.isDisplayed()) button.performScrollTo()
        button.performClick()
    }

    /** The story plays, over the place in its book: only then is the way back offered. */
    private fun hear(bookId: String) {
        waitUntil("$bookId plays") { engine.loadedBookId.value?.value == bookId }
        waitUntil("the place in $bookId is lost") { placeIn(bookId) != PLACE_MS }
    }

    private fun undos() = composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size

    private fun isPlayerOpen() = composeRule.onAllNodesWithContentDescription("Collapse player").fetchSemanticsNodes().isNotEmpty()

    private fun closePlayer() {
        composeRule.runOnIdle { player.collapse() }
        waitUntil("the player has gone") { !isPlayerOpen() }
        composeRule.waitForIdle()
    }

    private fun picture(name: String) {
        System.getenv("LU_SNAPSHOT_DIR")?.ifBlank { null }?.let { composeRule.savePicture(File(it, "$name.png")) }
    }

    /** The reader takes the player's place, with a player of its own beside the page. */
    private fun read() {
        closePlayer()
        composeRule.runOnIdle { isReading = true }
        waitUntil("the player is beside the page") { isPaneUp() }
    }

    private fun isPaneUp() = composeRule.onAllNodesWithTag(READER_LISTENING_PANE_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun wholeBookEnds(isInReader: Boolean = false) {
        listen { player.playBook(BookId("lantern")) }
        if (isInReader) read()
        composeRule.runOnIdle { engine.end() }
        playNext()
        hear("harbour")
        waitFor("Undo")
    }

    private fun storyEnds(isInReader: Boolean = false) {
        listen { graph.koin.get<PartStarterViewModel>().play("bell", askFirst = false) }
        if (isInReader) read()
        composeRule.runOnIdle { engine.seekTo(4 * BOOK_MS / 10) }
        playNext()
        hear("mill")
        waitFor("Undo")
    }

    /** The offer is there once, and taking it puts the place in [bookId] back. */
    private fun undoPutsThePlaceBack(bookId: String) {
        val isOpen = player.expanded.value
        composeRule.onAllNodesWithText("Undo").assertCountEquals(1)
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        waitUntil("the place in $bookId is back") { placeIn(bookId) == PLACE_MS }
        composeRule.onNodeWithText("Undo").assertDoesNotExist()
        player.expanded.value shouldBe isOpen
    }

    @Test
    fun `from the end of a whole book`() {
        wholeBookEnds()
        picture("40-undo-in-the-player-phone")
        undoPutsThePlaceBack("harbour")
        // The end card again, as before Play next.
        waitFor("Play next")
        picture("42-after-undo-from-a-book")
    }

    @Test
    fun `from the end of a story`() {
        storyEnds()
        undoPutsThePlaceBack("mill")
        waitFor("The Drowned Bell")
        // Nothing plays: the story that had ended is ready to play again.
        composeRule.onNodeWithContentDescription("Play").assertIsDisplayed()
        engine.loadedBookId.value shouldBe null
        picture("43-after-undo-from-a-story")
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `from the end of a whole book on a tablet`() {
        wholeBookEnds()
        picture("41-undo-in-the-player-tablet")
        undoPutsThePlaceBack("harbour")
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `from the end of a whole book beside a document`() {
        wholeBookEnds(isInReader = true)
        picture("44-undo-in-the-reader-tablet")
        undoPutsThePlaceBack("harbour")
        waitFor("Play next")
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `from the end of a story beside a document`() {
        storyEnds(isInReader = true)
        undoPutsThePlaceBack("mill")
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `leaving the document leaves the offer on the page below, and taking it there works as well`() {
        wholeBookEnds(isInReader = true)
        composeRule.runOnIdle { isReading = false }
        waitUntil("the document has gone") { !isPaneUp() }
        composeRule.waitForIdle()
        undoPutsThePlaceBack("harbour")
    }

    @Test
    fun `closing the player leaves the offer on the page below, and taking it there works as well`() {
        wholeBookEnds()
        closePlayer()
        composeRule
            .onAllNodesWithText("Undo")
            .assertCountEquals(1)
            .onFirst()
            .assertIsDisplayed()
            .performClick()
        waitUntil("the place is back") { placeIn("harbour") == PLACE_MS }
    }

    @Test
    fun `an offer closed in the player is not made again when the player closes`() {
        wholeBookEnds()
        composeRule.onNodeWithContentDescription("Dismiss").performClick()
        waitUntil("the offer has gone") { undos() == 0 }
        closePlayer()
        composeRule.onNodeWithText("Undo").assertDoesNotExist()
    }
}

/** Three books in one order: a whole one, then a story of each of the others, whose reader is elsewhere in both. */
private fun SQLiteConnection.fillLibrary() {
    // The app writes too, as it starts. Each waits for the other, and this is one short write.
    execSQL("PRAGMA busy_timeout = $WAIT_MS")
    execSQL("BEGIN IMMEDIATE")
    val now = System.currentTimeMillis()
    val earlier = now - 90 * MINUTE_MS
    insert("series", "id" to "fen", "name" to "The Fen Books", "revision" to 1, "createdAt" to earlier, "updatedAt" to earlier)
    mapOf("lantern" to "The Lantern Room", "harbour" to "Harbour Tales", "mill" to "Tales from the Mill")
        .entries
        .forEachIndexed { index, [id, title] ->
            insert(
                "books",
                "id" to id,
                "libraryId" to "library",
                "folderId" to "folder",
                "title" to title,
                "totalDuration" to BOOK_MS,
                "abridged" to 0,
                "revision" to 1,
                "hasScanWarning" to 0,
                "createdAt" to earlier,
                "updatedAt" to earlier,
            )
            insert("book_series", "bookId" to id, "seriesId" to "fen", "sequence" to index + 1.0)
            repeat(10) { number ->
                insert(
                    "chapters",
                    "id" to "$id-$number",
                    "bookId" to id,
                    "title" to "Tale ${number + 1}",
                    "duration" to BOOK_MS / 10,
                    "startTime" to number * BOOK_MS / 10,
                )
            }
        }
    // The first is finished, so what comes after a story is the next story.
    ["lantern", "harbour", "mill"].forEach { id ->
        val isFinished = id == "lantern"
        insert(
            "playback_positions",
            "bookId" to id,
            "positionMs" to if (isFinished) BOOK_MS else PLACE_MS,
            "playbackSpeed" to 1.0,
            "hasCustomSpeed" to 0,
            "volumeBoostDb" to 0.0,
            "hasCustomBoost" to 0,
            "updatedAt" to earlier,
            "syncedAt" to earlier,
            "lastPlayedAt" to earlier,
            "startedAt" to earlier,
            "isFinished" to if (isFinished) 1 else 0,
            "revision" to 1,
        )
    }
    insert(
        "reading_orders",
        "id" to "order",
        "seriesId" to "fen",
        "name" to "Tide Order",
        "createdBy" to "someone",
        "revision" to 1,
        "createdAt" to earlier,
        "updatedAt" to earlier,
    )
    insert(
        "reading_order_follows",
        "id" to "me:fen",
        "seriesId" to "fen",
        "choice" to "ORDER",
        "readingOrderId" to "order",
        "revision" to 1,
        "createdAt" to earlier,
        "updatedAt" to earlier,
    )
    insert(
        "reading_order_books",
        "readingOrderId" to "order",
        "bookId" to "lantern",
        "syncId" to "first",
        "position" to 0,
        "revision" to 1,
        "createdAt" to earlier,
    )
    ["bell" to "harbour", "wheel" to "mill"].forEachIndexed { index, [id, bookId] ->
        insert(
            "reading_order_parts",
            "id" to id,
            "readingOrderId" to "order",
            "bookId" to bookId,
            "position" to index + 1,
            "name" to if (id == "bell") "The Drowned Bell" else "The Miller's Wheel",
            "firstNumber" to 3,
            "firstTitle" to "Tale 3",
            "firstStartMs" to 2 * BOOK_MS / 10,
            "lastNumber" to 4,
            "lastTitle" to "Tale 4",
            "lastStartMs" to 3 * BOOK_MS / 10,
            "endMs" to 4 * BOOK_MS / 10,
            "chaptersLost" to 0,
            "revision" to 1,
            "createdAt" to earlier,
        )
    }
    execSQL("COMMIT")
}

private fun SQLiteConnection.insert(
    table: String,
    vararg values: Pair<String, Any>,
) {
    val columns = values.joinToString { it.first }
    val row = values.joinToString { [_, value] -> if (value is String) "'${value.replace("'", "''")}'" else "$value" }
    execSQL("INSERT INTO $table ($columns) VALUES ($row)")
}

/** The server answers, as far as the player can tell: the books aren't on the device. */
private object WithinReach : ServerReachability {
    override val state = MutableStateFlow<Reachability>(Reachability.Reachable)
    override val regained = emptyFlow<Unit>()

    override suspend fun retry() = Unit
}

/** Plays a book the moment it is asked to, from its place or the start of the story. */
private class PlayingEngine : PlayerEngine {
    lateinit var tracker: ProgressTracker

    override val loadedBookId = MutableStateFlow<BookId?>(null)
    override val phase = MutableStateFlow(EnginePhase.IDLE)
    override val positionMs = MutableStateFlow(0L)
    override val durationMs = MutableStateFlow(0L)
    override val speed = MutableStateFlow(1f)
    override val boostDb = MutableStateFlow(0f)
    override val chapters = MutableStateFlow<List<Chapter>>([])
    override val currentChapter = MutableStateFlow<ChapterInfo?>(null)
    override val timeline = MutableStateFlow<PlaybackTimeline?>(null)
    override val outputDeviceName = MutableStateFlow<String?>(null)
    override val error = MutableStateFlow<AppError?>(null)

    override fun beginLoad(bookId: BookId) = Unit

    override suspend fun load(
        bookId: BookId,
        start: PlaybackStart,
    ): AppResult<EngineLoad> {
        val parts = tracker.parts
        val part = parts.of(bookId)
        parts.handOver(parts.prepared(bookId, part))
        durationMs.value = BOOK_MS
        chapters.value =
            List(10) { number ->
                Chapter("${bookId.value}-$number", "Tale ${number + 1}", BOOK_MS / 10, number * BOOK_MS / 10)
            }
        seekTo((start as? PlaybackStart.At)?.positionMs ?: part?.startMs ?: 0L)
        loadedBookId.value = bookId
        phase.value = EnginePhase.PLAYING
        tracker.onPlaybackStarted(bookId, positionMs.value, speed.value, BOOK_MS)
        return AppResult.Success(EngineLoad(ServerConversion.COVERED))
    }

    fun tick() {
        if (phase.value == EnginePhase.PLAYING) seekTo(positionMs.value + TICK_MS)
    }

    fun end() {
        seekTo(BOOK_MS)
        phase.value = EnginePhase.ENDED
        val _ = tracker.onBookFinished(checkNotNull(loadedBookId.value), BOOK_MS, BOOK_MS)
    }

    override fun abandonLoad() = Unit

    override fun play() {
        phase.value = EnginePhase.PLAYING
    }

    override fun pause() {
        val bookId = loadedBookId.value
        if (phase.value != EnginePhase.PLAYING || bookId == null) return
        phase.value = EnginePhase.PAUSED
        tracker.onPlaybackPaused(bookId, positionMs.value, speed.value, BOOK_MS)
    }

    override fun seekTo(positionMs: Long) {
        this.positionMs.value = positionMs
        val index = (positionMs * 10 / BOOK_MS).toInt().coerceAtMost(9)
        val chapter = chapters.value[index]
        val endMs = chapter.startTime + chapter.duration
        currentChapter.value =
            ChapterInfo(
                index = index,
                number = index + 1,
                title = chapter.title,
                startMs = chapter.startTime,
                endMs = endMs,
                remainingMs = endMs - positionMs,
                totalChapters = 10,
                isGenericTitle = false,
            )
    }

    override fun setSpeed(speed: Float) = Unit

    override fun resetSpeed(defaultSpeed: Float) = Unit

    override fun setBoost(boostDb: Float) = Unit

    override fun resetBoost(defaultBoostDb: Float) = Unit

    override fun setVolume(volume: Float) = Unit

    override fun clearError() = Unit

    override fun stop() {
        loadedBookId.value = null
        phase.value = EnginePhase.IDLE
    }
}
