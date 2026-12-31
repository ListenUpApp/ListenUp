package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.ShelfDetail
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.playback.KnownParts
import com.calypsan.listenup.client.playback.NoPartsOnRecord
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.playingPart
import com.calypsan.listenup.client.test.fake.BusyDatabase
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeHomeRepository
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.voice.testContinueListeningBook
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The assistant's requests as iOS's App Intents make them: each answers what was asked for or the error that refused
 * it, refusing exactly what Android's assistant functions refuse, through the same shared rules.
 */
class AssistantIntentsTest :
    FunSpec({
        intentsTest("a search answers the playable books in the order the index ranked them") { rig ->
            rig.search.playable = [hit("b2"), hit("b1")]

            val answer = rig.intents.searchBooks("  dune  ")

            answer.refusal.shouldBeNull()
            answer.books.map { it.id.value } shouldBe ["b2", "b1"]
            rig.search.queries shouldBe ["dune" to AssistantQueries.SEARCH_LIMIT]
        }

        intentsTest("a blank search is refused with the shared rule's words, and nothing is searched") { rig ->
            val answer = rig.intents.searchBooks("   ")

            answer.refusal.shouldBeInstanceOf<ValidationError>().message shouldBe
                "A search needs some words to look for."
            answer.books.shouldBeEmpty()
            rig.search.queries.shouldBeEmpty()
        }

        intentsTest("with no one signed in, every read is refused with the sign-in error") { rig ->
            rig.signIn.answer = AppResult.Failure(AuthError.SessionNotFound())

            rig.intents
                .searchBooks("dune")
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.intents
                .continueListening(null)
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.intents
                .listeningStats()
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.intents
                .myShelves()
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.intents
                .addToShelf("b1", "s1")
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.shelves.writes.shouldBeEmpty()
        }

        intentsTest("continue listening answers the library's books in Continue Listening's order, five when not told") { rig ->
            rig.home.continueListeningBooks = ["b1", "b2", "b3", "b4", "b5", "b6"].map(::inProgress)

            val answer = rig.intents.continueListening(null)

            answer.refusal.shouldBeNull()
            answer.books.map { it.id.value } shouldBe ["b1", "b2", "b3", "b4", "b5"]
        }

        intentsTest("continue listening refuses a limit outside 1 to 20") { rig ->
            rig.intents
                .continueListening(21)
                .refusal
                .shouldBeInstanceOf<ValidationError>()
                .message shouldBe
                "The limit must be from 1 to 20."
            rig.intents
                .continueListening(0)
                .refusal
                .shouldBeInstanceOf<ValidationError>()
        }

        intentsTest("the listener's week is answered as the stats screen has it") { rig ->
            rig.stats.weekly.value = WeeklyStats.empty().copy(currentStreakDays = 4, longestStreakDays = 9)

            val answer = rig.intents.listeningStats()

            answer.refusal.shouldBeNull()
            answer.stats?.currentStreakDays shouldBe 4
            answer.stats?.longestStreakDays shouldBe 9
        }

        intentsTest("only the listener's own shelves are listed, never another's") { rig ->
            rig.shelves.mine.value = [shelf("s1"), shelf("theirs", ownerId = "someone-else"), shelf("s2")]

            rig.intents
                .myShelves()
                .shelves
                .map { it.idString } shouldBe ["s1", "s2"]
        }

        intentsTest("a book is added to the listener's shelf, and a second add says it was already there") { rig ->
            val first = rig.intents.addToShelf(bookId = "b1", shelfId = "s1")
            first.refusal.shouldBeNull()
            first.shelf?.name shouldBe "Shelf s1"
            first.wasAlreadyOnShelf shouldBe false

            rig.intents.addToShelf(bookId = "b1", shelfId = "s1").wasAlreadyOnShelf shouldBe true
        }

        intentsTest("a shelf that isn't the listener's own is not found, and nothing is written") { rig ->
            rig.shelves.mine.value = [shelf("theirs", ownerId = "someone-else")]

            rig.intents
                .addToShelf("b1", "theirs")
                .refusal
                .shouldBeInstanceOf<ShelfError.NotFound>()
            rig.shelves.writes.shouldBeEmpty()
        }

        intentsTest("a book this device doesn't have is not found, and a held book is refused by the shelf write") { rig ->
            rig.intents
                .addToShelf("gone", "s1")
                .refusal
                .shouldBeInstanceOf<BookError.NotFound>()

            rig.shelves.refusal = BookError.HeldForReview()
            rig.intents
                .addToShelf("b1", "s1")
                .refusal
                .shouldBeInstanceOf<BookError.HeldForReview>()
        }

        intentsTest("a deleted book is not found either, and nothing is written") { rig ->
            rig.books.markDeleted("b1")

            rig.intents
                .addToShelf("b1", "s1")
                .refusal
                .shouldBeInstanceOf<BookError.NotFound>()
            rig.shelves.writes.shouldBeEmpty()
        }

        intentsTest("blank ids are refused before anything is read") { rig ->
            rig.intents
                .addToShelf(" ", "s1")
                .refusal
                .shouldBeInstanceOf<ValidationError>()
                .message shouldBe
                "An audiobook ID is needed."
            rig.intents
                .addToShelf("b1", "")
                .refusal
                .shouldBeInstanceOf<ValidationError>()
                .message shouldBe
                "A shelf ID is needed."
            rig.signIn.asks shouldBe 0
        }

        intentsTest("the sleep timer is set to the end of the chapter, or for the minutes asked") { rig ->
            rig.intents
                .setSleepTimer(minutes = null, untilEndOfChapter = true, resumedBookId = null)
                .refusal
                .shouldBeNull()
            rig.intents
                .setSleepTimer(minutes = 45, untilEndOfChapter = false, resumedBookId = null)
                .refusal
                .shouldBeNull()

            rig.player.commands shouldBe ["sleep ${SleepTimerMode.EndOfChapter}", "sleep ${SleepTimerMode.Duration(45)}"]
        }

        intentsTest("each player command names the book it acted on, the one in the player, maybe restored unopened") { rig ->
            val timer = rig.intents.setSleepTimer(minutes = 20, untilEndOfChapter = false, resumedBookId = null)
            timer.bookId shouldBe "b1"
            timer.bookTitle shouldBe "The Girl Who Kicked the Hornet's Nest"

            val speed = rig.intents.setPlaybackSpeed(1.5f)
            speed.bookId shouldBe "b1"
            speed.bookTitle shouldBe "The Girl Who Kicked the Hornet's Nest"

            rig.intents.goToChapter(2).bookTitle shouldBe "The Girl Who Kicked the Hornet's Nest"
        }

        intentsTest("a sleep timer outside 1 to 720 minutes is refused, never clamped") { rig ->
            rig.intents
                .setSleepTimer(minutes = 721, untilEndOfChapter = false, resumedBookId = null)
                .refusal
                .shouldBeInstanceOf<ValidationError>()
            rig.player.commands.shouldBeEmpty()
        }

        intentsTest("the end of the chapter is refused on a book with no chapters") { rig ->
            rig.player.chapters = []

            rig.intents
                .setSleepTimer(minutes = null, untilEndOfChapter = true, resumedBookId = null)
                .refusal
                .shouldBeInstanceOf<PlaybackError.NoChapters>()
        }

        intentsTest("a book resumed for the timer is waited for until the player has taken that book up") { rig ->
            // Another book is still the player's a moment after the resume: the timer must not land on it.
            rig.playerState.value = PlayerSessionState.Loaded(BookId("b2"), PlayerPhase.Paused, isEngineBound = true)

            val answer =
                async(start = CoroutineStart.UNDISPATCHED) {
                    rig.intents.setSleepTimer(minutes = 30, untilEndOfChapter = false, resumedBookId = "b1")
                }
            runCurrent()
            answer.isCompleted shouldBe false
            rig.player.commands.shouldBeEmpty()

            rig.playerState.value = rig.player.loadedBook!!
            answer.await().refusal.shouldBeNull()
            rig.player.commands shouldBe ["sleep ${SleepTimerMode.Duration(30)}"]
        }

        intentsTest("a resumed book the player hasn't taken up when the call's time is spent is told as still starting") { rig ->
            rig.playerState.value = PlayerSessionState.NothingLoaded
            rig.player.restoreDelay = 10.seconds

            val answer =
                async(start = CoroutineStart.UNDISPATCHED) {
                    rig.intents.setSleepTimer(minutes = 30, untilEndOfChapter = false, resumedBookId = "b1")
                }
            advanceTimeBy(13.seconds + 1.milliseconds)

            // The take-up wait and the player's restore share one deadline, so the call answers in time; the book is
            // on its way, so "nothing is loaded" would be untrue.
            answer.isCompleted shouldBe true
            answer.await().refusal.shouldBeInstanceOf<PlaybackError.StillStarting>()
            rig.player.commands.shouldBeEmpty()
        }

        intentsTest("with no book resumed, a player still restoring when the call's time is spent has nothing loaded") { rig ->
            rig.player.restoreDelay = 20.seconds

            val answer =
                async(start = CoroutineStart.UNDISPATCHED) {
                    rig.intents.setSleepTimer(minutes = 30, untilEndOfChapter = false, resumedBookId = null)
                }
            advanceTimeBy(13.seconds + 1.milliseconds)

            answer.isCompleted shouldBe true
            answer.await().refusal.shouldBeInstanceOf<PlaybackError.NothingLoaded>()
            rig.player.commands.shouldBeEmpty()
        }

        intentsTest("a sleep timer whose player waits for a busy database is refused in time, and not set afterwards") { rig ->
            val database = BusyDatabase()
            rig.player.beforeRestored = { database.read() }

            val answer =
                async(start = CoroutineStart.UNDISPATCHED) {
                    rig.intents.setSleepTimer(minutes = 30, untilEndOfChapter = false, resumedBookId = null)
                }
            advanceTimeBy(13.seconds + 1.milliseconds)

            answer.isCompleted shouldBe true
            answer.await().refusal.shouldBeInstanceOf<PlaybackError.NothingLoaded>()
            rig.player.commands.shouldBeEmpty()
        }

        intentsTest("with no book resumed, the timer is set on the loaded book without waiting") { rig ->
            rig.playerState.value = PlayerSessionState.NothingLoaded

            rig.intents
                .setSleepTimer(minutes = 30, untilEndOfChapter = false, resumedBookId = null)
                .refusal
                .shouldBeNull()
            rig.player.commands shouldBe ["sleep ${SleepTimerMode.Duration(30)}"]
        }

        intentsTest("playing a book answers once it plays, naming it") { rig ->
            rig.engine.withBook("b1")
            runCurrent()

            rig.intents.playBook("b1") shouldBe AssistantStart("b1", rig.titleOf("b1"), isStillStarting = false, null)
            rig.engine.loaded.phase shouldBe PlayerPhase.Playing
        }

        intentsTest("a start still preparing when the deadline passes is answered as starting, and plays once ready") { rig ->
            rig.engine.withBook("b1")
            val ready = CompletableDeferred<Unit>()
            rig.engine.engine.loadSuspension = { ready.await() }
            runCurrent()

            rig.intents.playBook("b1") shouldBe AssistantStart("b1", rig.titleOf("b1"), isStillStarting = true, null)
            rig.engine.loaded.phase shouldBe PlayerPhase.Preparing
            ready.complete(Unit)
            runCurrent()

            rig.engine.loaded.phase shouldBe PlayerPhase.Playing
        }

        intentsTest("a resume still preparing when the deadline passes is answered as starting, and plays once ready") { rig ->
            rig.engine.withBook("b1")
            rig.engine.home.continueListeningBooks = [testContinueListeningBook("b1")]
            val ready = CompletableDeferred<Unit>()
            rig.engine.engine.loadSuspension = { ready.await() }
            runCurrent()

            rig.intents.resume() shouldBe AssistantStart("b1", rig.titleOf("b1"), isStillStarting = true, null)
            ready.complete(Unit)
            runCurrent()

            rig.engine.loaded.phase shouldBe PlayerPhase.Playing
        }

        intentsTest("a book held for review is refused with the shared words, and nothing starts") { rig ->
            rig.engine.withBook("held")
            rig.engine.inbox.held.value = setOf(BookId("held"))
            runCurrent()

            rig.intents
                .playBook("held")
                .refusal
                .shouldBeInstanceOf<BookError.HeldForReview>()
            rig.engine.session.state.value shouldBe PlayerSessionState.NothingLoaded
        }

        intentsTest("with no one signed in, play and resume are refused before the player is touched") { rig ->
            rig.engine.withBook("b1")
            rig.signIn.answer = AppResult.Failure(AuthError.SessionNotFound())
            runCurrent()

            rig.intents
                .playBook("b1")
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.intents
                .resume()
                .refusal
                .shouldBeInstanceOf<AuthError.SessionNotFound>()
            rig.engine.session.state.value shouldBe PlayerSessionState.NothingLoaded
        }

        intentsTest("resuming plays the latest book in progress and answers which it is") { rig ->
            rig.engine.withBook("b1")
            rig.engine.home.continueListeningBooks = [testContinueListeningBook("b1")]
            runCurrent()

            rig.intents.resume() shouldBe AssistantStart("b1", rig.titleOf("b1"), isStillStarting = false, null)
            rig.engine.loaded.phase shouldBe PlayerPhase.Playing
        }

        test("a book left in a story is started and answered as that story, while it still loads too") {
            runTest {
                val story = playingPart(BookId("b1"), startMs = 100_000, endMs = 200_000, bookDurationMs = 300_000)
                val rig = IntentsRig(this, KnownParts(story))
                try {
                    rig.engine.withBook("b1")
                    val _ =
                        rig.engine.positions.savePlaybackState(
                            BookId("b1"),
                            PlaybackUpdate.PeriodicUpdate(150_000, speed = 1f, readingOrderEntryId = story.entryId.value),
                        )
                    val positions = rig.engine.positions
                    val place = positions.observe(BookId("b1")).filterNotNull().first()
                    positions.setPosition(place.copy(lastPlayedAtMs = 1L))
                    val ready = CompletableDeferred<Unit>()
                    rig.engine.engine.loadSuspension = { ready.await() }
                    runCurrent()

                    rig.intents.playBook("b1") shouldBe AssistantStart("b1", story.name, isStillStarting = true, null)
                    ready.complete(Unit)
                    runCurrent()
                } finally {
                    rig.engine.close()
                }
            }
        }

        intentsTest("the book the player holds as itself is answered by its title") { rig ->
            rig.engine.withBook("b1")
            runCurrent()
            rig.intents.playBook("b1").bookTitle shouldBe rig.titleOf("b1")
        }

        intentsTest("continue listening names the stories, and still answers their books") { rig ->
            val inStory =
                inProgress("b1").copy(part = BookPartInProgress(BookPart("e1", "The Snow Queen"), 40, 60_000L))
            rig.home.continueListeningBooks = [inStory, inProgress("gone"), inProgress("b2")]

            val answer = rig.intents.continueListening(null)

            answer.books.map { it.id.value } shouldBe ["b1", "b2"]
            answer.names shouldBe ["The Snow Queen", inProgress("b2").title]
        }

        intentsTest("with nothing to resume, the answer names no book and no refusal") { rig ->
            runCurrent()

            rig.intents.resume() shouldBe AssistantStart(bookId = null, bookTitle = null, isStillStarting = false, null)
        }

        intentsTest("the books a shortcut kept are found again, never a held one and never one that's gone") { rig ->
            rig.inbox.held.value = setOf(BookId("b2"))
            rig.books.markDeleted("b4")

            rig.intents
                .playableBooks(["b3", "b2", "gone", "b4", "b1"])
                .map { it.id.value } shouldBe ["b3", "b1"]
        }

        intentsTest("the speed is set within 0.5 to 3.0, and anything outside it is refused in the player's own words") { rig ->
            rig.intents
                .setPlaybackSpeed(1.5f)
                .refusal
                .shouldBeNull()
            rig.intents
                .setPlaybackSpeed(3.5f)
                .refusal
                .shouldBeInstanceOf<ValidationError>()
                .message shouldBe
                "The speed must be from 0.5 to 3.0."

            rig.player.commands shouldBe ["speed 1.5"]
        }

        intentsTest("a book not yet playing is told so, not given a speed it would ignore") { rig ->
            rig.player.loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Paused, isEngineBound = false)

            rig.intents
                .setPlaybackSpeed(1.25f)
                .refusal
                .shouldBeInstanceOf<PlaybackError.NotStarted>()
            rig.player.commands.shouldBeEmpty()
        }

        intentsTest("chapter 2, counted from 1, moves to that chapter's start and answers its title") { rig ->
            val move = rig.intents.goToChapter(2)

            move.refusal.shouldBeNull()
            val chapter = move.chapter.shouldNotBeNull()
            chapter.number shouldBe 2
            chapter.chapter.title shouldBe "One"
            chapter.chapterCount shouldBe 3
            rig.player.commands shouldBe ["seek 60000"]
        }

        intentsTest("a chapter the book doesn't have is refused, and a finished book is not moved") { rig ->
            rig.intents
                .goToChapter(4)
                .refusal
                .shouldBeInstanceOf<ValidationError>()
                .message shouldBe
                "The chapter number must be from 1 to 3."

            rig.player.loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Finished, isEngineBound = false)
            rig.intents
                .goToChapter(1)
                .refusal
                .shouldBeInstanceOf<PlaybackError.BookFinished>()
            rig.player.commands.shouldBeEmpty()
        }
    })

