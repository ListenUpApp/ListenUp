package com.calypsan.listenup.client.presentation.nowlistening

import app.cash.turbine.TurbineTestContext
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.playback.BookPlayhead
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.presentation.player.ChapterName
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeHomeRepository
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.test.fake.FakeLoadedBookPlayhead
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.voice.testContinueListeningBook
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** What the home-screen widgets show, and when it changes. */
class ObserveNowListeningTest :
    FunSpec({

        test("nothing is said until the sign-in and the loaded book are known") {
            runTest {
                val rig = Rig(auth = AuthState.Initializing, player = PlayerSessionState.Restoring)
                rig.observe().test {
                    expectNoEvents()
                    rig.auth.value = signedIn("u1")
                    expectNoEvents()
                    rig.player.value = PlayerSessionState.NothingLoaded
                    awaitItem() shouldBe NowListening.NothingPlayed
                }
            }
        }

        test("a sign-in that can't be read yet is not a sign-out") {
            runTest {
                val unreadable = AuthState.NeedsLogin(storedSignInUnreadable = true)
                Rig(auth = unreadable).observe().test { expectNoEvents() }
            }
        }

        test("signing out leaves nothing of the book, and the next listener sees only their own") {
            runTest {
                val rig = Rig()
                rig.load("a", PlayerPhase.Paused)
                rig.observe().test {
                    awaitBook().book.bookId shouldBe "a"
                    rig.auth.value = AuthState.NeedsLogin()
                    awaitItem() shouldBe NowListening.SignedOut
                    rig.player.value = PlayerSessionState.NothingLoaded
                    rig.auth.value = signedIn("u2")
                    awaitItem() shouldBe NowListening.NothingPlayed
                }
            }
        }

        test("a lapsed session keeps showing the book") {
            runTest {
                val rig = Rig(auth = AuthState.SessionLapsed(UserId("u1")))
                rig.load("a", PlayerPhase.Paused)
                rig.shown().book.bookId shouldBe "a"
            }
        }

        test("the loaded book wins over Continue Listening, which fills the rows without it") {
            runTest {
                val rig = Rig()
                rig.continueListening("b", "a", "c", "d")
                rig.load("a", PlayerPhase.Paused)
                val shown = rig.shown()
                shown.book.bookId shouldBe "a"
                shown.upNext.map { it.bookId } shouldContainExactly ["b", "c", "d"]
            }
        }

        test("with nothing loaded, the first book on Continue Listening is shown paused") {
            runTest {
                val rig = Rig()
                rig.continueListening("b", "c")
                val shown = rig.shown()
                shown.book.bookId shouldBe "b"
                shown.isPlaying shouldBe false
                shown.upNext.map { it.bookId } shouldContainExactly ["c"]
            }
        }

        test("a held book gives way, and comes back on release") {
            runTest {
                val rig = Rig()
                rig.continueListening("b")
                rig.load("a", PlayerPhase.Paused)
                rig.observe().test {
                    awaitBook().book.bookId shouldBe "a"
                    rig.inbox.hold("a")
                    awaitBook().book.bookId shouldBe "b"
                    rig.inbox.held.value = emptySet()
                    awaitBook().book.bookId shouldBe "a"
                }
            }
        }

        test("a deleted book and one the listener lost access to are not shown") {
            runTest {
                val rig = Rig()
                rig.load("a", PlayerPhase.Paused)
                rig.observe().test {
                    awaitBook().book.bookId shouldBe "a"
                    rig.books.setBooks([book("b")])
                    awaitItem() shouldBe NowListening.NothingPlayed
                    rig.load("b", PlayerPhase.Paused)
                    awaitBook().book.bookId shouldBe "b"
                    rig.load("b", PlayerPhase.Unavailable(PlaybackError.NoLongerAvailable()))
                    awaitItem() shouldBe NowListening.NothingPlayed
                }
            }
        }

        test("a book deleted while it plays stays shown until the player gives it up") {
            runTest {
                val rig = Rig()
                rig.continueListening("b")
                rig.load("a", PlayerPhase.Playing)
                rig.observe().test {
                    awaitBook().book.bookId shouldBe "a"
                    rig.books.markDeleted("a")
                    expectNoEvents()
                    rig.load("a", PlayerPhase.Paused)
                    val paused = awaitBook()
                    paused.book.bookId shouldBe "a"
                    paused.isPlaying shouldBe false
                    rig.load("a", PlayerPhase.Unavailable(PlaybackError.NoLongerAvailable()))
                    awaitBook().book.bookId shouldBe "b"
                }
            }
        }

        test("a finished book gives way to the next, unless it is playing again") {
            runTest {
                val rig = Rig()
                rig.continueListening("b")
                rig.positions.setPosition(position("a", BOOK_MS / 2, isFinished = true))
                rig.load("a", PlayerPhase.Finished)
                rig.observe().test {
                    awaitBook().book.bookId shouldBe "b"
                    rig.load("a", PlayerPhase.Playing)
                    val again = awaitBook()
                    again.book.bookId shouldBe "a"
                    again.book.timeLeft shouldBe "5h 0m left"
                }
            }
        }

        test("a stall keeps the last settled glyph, in both directions") {
            runTest {
                val rig = Rig()
                rig.load("a", PlayerPhase.Paused)
                rig.observe().test {
                    awaitBook().isPlaying shouldBe false
                    rig.load("a", PlayerPhase.Buffering)
                    expectNoEvents()
                    rig.load("a", PlayerPhase.Playing)
                    awaitBook().isPlaying shouldBe true
                    rig.load("a", PlayerPhase.Reconnecting)
                    rig.load("a", PlayerPhase.SleepFading)
                    expectNoEvents()
                    rig.load("a", PlayerPhase.Paused)
                    awaitBook().isPlaying shouldBe false
                }
            }
        }

        test("another book preparing does not inherit the last one's playing glyph") {
            runTest {
                val rig = Rig()
                rig.load("a", PlayerPhase.Playing)
                rig.observe().test {
                    awaitBook().isPlaying shouldBe true
                    rig.load("b", PlayerPhase.Preparing)
                    val next = awaitBook()
                    next.book.bookId shouldBe "b"
                    next.isPlaying shouldBe false
                }
            }
        }

        test("time alone is told once a minute, and a chapter change at once") {
            runTest {
                val rig = Rig(chapters = [chapter("Bridge Four", 0L), chapter("", HOUR_MS)])
                rig.load("a", PlayerPhase.Playing)
                rig.playhead.playhead.value = BookPlayhead(BookId("a"), HOUR_MS - 90_000L)
                rig.observe().test {
                    val first = awaitBook()
                    first.chapter shouldBe ChapterName.Titled("Bridge Four")
                    first.book.timeLeft shouldBe "9h 1m left"
                    rig.playhead.playhead.value = BookPlayhead(BookId("a"), HOUR_MS - 80_000L)
                    expectNoEvents()
                    rig.playhead.playhead.value = BookPlayhead(BookId("a"), HOUR_MS - 59_000L)
                    val nextMinute = awaitBook()
                    nextMinute.book.timeLeft shouldBe "9h 0m left"
                    first.differsOnlyInTime(nextMinute) shouldBe true
                    rig.playhead.playhead.value = BookPlayhead(BookId("a"), HOUR_MS)
                    val nextChapter = awaitBook()
                    nextChapter.chapter shouldBe ChapterName.Untitled(2)
                    nextMinute.differsOnlyInTime(nextChapter) shouldBe false
                }
            }
        }

        test("another book's playhead is never used") {
            runTest {
                val rig = Rig()
                rig.positions.setPosition(position("a", BOOK_MS / 2))
                rig.playhead.playhead.value = BookPlayhead(BookId("b"), 0L)
                rig.load("a", PlayerPhase.Paused)
                rig.shown().book.progress shouldBe 0.5f
            }
        }

        test("a book without chapters has no chapter, and one just loaded has all of it left") {
            runTest {
                val rig = Rig()
                rig.load("a", PlayerPhase.Paused)
                val shown = rig.shown()
                shown.chapter.shouldBeNull()
                shown.book.progress shouldBe 0f
                shown.book.timeLeft shouldBe "10h 0m left"
            }
        }

        test("playing through the end credits reads almost done with a full bar") {
            runTest {
                val rig = Rig()
                rig.playhead.playhead.value = BookPlayhead(BookId("a"), BOOK_MS - 1_000L)
                rig.load("a", PlayerPhase.Playing)
                val shown = rig.shown()
                shown.book.progress shouldBe 1f
                shown.book.timeLeft shouldBe "Almost done"
            }
        }
    })

