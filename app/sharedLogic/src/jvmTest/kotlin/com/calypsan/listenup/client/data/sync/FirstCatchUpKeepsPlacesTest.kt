package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.SyncStreamService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.DomainDigest
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.api.sync.SyncPage
import com.calypsan.listenup.client.data.local.db.BookReadershipEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest

private const val PAGE_SIZE = 2
private val POSITIONS = SyncDomains.PLAYBACK_POSITIONS.name
private val BOOKS = SyncDomains.BOOKS.name
private val STARTED = listOf("b1", "b2", "b3", "b4")

/**
 * Places are pulled before any book, and the books that follow include the tombstones of deleted ones. No tombstone may
 * cost the listener a place, however far the pull got; and a device that already lost places gets them back by itself.
 */
class FirstCatchUpKeepsPlacesTest :
    FunSpec({
        test("a first catch-up keeps every place, though deleted books come before the books they belong to") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()

                catchUpAll()

                places() shouldContainExactlyInAnyOrder STARTED
            }
        }

        test("a first catch-up cut off among the books keeps every place, and so does the one that finishes it") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                server.failsAfter(BOOKS, pages = 1)

                catchUpAll()
                places() shouldContainExactlyInAnyOrder STARTED

                server.answersAgain()
                catchUpAll()
                places() shouldContainExactlyInAnyOrder STARTED
            }
        }

        test("a tombstone clears the cached readers of its own book only") {
            withDevice { server ->
                db.bookReadershipDao().upsertAll([reader("gone-1"), reader("not-pulled-yet")])
                server.deletedBook("gone-1", revision = 10L)

                catchUpAll()

                db.bookReadershipDao().observeForBook("gone-1").first() shouldHaveSize 0
                db.bookReadershipDao().observeForBook("not-pulled-yet").first() shouldHaveSize 1
            }
        }

        test("a device that lost places gets them back at its next reconcile, its own newer place kept, and only once") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                lose("b1", "b2", "b3")
                playedHere("b4", positionMs = 99_000L, lastPlayedAt = 9_000L)
                server.pulls.clear()

                reconcile()

                places() shouldContainExactlyInAnyOrder STARTED
                db.playbackPositionDao().get(BookId("b4"))!!.positionMs shouldBe 99_000L

                server.pulls.clear()
                reconcile()
                server.pulls.count { it == POSITIONS } shouldBe 0
            }
        }

        test("what the server can't know of hides no lost place: a speed for a book never played, or a place not sent yet") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                lose("b1", "b2")
                playedHere("speed only", positionMs = 0L, lastPlayedAt = null)
                playedHere("not sent yet", positionMs = 5_000L, lastPlayedAt = 9_000L)

                reconcile()

                places() shouldContainExactlyInAnyOrder STARTED + "not sent yet"
            }
        }

        test("a place from this device counts as soon as the server is seen to have it") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                playedHere("b5", positionMs = 5_000L, lastPlayedAt = 9_000L)
                server.place("b5", revision = 30L)
                catchUpAll()
                server.pulls.clear()

                reconcile()

                server.pulls.count { it == POSITIONS } shouldBe 0
            }
        }

        test("a shortfall that passed excuses no later one") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                server.countsExtra = 1
                reconcile()
                server.countsExtra = 0
                reconcile()
                lose("b1")

                reconcile()

                places() shouldContainExactlyInAnyOrder STARTED
            }
        }

        test("what one listener could not be sent excuses no loss of the next") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val engine = engine(scope)
                try {
                    server.countsExtra = 1
                    engine.start("first listener")
                    server.countsExtra = 0
                    lose("b1")

                    engine.start("second listener")

                    places() shouldContainExactlyInAnyOrder STARTED
                } finally {
                    engine.stopAndJoin()
                    scope.coroutineContext.job.cancelAndJoin()
                }
            }
        }

        test("a re-read that is cut off halfway finishes at the next reconcile") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                lose("b1", "b2", "b3", "b4")
                server.failsAfter(POSITIONS, pages = 1)

                reconcile()
                places() shouldContainExactlyInAnyOrder ["b1", "b2"]

                server.answersAgain()
                reconcile()
                places() shouldContainExactlyInAnyOrder STARTED
            }
        }

        test("a server that counts a place it never sends is asked for all of them once, not at every reconcile") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                catchUpAll()
                server.countsExtra = 1
                server.pulls.clear()

                reconcile()
                val afterFirst = server.pulls.count { it == POSITIONS }
                reconcile()

                (afterFirst > 0) shouldBe true
                server.pulls.count { it == POSITIONS } shouldBe afterFirst

                // One more place, here and there, leaves it exactly as short as before.
                server.place("b5", revision = 30L)
                catchUpAll()
                server.pulls.clear()
                reconcile()
                server.pulls.count { it == POSITIONS } shouldBe 0
            }
        }

        test("a place this version can't read is no reason to read them all at every reconcile") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                server.unreadablePlace(revision = 5L)
                catchUpAll()
                reconcile()
                server.pulls.clear()

                repeat(3) { reconcile() }

                places() shouldContainExactlyInAnyOrder STARTED
                server.pulls.count { it == POSITIONS } shouldBe 0
            }
        }

        test("places in deleted books, in books out of reach, and places that were removed never make a device short") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                server.place("gone-1", revision = 5L)
                server.place("never sent", revision = 6L)
                server.place("removed", revision = 7L, deletedAt = 500L)
                catchUpAll()
                server.pulls.clear()

                reconcile()

                server.pulls.count { it == POSITIONS } shouldBe 0
            }
        }

        test("a place whose book is gone is kept out of sight, in reading orders too") {
            withDevice { server ->
                server.holdsStartedBooksBehindDeletedOnes()
                server.place("gone-1", revision = 5L)
                catchUpAll()
                val asked = [BookId("b1"), BookId("gone-1")]

                db
                    .playbackPositionDao()
                    .observeAll()
                    .first()
                    .map { it.bookId.value } shouldContainExactlyInAnyOrder STARTED
                db.playbackPositionDao().readingProgress(asked).map { it.bookId.value } shouldBe ["b1"]
            }
        }
    })