/** One spec of the facade: [body] runs with a fresh [IntentsRig], whose player is let go of afterwards. */
private fun FunSpec.intentsTest(
    name: String,
    body: suspend TestScope.(IntentsRig) -> Unit,
) {
    test(name) {
        runTest {
            val rig = IntentsRig(this)
            try {
                body(rig)
            } finally {
                rig.close()
            }
        }
    }
}

/**
 * The facade over its shared cores, each over fakes this spec drives. Books start through a real [PlaybackStarter] over
 * [engine]'s session, with nothing loaded; the sleep timer, speed and chapter act on [player], and the timer's
 * take-up wait reads [playerState].
 */
private class IntentsRig(
    scope: TestScope,
    partsOnRecord: PartsOnRecord = NoPartsOnRecord,
) {
    val search = FakeSearch()
    val books = FakeBookRepository(["b1", "b2", "b3", "b4", "b5", "b6"].map { TestData.bookListItem(id = it) })
    val home = FakeHomeRepository()
    val inbox = FakeInboxRepository()
    val stats = FakeStats()
    val shelves = FakeShelves()
    val signIn = FakeSignIn()
    val player = FakeAssistantPlayer()
    val playerState = MutableStateFlow<PlayerSessionState>(player.loadedBook!!)
    val engine = PlayerSessionRig(scope, partsOnRecord = partsOnRecord)
    val intents =
        AssistantIntents(
            queries = AssistantQueries(search, books, home, stats, signIn),
            shelving = AssistantShelving(shelves, books, signIn),
            commands = AssistantPlayerCommands(player),
            starter =
                PlaybackStarter(
                    session = engine.session,
                    loadedBooks = engine.loadedBooks,
                    homeRepository = engine.home,
                    bookRepository = engine.books,
                    inboxRepository = engine.inbox,
                ),
            signIn = signIn,
            books = books,
            names = engine.playedName,
            inbox = inbox,
            playerState = playerState,
            timeSource = scope.testScheduler.timeSource,
        )

    /** [bookId]'s title in the library the facade reads. */
    suspend fun titleOf(bookId: String): String? = books.getBookListItem(bookId)?.title

    fun close() = engine.close()
}

