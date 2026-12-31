@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.data.repository

import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.local.db.buildConfigured
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.RecentBooks
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.seedPlayableBook
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.realBookRepository
import com.calypsan.listenup.client.test.db.realReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveAtMostSize
import io.kotest.matchers.shouldBe
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

private const val MIN = 60_000L
private val tales = BookId("tales")
private val harbour = BookId("harbour")

/** What the lists outside the app read, and when, over a real Room table whose every query is written down. */
class RecentBooksImplTest :
    FunSpec({
        test("ten saved places of a book read nothing, for someone without stories") {
            recentBooksSpec {
                place(tales, 10 * MIN)
                loaded(tales)
                queriesOf { repeat(10) { place(tales, (11 + it) * MIN) } }.shouldBeEmpty()
                shown shouldBe [["tales"]]
            }
        }

        test("ten saved places of a story read only what was left where, and no book, download or history") {
            recentBooksSpec {
                story("snow", "The Snow Queen")
                place(tales, 10 * MIN, "snow")
                loaded(tales)
                val queries = queriesOf { repeat(10) { place(tales, (11 + it) * MIN, "snow") } }
                queries.shouldHaveAtMostSize(10)
                queries.filterNot { it.startsWith("SELECT * FROM playback_positions WHERE") }.shouldBeEmpty()
                shown shouldBe [["The Snow Queen"]]
            }
        }

        test("another book that plays comes first") {
            recentBooksSpec {
                place(tales, 10 * MIN)
                loaded(tales)
                place(harbour, 5 * MIN)
                shown.last() shouldBe ["tales"]
                loaded(harbour)
                shown.last() shouldBe ["harbour", "tales"]
            }
        }

        test("the next story of the same book, and then another name for it, are told of") {
            recentBooksSpec {
                story("snow", "The Snow Queen")
                story("tin", "The Tin Soldier")
                place(tales, 10 * MIN, "snow")
                loaded(tales)
                place(tales, 11 * MIN, "tin")
                story("tin", "The Brave Tin Soldier")
                shown shouldBe [["The Snow Queen"], ["The Tin Soldier"], ["The Brave Tin Soldier"]]
            }
        }

        test("a cover that arrives is told of") {
            recentBooksSpec {
                place(tales, 10 * MIN)
                loaded(tales)
                db.bookDao().markCoverDownloaded(tales, Timestamp(5))
                settle()
                shown shouldBe [["tales"], ["tales"]]
                covers.last() shouldBe true
            }
        }

        test("a book that comes back to the library is offered again, though its place never changed") {
            recentBooksSpec {
                place(harbour, 5 * MIN)
                place(tales, 10 * MIN)
                loaded(tales)
                goes(harbour)
                comesBack(harbour)
                shown shouldBe [["tales", "harbour"], ["tales"], ["tales", "harbour"]]
            }
        }

        test("a book that comes back is offered again to someone with stories") {
            recentBooksSpec {
                story("snow", "The Snow Queen")
                place(harbour, 5 * MIN)
                place(tales, 10 * MIN, "snow")
                loaded(tales)
                goes(harbour)
                comesBack(harbour)
                shown shouldBe [["The Snow Queen", "harbour"], ["The Snow Queen"], ["The Snow Queen", "harbour"]]
            }
        }
    })

private fun recentBooksSpec(block: suspend RecentBooksRig.() -> Unit) =
    runTest {
        val queries = WrittenDownDriver(BundledSQLiteDriver())
        val db =
            Room
                .inMemoryDatabaseBuilder<ListenUpDatabase>()
                .buildConfigured(queries, StandardTestDispatcher(testScheduler))
        try {
            [tales, harbour].forEach { seedPlayableBook(db, it, "af-${it.value}") }
            RecentBooksRig(this, db, queries).block()
        } finally {
            db.closeAfterCancelling(backgroundScope)
        }
    }

