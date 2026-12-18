package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import androidx.appfunctions.AppFunctionDeniedException
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantPlayer
import com.calypsan.listenup.client.assistant.AssistantPlayerCommands
import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantShelving
import com.calypsan.listenup.client.assistant.PlayerHold
import com.calypsan.listenup.client.assistant.RestoredPlayer
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every assistant function asks [AssistantAccessGate] who is signed in, and is answered only while that listener has
 * let assistants in, whatever the system believes about which functions are on. Robolectric, because an assistant
 * exception carries an Android `Bundle`.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantAccessGateTest {
    private val signIn = FakeSignIn(AppResult.Success(UserId("me")))
    private val access = OwnedSwitch(owner = null, signedIn = "me")
    private val switch = SystemFunctionSwitch()
    private val gate = AssistantAccessGate(signIn = signIn, access = access, functions = switch)

    // What each function reads, plays or changes, each recorded so a refused call can be shown to have touched none.
    private val search = FakeSearch(playable = [hit("b1")])
    private val books = FakeBooks(book("b1"))
    private val home = FakeHome(books = [inProgress("b1", positionMs = 1L, durationMs = 2L)])
    private val stats = CountingStats()
    private val shelves = CountingShelves(FakeShelves(shelf("s1")))
    private val player = TouchedPlayer()
    private val starter = TouchedStarter()

    private val queries = AssistantQueries(search, books, home, stats, gate)
    private val library = AssistantLibrary(queries, books, FakePositions(), FakeDownloads())
    private val assistantShelves = AssistantShelves(AssistantShelving(shelves, books, gate))
    private val controls = AssistantPlayerControls(AssistantPlayerCommands(player), gate)
    private val playback = AssistantPlayback(signIn = gate, starter = starter)

    @Test
    fun `with the switch off, every function is denied, and nothing is read, played or changed`() =
        runTest {
            access.owner = null

            val everyFunction: List<suspend () -> Any> =
                [
                    { playback.playAudiobook("b1") { unusedIntent() } },
                    { playback.resumeListening { unusedIntent() } },
                    { library.searchAudiobooks("dune") },
                    { library.continueListening(limit = null) },
                    { library.listeningStats() },
                    { assistantShelves.myShelves() },
                    { assistantShelves.addToShelf("b1", "s1") },
                    { controls.setSleepTimer(minutes = 30, untilEndOfChapter = null) },
                    { controls.setPlaybackSpeed(1.5f) },
                    { controls.goToChapter(1) },
                ]

            everyFunction.forEach { call ->
                shouldThrow<AppFunctionDeniedException> { call() }.errorMessage shouldBe
                    AuthError.AssistantAccessOff().message
            }
            search.queries.shouldBeEmpty()
            home.limits.shouldBeEmpty()
            stats.reads shouldBe 0
            shelves.reads shouldBe 0
            shelves.writes.shouldBeEmpty()
            player.touches.shouldBeEmpty()
            starter.events.shouldBeEmpty()
        }

    @Test
    fun `a switch another listener turned on is off for the one signed in`() =
        runTest {
            access.owner = "someone-else"

            gate.signedIn() shouldBe AppResult.Failure(gateRefusal())
            shouldThrow<AppFunctionDeniedException> { playback.playAudiobook("b1") { unusedIntent() } }
            shouldThrow<AppFunctionDeniedException> { library.searchAudiobooks("dune") }
            starter.events.shouldBeEmpty()
            search.queries.shouldBeEmpty()
        }

    @Test
    fun `the switch the signed-in listener turned on lets the call through, as that listener`() =
        runTest {
            access.owner = "me"

            gate.signedIn() shouldBe AppResult.Success(UserId("me"))
            library.searchAudiobooks("dune").map { it.bookId } shouldBe ["b1"]
            controls.setPlaybackSpeed(1.5f).speed shouldBe 1.5f
            switch.calls.shouldBeEmpty()
        }

    @Test
    fun `a call refused by the switch turns the functions off again, since the system still thought them on`() =
        runTest {
            access.owner = null

            val _ = gate.signedIn()

            switch.calls shouldBe [false]
        }

    @Test
    fun `a system that refuses to turn them off still sees the call denied`() =
        runTest {
            access.owner = null
            switch.refusal = IllegalStateException("not indexed yet")

            gate.signedIn() shouldBe AppResult.Failure(gateRefusal())
            switch.calls shouldBe [false]
        }

    @Test
    fun `no one signed in is refused as signed out, without reading the switch or touching the functions`() =
        runTest {
            signIn.answer = AppResult.Failure(AuthError.SessionNotFound())

            gate.signedIn() shouldBe AppResult.Failure(AuthError.SessionNotFound())
            access.reads shouldBe 0
            switch.calls.shouldBeEmpty()
        }

    @Test
    fun `a switch that can't be read in time is refused as worth retrying, and the functions are left as they are`() =
        runTest {
            access.unreadable = true

            gate
                .signedIn()
                .shouldBeInstanceOf<AppResult.Failure>()
                .error
                .shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
            switch.calls.shouldBeEmpty()
        }

    private fun gateRefusal() = AuthError.AssistantAccessOff(debugInfo = "switch off for the signed-in listener")

    private fun unusedIntent(): PendingIntent = error("a refused call opens nothing")
}