private fun RevisionedServer.holdsStartedBooksBehindDeletedOnes() {
    STARTED.forEachIndexed { index, bookId -> place(bookId, revision = 1L + index) }
    deletedBook("gone-1", revision = 10L)
    deletedBook("gone-2", revision = 11L)
    book("b1", revision = 12L)
    deletedBook("gone-3", revision = 13L)
    book("b2", revision = 14L)
    book("b3", revision = 15L)
    deletedBook("gone-4", revision = 16L)
    book("b4", revision = 17L)
}

private fun withDevice(block: suspend SyncingDevice.(RevisionedServer) -> Unit) {
    val db = createInMemoryTestDatabase()
    try {
        runTest {
            val server = RevisionedServer()
            SyncingDevice(db, server).block(server)
        }
    } finally {
        db.close()
    }
}

/** This device's sync, through the real catch-up client, the real domains and the real reconciler. */
private class SyncingDevice(
    val db: ListenUpDatabase,
    server: RevisionedServer,
) {
    private val registry = ClientSyncDomainRegistry().also { val _ = registerTestSyncDomains(db = db, registry = it) }
    private val store = SyncCursorStore(db.syncCursorDao())
    private val channel = RpcChannel.forTest<SyncStreamService>(server)
    private val catchUp =
        SyncCatchUpClient(channel = channel, store = store, transactionRunner = RoomTransactionRunner(db))
    private val reconciler = SyncReconciler(registry, store, DomainDigestClient(channel), catchUp)

    suspend fun catchUpAll() {
        val _ = catchUp.catchUpAll(registry)
    }

    fun engine(scope: CoroutineScope): SyncEngine {
        val state = SyncEngineState()
        val stream = FakeIdempotencySyncStreamClient(state)
        return buildStartTestEngine(
            db = db,
            state = state,
            catchUp = catchUp,
            sse = stream,
            scope = scope,
            reconciler = reconciler,
        )
    }

    suspend fun reconcile() = reconciler.reconcileAll()

    suspend fun places(): List<String> =
        db
            .playbackPositionDao()
            .observeContinueListeningCandidates()
            .first()
            .map { it.bookId.value }

    suspend fun lose(vararg bookIds: String) = bookIds.forEach { db.playbackPositionDao().delete(BookId(it)) }

    suspend fun playedHere(
        bookId: String,
        positionMs: Long,
        lastPlayedAt: Long?,
    ) = db.playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = BookId(bookId),
            positionMs = positionMs,
            playbackSpeed = 1f,
            updatedAt = lastPlayedAt ?: 9_000L,
            lastPlayedAt = lastPlayedAt,
        ),
    )
}