private class FakeSignIn : AssistantSignIn {
    var answer: AppResult<UserId> = AppResult.Success(UserId("me"))
    var asks = 0
        private set

    override suspend fun signedIn(): AppResult<UserId> {
        asks++
        return answer
    }
}

/** The playable search: [playable] is what the index answers, held books already left out. */
private class FakeSearch : SearchRepository {
    var playable: List<SearchHit> = []
    val queries = mutableListOf<Pair<String, Int>>()

    override suspend fun search(
        query: String,
        types: List<SearchHitType>?,
        genres: List<String>?,
        genrePath: String?,
        limit: Int,
    ): AppResult<SearchResult> = error("the assistant searches only playable books")

    override suspend fun searchPlayableBooks(
        query: String,
        limit: Int,
    ): List<SearchHit> {
        queries += query to limit
        return playable.take(limit)
    }
}

private class FakeStats : StatsRepository {
    val weekly = MutableStateFlow(WeeklyStats.empty())

    override fun observeWeeklyStats(): Flow<WeeklyStats> = weekly
}

/** The listener's shelves as Room mirrors them; [addBooksToShelf] answers how many it added, or [refusal]. */
private class FakeShelves : ShelfRepository {
    val mine = MutableStateFlow([shelf("s1"), shelf("s2")])
    private val booksOn = mutableMapOf<ShelfId, MutableSet<BookId>>()
    var refusal: AppError? = null
    val writes = mutableListOf<ShelfId>()

