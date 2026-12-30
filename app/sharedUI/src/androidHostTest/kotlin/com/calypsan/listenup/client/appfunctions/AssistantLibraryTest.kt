package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.domain.GenreShare
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the assistant functions read from the library. Robolectric, because an assistant exception carries an Android
 * `Bundle`.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantLibraryTest {
    private val search = FakeSearch()
    private val books = FakeBooks()
    private val positions = FakePositions()
    private val downloads = FakeDownloads()
    private val home = FakeHome()
    private val stats = FakeStats()
    private val signIn = FakeSignIn()
    private val library = AssistantLibrary(AssistantQueries(search, books, home, stats, signIn), books, positions, downloads)

    // ── searchAudiobooks ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a search answers the matching books in the index's order, with their authors, series and progress`() =
        runTest {
            books.byId += "b1" to book("b1", title = "Leviathan Wakes", authors = ["James S. A. Corey"])
            books.byId +=
                "b2" to
                book(
                    "b2",
                    title = "Caliban's War",
                    series = BookSeries(seriesId = "s", seriesName = "The Expanse", sequence = 2.0),
                    durationMs = 1_000_000L,
                )
            search.playable = [hit("b2"), hit("b1")]
            positions.all.value = mapOf(BookId("b2") to position("b2", positionMs = 250_000L))
            downloads.all.value = mapOf("b2" to BookDownloadStatus.Completed("b2", totalBytes = 1L))

            library.searchAudiobooks("expanse") shouldBe
                [
                    AudiobookMatch(
                        bookId = "b2",
                        title = "Caliban's War",
                        authors = ["Author"],
                        series = "The Expanse",
                        seriesPosition = "2",
                        progressPercent = 25,
                        isDownloaded = true,
                    ),
                    AudiobookMatch(
                        bookId = "b1",
                        title = "Leviathan Wakes",
                        authors = ["James S. A. Corey"],
                        series = null,
                        seriesPosition = null,
                        progressPercent = 0,
                        isDownloaded = false,
                    ),
                ]
        }

    @Test
    fun `a finished book reads 100 percent, and a download still running is not downloaded`() =
        runTest {
            books.byId += "b1" to book("b1")
            search.playable = [hit("b1")]
            positions.all.value = mapOf(BookId("b1") to position("b1", positionMs = 5L, isFinished = true))
            downloads.all.value =
                mapOf(
                    "b1" to
                        BookDownloadStatus.InProgress(
                            "b1",
                            totalFiles = 2,
                            downloadingFiles = 1,
                            completedFiles = 1,
                            totalBytes = 2L,
                            downloadedBytes = 1L,
                        ),
                )

            val match = library.searchAudiobooks("b1").single()

            match.progressPercent shouldBe 100
            match.isDownloaded shouldBe false
        }

    @Test
    fun `a search asks only the playable search, so held books never appear, and is bounded`() =
        runTest {
            val ids = (1..30).map { "b$it" }
            search.playable = ids.map(::hit)
            ids.forEach { books.byId += it to book(it) }

            library.searchAudiobooks("  dune  ").size shouldBe AssistantQueries.SEARCH_LIMIT
            search.queries shouldBe ["dune" to AssistantQueries.SEARCH_LIMIT]
        }

    @Test
    fun `a search nothing matches answers an empty list`() =
        runTest {
            library.searchAudiobooks("nothing").shouldBeEmpty()
        }

    @Test
    fun `a blank search is an invalid argument, and the index is not asked`() =
        runTest {
            shouldThrow<AppFunctionInvalidArgumentException> { library.searchAudiobooks("   ") }
            search.queries.shouldBeEmpty()
        }

    // ── the sign-in ──────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `every read asks who is signed in first, and with no one signed in reads nothing`() =
        runTest {
            signIn.answer = AppResult.Failure(AuthError.SessionNotFound())

            shouldThrow<AppFunctionPermissionRequiredException> { library.searchAudiobooks("dune") }
            shouldThrow<AppFunctionPermissionRequiredException> { library.continueListening(limit = null) }
            shouldThrow<AppFunctionPermissionRequiredException> { library.listeningStats() }
            signIn.asks shouldBe 3
            search.queries.shouldBeEmpty()
            home.limits.shouldBeEmpty()
        }

    @Test
    fun `stats are read only once the sign-in is decided, so a process just started answers the listener's own week`() =
        runTest {
            // As StatsRepositoryImpl does, the week waits while it isn't known who is signed in.
            var decided = false
            val signIn = FakeSignIn()
            val week = WeeklyStats.empty().copy(currentStreakDays = 4)
            val waiting =
                object : StatsRepository {
                    override fun observeWeeklyStats(): Flow<WeeklyStats> = flowOf(week).filter { decided }
                }
            val deciding =
                object : AssistantSignIn {
                    override suspend fun signedIn(): AppResult<UserId> {
                        decided = true
                        return signIn.signedIn()
                    }
                }
            val library = AssistantLibrary(AssistantQueries(search, books, home, waiting, deciding), books, positions, downloads)

            library.listeningStats().currentStreakDays shouldBe 4
        }

    // ── getContinueListening ──────────────────────────────────────────────────────────────────────────

    @Test
    fun `continue listening answers the books in progress with how far along and how long is left`() =
        runTest {
            home.books = [inProgress("b1", positionMs = 400_000L, durationMs = 1_000_000L, isDownloaded = true)]
            books.byId += "b1" to book("b1", authors = ["Ann Leckie", "Becky Chambers"])

            library.continueListening(limit = null) shouldBe
                [
                    AudiobookInProgress(
                        bookId = "b1",
                        title = "Book b1",
                        authors = ["Ann Leckie", "Becky Chambers"],
                        progressPercent = 40,
                        remainingSeconds = 600L,
                        isDownloaded = true,
                    ),
                ]
        }

    @Test
    fun `a book left in a story is told as that story, with what is left of it`() =
        runTest {
            home.books =
                [
                    inProgress("b1", positionMs = 400_000L, durationMs = 1_000_000L)
                        .copy(part = BookPartInProgress(BookPart("e1", "The Snow Queen"), percent = 75, remainingMs = 90_000L)),
                ]
            books.byId += "b1" to book("b1")

            val answer = library.continueListening(limit = null).single()
            answer.bookId shouldBe "b1"
            answer.title shouldBe "The Snow Queen"
            answer.progressPercent shouldBe 75
            answer.remainingSeconds shouldBe 90L
        }

    @Test
    fun `an author whose name holds a comma stays one author`() =
        runTest {
            home.books = [inProgress("b1", positionMs = 1L, durationMs = 2L)]
            books.byId += "b1" to book("b1", authors = ["Tolkien, J. R. R.", "Christopher Tolkien"])

            library.continueListening(limit = null).single().authors shouldBe
                ["Tolkien, J. R. R.", "Christopher Tolkien"]
        }

    @Test
    fun `a book gone from the library since Continue Listening was read is left out, as iOS and search leave it out`() =
        runTest {
            home.books = ["b1", "gone", "b2"].map { inProgress(it, positionMs = 1L, durationMs = 2L) }
            books.byId += "b1" to book("b1")
            books.byId += "b2" to book("b2")

            library.continueListening(limit = null).map { it.bookId } shouldBe ["b1", "b2"]
        }

    @Test
    fun `continue listening with no limit asks for the default`() =
        runTest {
            val _ = library.continueListening(limit = null)

            home.limits shouldBe [AssistantRequests.DEFAULT_CONTINUE_LIMIT]
        }

    @Test
    fun `continue listening takes any limit from 1 to the most`() =
        runTest {
            val _ = library.continueListening(limit = 1)
            val _ = library.continueListening(limit = AssistantRequests.MAX_CONTINUE_LIMIT)

            home.limits shouldBe [1, AssistantRequests.MAX_CONTINUE_LIMIT]
        }

    @Test
    fun `a limit below 1 or above the most is an invalid argument, and nothing is read`() =
        runTest {
            shouldThrow<AppFunctionInvalidArgumentException> { library.continueListening(limit = 0) }
            shouldThrow<AppFunctionInvalidArgumentException> { library.continueListening(limit = -3) }
            shouldThrow<AppFunctionInvalidArgumentException> {
                library.continueListening(limit = AssistantRequests.MAX_CONTINUE_LIMIT + 1)
            }
            home.limits.shouldBeEmpty()
        }

    @Test
    fun `a Continue Listening read that fails is told through the one translation`() =
        runTest {
            home.failure = AppResult.Failure(AuthError.SessionExpired())

            shouldThrow<AppFunctionPermissionRequiredException> { library.continueListening(limit = null) }
        }

    @Test
    fun `a cancelled read is cancelled, never answered`() =
        runTest {
            val cancelling =
                object : com.calypsan.listenup.client.domain.repository.HomeRepository by home {
                    override suspend fun getContinueListening(
                        limit: Int,
                    ): AppResult<List<com.calypsan.listenup.client.domain.model.ContinueListeningBook>> =
                        throw CancellationException("caller went away")
                }
            val library = AssistantLibrary(AssistantQueries(search, books, cancelling, stats, signIn), books, positions, downloads)

            shouldThrow<CancellationException> { library.continueListening(limit = null) }
        }

    // ── getListeningStats ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `stats answer the streaks, this week's time and the top genres by name`() =
        runTest {
            stats.weekly.value =
                WeeklyStats.empty().copy(
                    currentStreakDays = 4,
                    longestStreakDays = 12,
                    totalSecondsThisWeek = 7_200L,
                    topGenres = [GenreShare("Science Fiction", 5_000L), GenreShare("Mystery", 2_200L)],
                )

            library.listeningStats() shouldBe
                ListeningStats(
                    currentStreakDays = 4,
                    longestStreakDays = 12,
                    totalSecondsThisWeek = 7_200L,
                    topGenres = ["Science Fiction", "Mystery"],
                )
        }

    // ── titles ───────────────────────────────────────────────────────────────────────────────────────
}