/** Serves rows by revision, a few to a page, and can stop answering for a domain partway through it. */
private class RevisionedServer : FakeSyncStreamService() {
    private data class Row(
        val id: String,
        val revision: Long,
        val live: Boolean,
        val json: String,
    )

    private val rows = mutableMapOf<String, MutableList<Row>>()
    private var failing: Pair<String, Int>? = null
    private var pagesServed = 0

    /** The domain of every page asked for, in order. */
    val pulls = mutableListOf<String>()

    /** Places counted by the digest that no pull returns. */
    var countsExtra = 0

    fun place(
        bookId: String,
        revision: Long,
        deletedAt: Long? = null,
    ) {
        val payload =
            PlaybackPositionSyncPayload(
                id = "position-$bookId",
                bookId = bookId,
                positionMs = 1_000L,
                lastPlayedAt = 100L,
                finished = false,
                playbackSpeed = 1f,
                currentChapterId = null,
                revision = revision,
                updatedAt = 100L,
                createdAt = 100L,
                deletedAt = deletedAt,
            )
        rows.getOrPut(POSITIONS) { mutableListOf() } +=
            Row(payload.id, revision, live = deletedAt == null, json = contractJson.encodeToString(payload))
    }

    fun unreadablePlace(revision: Long) {
        rows.getOrPut(POSITIONS) { mutableListOf() } += Row("unreadable", revision, live = true, json = "{}")
    }

    fun book(
        id: String,
        revision: Long,
    ) = addBook(id, revision, deletedAt = null)

    fun deletedBook(
        id: String,
        revision: Long,
    ) = addBook(id, revision, deletedAt = 500L)

    private fun addBook(
        id: String,
        revision: Long,
        deletedAt: Long?,
    ) {
        rows.getOrPut(BOOKS) { mutableListOf() } +=
            Row(
                id = id,
                revision = revision,
                live = deletedAt == null,
                json = contractJson.encodeToString(bookPayload(id, revision, deletedAt)),
            )
    }

    fun failsAfter(
        domain: String,
        pages: Int,
    ) {
        failing = domain to pages
        pagesServed = 0
    }

    fun answersAgain() {
        failing = null
    }

    override suspend fun pullDomain(
        domain: String,
        since: Long,
        limit: Int,
    ): AppResult<SyncPage> {
        pulls += domain
        if (failing?.first == domain && pagesServed++ >= failing!!.second) {
            return AppResult.Failure(TransportError.NetworkUnavailable())
        }
        val remaining = rows[domain].orEmpty().filter { it.revision > since }.sortedBy { it.revision }
        val page = remaining.take(PAGE_SIZE)
        return AppResult.Success(
            SyncPage(
                domain = domain,
                items = page.map { it.json },
                nextCursor = page.lastOrNull()?.revision,
                hasMore = remaining.size > PAGE_SIZE,
            ),
        )
    }

    override suspend fun digest(
        domain: String,
        cursor: Long,
    ): AppResult<DomainDigest> {
        val live = rows[domain].orEmpty().filter { it.live && it.revision <= cursor }
        val digest = DigestComputer.compute(cursor, live.map { it.id to it.revision })
        val extra = if (domain == POSITIONS) countsExtra else 0
        return AppResult.Success(digest.copy(count = digest.count + extra))
    }
}

private fun reader(bookId: String) =
    BookReadershipEntity(
        bookId = bookId,
        userId = "reader",
        displayName = "Reader",
        avatarType = "auto",
        currentProgressPct = 10,
        finishesJson = "[]",
        observedAt = 1L,
    )

private fun bookPayload(
    id: String,
    revision: Long,
    deletedAt: Long?,
) = BookSyncPayload(
    id = id,
    libraryId = LibraryId("test-library"),
    folderId = FolderId("test-folder"),
    title = "Book $id",
    sortTitle = "Book $id",
    subtitle = null,
    description = null,
    publishYear = null,
    publisher = null,
    language = null,
    isbn = null,
    asin = null,
    abridged = false,
    explicit = false,
    totalDuration = 3_600_000L,
    cover = null,
    rootRelPath = "books/$id",
    inode = null,
    scannedAt = 1L,
    contributors = [],
    series = [],
    audioFiles = [],
    chapters = [],
    revision = revision,
    updatedAt = 100L,
    createdAt = 1L,
    deletedAt = deletedAt,
)