private class RecentBooksRig(
    val testScope: TestScope,
    val db: ListenUpDatabase,
    private val driver: WrittenDownDriver,
) {
    private val player = MutableStateFlow<PlayerSessionState>(PlayerSessionState.NothingLoaded)
    private val books =
        realBookRepository(
            db = db,
            imageStorage = mock<ImageStorage> { every { getCoverPath(any()) } returns "/covers/one.jpg" },
        )
    private val recentBooks: RecentBooks =
        RecentBooksImpl(
            playerStates = player,
            homeRepository =
                homeRepositoryOf(
                    bookRepository = books,
                    playbackPositionDao = db.playbackPositionDao(),
                    downloadRepository = FakeDownloadRepository(),
                    readingOrderParts =
                        realReadingOrderRepository(db, FakeAuthSession(userId = "u1"), testScope.backgroundScope),
                ),
            bookRepository = books,
            bookDao = db.bookDao(),
            positionDao = db.playbackPositionDao(),
            partDao = db.readingOrderPartDao(),
            partMarkDao = db.readingOrderPartMarkDao(),
        )

    /** The names shown, once followed, each time they were told of. */
    val shown = mutableListOf<List<String>>()

    /** Whether the first book shown had its cover, each time. */
    val covers = mutableListOf<Boolean>()

    /** The player has [bookId]. The first one starts the list. */
    suspend fun loaded(bookId: BookId) {
        val isFirst = player.value == PlayerSessionState.NothingLoaded
        player.value = PlayerSessionState.Loaded(bookId, PlayerPhase.Playing, isEngineBound = true)
        if (isFirst) {
            testScope.backgroundScope.launch {
                recentBooks.observe(limit = 4).collect { books ->
                    shown += books.map { it.shownTitle }
                    covers += books.firstOrNull()?.coverPath != null
                }
            }
        }
        settle()
    }

    /** Everything that was set off has run: what was heard is worked out on threads of its own, off the test's clock. */
    suspend fun settle() {
        do {
            val before = driver.count.get()
            repeat(5) {
                testScope.runCurrent()
                withContext(Dispatchers.Default) { delay(10) }
            }
        } while (driver.count.get() != before)
    }

    suspend fun queriesOf(block: suspend () -> Unit): List<String> {
        driver.queries.clear()
        block()
        return driver.queries.toList()
    }

    private var savedAt = 3_000L

    suspend fun place(
        bookId: BookId,
        positionMs: Long,
        entryId: String? = null,
    ) {
        savedAt++
        db.playbackPositionDao().save(
            PlaybackPositionEntity(
                bookId = bookId,
                positionMs = positionMs,
                playbackSpeed = 1f,
                hasCustomSpeed = false,
                updatedAt = savedAt,
                syncedAt = savedAt,
                lastPlayedAt = savedAt,
                isFinished = false,
                finishedAt = null,
                startedAt = 1L,
                readingOrderEntryId = entryId,
            ),
        )
        settle()
    }

    /** [bookId] leaves the library, and its place stays. */
    suspend fun goes(bookId: BookId) {
        db.bookDao().softDelete(bookId, deletedAt = 10, revision = 2)
        settle()
    }

    suspend fun comesBack(bookId: BookId) {
        seedPlayableBook(db, bookId, "af-${bookId.value}")
        settle()
    }

    suspend fun story(
        id: String,
        name: String,
    ) {
        db.readingOrderPartDao().upsert(
            ReadingOrderPartEntity(
                id = id,
                readingOrderId = "winter",
                bookId = tales.value,
                position = 0,
                name = name,
                firstNumber = 1,
                firstTitle = name,
                firstStartMs = 0L,
                lastNumber = 1,
                lastTitle = name,
                lastStartMs = 0L,
                endMs = 60 * MIN,
                createdAt = 1,
            ),
        )
        settle()
    }
}

/** Writes down every read of the app's own tables that runs, not only the ones that are prepared: Room keeps those. */
private class WrittenDownDriver(
    private val driver: SQLiteDriver,
) : SQLiteDriver by driver {
    val queries = CopyOnWriteArrayList<String>()

    /** How many statements of any kind have run. */
    val count = AtomicInteger()

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement = WrittenDownStatement(connection.prepare(sql), sql)
        }
    }

    private inner class WrittenDownStatement(
        private val statement: SQLiteStatement,
        private val sql: String,
    ) : SQLiteStatement by statement {
        private val isRead = sql.startsWith("SELECT") && "room_table_modification_log" !in sql
        private var hasBegun = false

        override fun step(): Boolean {
            if (!hasBegun) {
                count.incrementAndGet()
                if (isRead) queries += sql
            }
            hasBegun = true
            return statement.step()
        }

        override fun reset() {
            hasBegun = false
            statement.reset()
        }
    }
}