/**
 * The switch as [AssistantAccessPreference] reads it: on only while its [owner] is the listener [signedIn]. An
 * [unreadable] switch never answers, as storage that can't be read wouldn't.
 */
private class OwnedSwitch(
    var owner: String?,
    signedIn: String,
) : AssistantAccessPreference {
    var unreadable = false
    var reads = 0
        private set

    override val assistantAccessEnabled: Flow<Boolean> =
        flow {
            reads++
            if (unreadable) awaitCancellation()
            emit(owner != null && owner == signedIn)
        }

    override suspend fun setAssistantAccessEnabled(enabled: Boolean) = error("the gate never changes the switch")
}

/** The system's switch for the functions: each [AssistantFunctionSwitch.setAllEnabled] call, refused with [refusal]. */
private class SystemFunctionSwitch : AssistantFunctionSwitch {
    val calls = mutableListOf<Boolean>()
    var refusal: Exception? = null

    override suspend fun setAllEnabled(enabled: Boolean) {
        calls += enabled
        refusal?.let { throw it }
    }
}

private class CountingStats : StatsRepository {
    var reads = 0
        private set

    override fun observeWeeklyStats(): Flow<WeeklyStats> =
        flow {
            reads++
            emit(WeeklyStats.empty())
        }
}

/** The listener's shelves ([shelved]), counting every time they are read. */
private class CountingShelves(
    private val shelved: FakeShelves,
) : ShelfRepository by shelved {
    var reads = 0
        private set
    val writes get() = shelved.writes

    override fun observeMyShelves(userId: String): Flow<List<Shelf>> = shelved.observeMyShelves(userId).onEach { reads++ }
}

/** A player holding b1, recording every time it is restored or commanded. */
private class TouchedPlayer : AssistantPlayer {
    val touches = mutableListOf<String>()

    override suspend fun restored(): RestoredPlayer {
        touches += "restored"
        return RestoredPlayer(
            loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Playing, isEngineBound = true),
            chapters = [],
            loadedTitle = "Book b1",
        )
    }

    override fun setSleepTimer(mode: SleepTimerMode) {
        touches += "sleep $mode"
    }

    override fun setSpeed(speed: Float) {
        touches += "speed $speed"
    }

    override fun seekTo(positionMs: Long) {
        touches += "seek $positionMs"
    }
}

/** A starter that records every hold, start and resume target, and starts whatever it is asked to. */
private class TouchedStarter : AssistantStarter {
    val events = mutableListOf<String>()

    override suspend fun holdPlayer(): PlayerHold {
        events += "hold"
        return PlayerHold { events += "release" }
    }

    override suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId> {
        events += "play ${bookId.value}"
        return AppResult.Success(bookId)
    }

    override suspend fun resumeTarget(): AppResult<BookId?> {
        events += "resume target"
        return AppResult.Success(BookId("b1"))
    }

    override suspend fun titleOf(bookId: BookId): String? = null
}