private const val HOUR_MS = 3_600_000L
private const val BOOK_MS = 10 * HOUR_MS

private fun signedIn(userId: String) = AuthState.Authenticated(UserId(userId), SessionId("session-$userId"))

private fun book(id: String): BookListItem = TestData.bookListItem(id = id, title = "Book $id", duration = BOOK_MS)

private fun chapter(
    title: String,
    startMs: Long,
): Chapter = TestData.chapter(id = "chapter-$startMs", title = title, duration = HOUR_MS, startTime = startMs)

private fun position(
    bookId: String,
    positionMs: Long,
    isFinished: Boolean = false,
) = PlaybackPosition(
    bookId = bookId,
    positionMs = positionMs,
    playbackSpeed = 1f,
    hasCustomSpeed = false,
    volumeBoostDb = 0f,
    hasCustomBoost = false,
    measuredGainDb = null,
    updatedAtMs = 0L,
    syncedAtMs = null,
    lastPlayedAtMs = 0L,
    isFinished = isFinished,
)

private suspend fun TurbineTestContext<NowListening>.awaitBook(): NowListening.Listening =
    awaitItem().shouldBeInstanceOf<NowListening.Listening>()

/** Everything the snapshot reads, held in memory. */
private class Rig(
    auth: AuthState = signedIn("u1"),
    player: PlayerSessionState = PlayerSessionState.NothingLoaded,
    chapters: List<Chapter> = [],
) {
    val auth = MutableStateFlow(auth)
    val player = MutableStateFlow(player)
    val playhead = FakeLoadedBookPlayhead()
    val home = FakeHomeRepository()
    val books = FakeBookRepository(["a", "b", "c", "d"].map(::book), mapOf("a" to chapters))
    val positions = FakePlaybackPositionRepository()
    val inbox = FakeInboxRepository()

    val observe =
        ObserveNowListening(
            authStates = this.auth,
            playerStates = this.player,
            playhead = playhead,
            homeRepository = home,
            bookRepository = books,
            positionRepository = positions,
            inboxRepository = inbox,
        )

    fun load(
        bookId: String,
        phase: PlayerPhase,
    ) {
        player.value = PlayerSessionState.Loaded(BookId(bookId), phase, isEngineBound = false)
    }

    fun continueListening(vararg ids: String) {
        home.continueListening.value =
            ids.map { ContinueListeningItem.Ready(it, testContinueListeningBook(bookId = it)) }
    }

    suspend fun shown(): NowListening.Listening = observe().first().shouldBeInstanceOf<NowListening.Listening>()
}