    override fun observeMyShelves(userId: String): Flow<List<Shelf>> = mine

    override suspend fun addBooksToShelf(
        shelfId: ShelfId,
        bookIds: List<BookId>,
    ): AppResult<Int> {
        writes += shelfId
        refusal?.let { return AppResult.Failure(it) }
        val on = booksOn.getOrPut(shelfId) { mutableSetOf() }
        return AppResult.Success(bookIds.count(on::add))
    }

    override fun observeShelvesContainingBook(bookId: BookId): Flow<List<Shelf>> = unexpected()

    override fun observeById(id: ShelfId): Flow<Shelf?> = unexpected()

    override suspend fun getById(id: ShelfId): Shelf? = unexpected()

    override suspend fun getUserShelves(userId: String): AppResult<List<Shelf>> = unexpected()

    override suspend fun discoverShelves(): AppResult<List<Shelf>> = unexpected()

    override suspend fun getShelfDetail(shelfId: ShelfId): AppResult<ShelfDetail> = unexpected()

    override suspend fun removeBookFromShelf(
        shelfId: ShelfId,
        bookId: BookId,
    ): AppResult<Unit> = unexpected()

    override suspend fun reorderBooks(
        shelfId: ShelfId,
        orderedBookIds: List<BookId>,
    ): AppResult<Unit> = unexpected()

    override suspend fun createShelf(
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): AppResult<Shelf> = unexpected()

    override suspend fun updateShelf(
        shelfId: ShelfId,
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): AppResult<Shelf> = unexpected()

    override suspend fun deleteShelf(shelfId: ShelfId): AppResult<Unit> = unexpected()

    private fun unexpected(): Nothing = error("the assistant only lists and adds to the listener's shelves")
}

/** The loaded book [loadedBook] with [chapters], as the restored player has them, and the commands it was given. */
private class FakeAssistantPlayer : AssistantPlayer {
    var loadedBook: PlayerSessionState.Loaded? =
        PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Playing, isEngineBound = true)
    var chapters =
        [
            TestData.chapter(id = "c0", title = "Prologue", startTime = 0L),
            TestData.chapter(id = "c1", title = "One", startTime = 60_000L),
            TestData.chapter(id = "c2", title = "Epilogue", startTime = 120_000L),
        ]
    var title: String? = "The Girl Who Kicked the Hornet's Nest"
    val commands = mutableListOf<String>()

    /** How long the restore takes, as the real one may, up to its own bound. */
    var restoreDelay: Duration = Duration.ZERO

    /** What the restore waits for first. */
    var beforeRestored: suspend () -> Unit = {}

    override suspend fun restored(): RestoredPlayer {
        beforeRestored()
        delay(restoreDelay)
        return RestoredPlayer(loadedBook, chapters, title)
    }

    override fun setSleepTimer(mode: SleepTimerMode) {
        commands += "sleep $mode"
    }

    override fun setSpeed(speed: Float) {
        commands += "speed $speed"
    }

    override fun seekTo(positionMs: Long) {
        commands += "seek $positionMs"
    }
}

private fun hit(id: String): SearchHit = SearchHit(id = id, type = SearchHitType.BOOK, name = "Book $id")

private fun inProgress(id: String): ContinueListeningBook =
    ContinueListeningBook(
        bookId = id,
        title = "Book $id",
        authorNames = "Ann Leckie",
        narratorNames = null,
        coverPath = null,
        currentPositionMs = 400_000L,
        totalDurationMs = 1_000_000L,
        lastPlayedAtMs = 0L,
        isDownloaded = false,
    )

private fun shelf(
    id: String,
    ownerId: String = "me",
): Shelf =
    Shelf(
        id = ShelfId(id),
        name = "Shelf $id",
        description = null,
        isPrivate = false,
        ownerId = ownerId,
        ownerDisplayName = ownerId,
        bookCount = 0,
        totalDurationSeconds = 0L,
        createdAtMs = 0L,
        updatedAtMs = 0L,
    )
