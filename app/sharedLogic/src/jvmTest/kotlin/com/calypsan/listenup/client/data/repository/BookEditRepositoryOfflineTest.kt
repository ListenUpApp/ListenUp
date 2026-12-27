package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.BookEntityMapper
import com.calypsan.listenup.client.data.local.db.CollectionBookEntity
import com.calypsan.listenup.client.data.local.db.CollectionEntity
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.GenreEntity
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperation
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.ClientSyncDomainRegistry
import com.calypsan.listenup.client.data.sync.PendingOperationSender
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.OutboxInFlightQuery
import com.calypsan.listenup.client.data.sync.domains.booksDomain
import com.calypsan.listenup.client.data.sync.domains.toHandler
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.stubImageStorage
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.GenreId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/**
 * The offline-first proof for every [BookEditRepository] edit surface: with a sender that never
 * drains, each edit still (a) writes its optimistic Room merge so the UI reflects it immediately, and
 * (b) enqueues exactly one durable `books` op carrying the matching [BookMutation] variant — never a
 * [com.calypsan.listenup.api.error.ServerConnectError]. A final test drains with a recording sender to
 * prove the queued op decodes to the right mutation and is removed.
 */
class BookEditRepositoryOfflineTest :
    FunSpec({

        test("updateBook writes the optimistic title + provenance and enqueues BookMutation.Update") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Old Title")
                    val repo = db.bookEditRepository()

                    val result = repo.updateBook(bookId, BookUpdate(title = "New Title", description = "New Desc"))

                    result shouldBe AppResult.Success(Unit)
                    val book = db.bookDao().getById(bookId)
                    book?.title shouldBe "New Title"
                    book?.description shouldBe "New Desc"
                    book?.run { fieldProvenance.keys } shouldBe setOf(BookField.TITLE, BookField.DESCRIPTION)
                    book
                        ?.run { fieldProvenance.values.map { it.kind }.toSet() } shouldBe setOf(FieldSourceKind.USER)

                    val op = db.singleQueuedBooksOp()
                    val mutation = op.decodeMutation()
                    mutation.shouldBeInstanceOf<BookMutation.Update>()
                    mutation.patch.title shouldBe "New Title"
                } finally {
                    db.close()
                }
            }
        }

        test("setBookContributors links an existing contributor optimistically and enqueues SetContributors") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    db.seedContributor(ContributorId("c1"), name = "Ursula")
                    val repo = db.bookEditRepository()

                    val contributors =
                        [BookContributorInput(id = ContributorId("c1"), name = "Ursula", role = "author", position = 0)]
                    repo.setBookContributors(bookId, contributors).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    // Optimistic junction is present immediately (no drain).
                    db.contributorDao().getByBookId(bookId.value).map { it.id.value } shouldContainExactly ["c1"]

                    db.singleQueuedBooksOp().decodeMutation().shouldBeInstanceOf<BookMutation.SetContributors>()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookSeries links an existing series optimistically and enqueues SetSeries") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    db.seedSeries(SeriesId("s1"), name = "Earthsea")
                    val repo = db.bookEditRepository()

                    val series = [BookSeriesInput(id = SeriesId("s1"), name = "Earthsea", position = 1.0)]
                    repo.setBookSeries(bookId, series).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    db
                        .bookDao()
                        .getByIdWithContributors(bookId)
                        ?.run { this.series.map { it.id.value } } shouldContainExactly
                        ["s1"]
                    db.singleQueuedBooksOp().decodeMutation().shouldBeInstanceOf<BookMutation.SetSeries>()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookGenres links an existing genre optimistically and enqueues SetGenres") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    db.seedGenre("g1", name = "Fantasy")
                    val repo = db.bookEditRepository()

                    repo
                        .setBookGenres(bookId, [BookGenreInput(GenreId("g1"))])
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()

                    db.genreDao().getGenresForBook(bookId).map { it.id } shouldContainExactly ["g1"]
                    db.singleQueuedBooksOp().decodeMutation().shouldBeInstanceOf<BookMutation.SetGenres>()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookChapters writes chapters optimistically and enqueues SetChapters") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository()

                    val chapters =
                        [
                            ChapterInput(id = "ch1", title = "One", startTime = 0, duration = 1000),
                            ChapterInput(id = "ch2", title = "Two", startTime = 1000, duration = 1000),
                        ]
                    repo.setBookChapters(bookId, chapters).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    db.chapterDao().getChaptersForBook(bookId).map { it.id } shouldContainExactly
                        [ChapterId("ch1"), ChapterId("ch2")]
                    db.singleQueuedBooksOp().decodeMutation().shouldBeInstanceOf<BookMutation.SetChapters>()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookChapters rejects a non-increasing set up front: no optimistic write, no queued op") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book") // totalDuration = 3_600_000
                    val repo = db.bookEditRepository()

                    // starts 1000, 1000 — not strictly increasing (duplicate).
                    val chapters =
                        [
                            ChapterInput(id = "ch1", title = "One", startTime = 1000, duration = 500),
                            ChapterInput(id = "ch2", title = "Two", startTime = 1000, duration = 500),
                        ]
                    val result = repo.setBookChapters(bookId, chapters)

                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<BookError.InvalidInput>()
                    // Neither the optimistic Room merge nor the outbox enqueue happened.
                    db.chapterDao().getChaptersForBook(bookId).shouldBeEmpty()
                    db.pendingOperationV2Dao().nextDispatchable(maxAttempts = 5).shouldBeEmpty()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookChapters rejects a start beyond the book duration up front: no write, no op") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book") // totalDuration = 3_600_000
                    val repo = db.bookEditRepository()

                    val chapters =
                        [
                            ChapterInput(id = "ch1", title = "One", startTime = 0, duration = 1000),
                            // startTime == totalDuration is out of range (server rejects `>=`).
                            ChapterInput(id = "ch2", title = "Two", startTime = 3_600_000, duration = 1000),
                        ]
                    val result = repo.setBookChapters(bookId, chapters)

                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<BookError.InvalidInput>()
                    db.chapterDao().getChaptersForBook(bookId).shouldBeEmpty()
                    db.pendingOperationV2Dao().nextDispatchable(maxAttempts = 5).shouldBeEmpty()
                } finally {
                    db.close()
                }
            }
        }

        test("deleteBookCover clears the cover pointer optimistically and enqueues DeleteCover") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book", coverHash = "hash", coverDownloadedAt = Timestamp(42L))
                    val repo = db.bookEditRepository()

                    repo.deleteBookCover(bookId).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    val book = db.bookDao().getById(bookId)
                    book?.coverHash.shouldBeNull()
                    book?.coverDownloadedAt.shouldBeNull()
                    db.singleQueuedBooksOp().decodeMutation() shouldBe BookMutation.DeleteCover
                } finally {
                    db.close()
                }
            }
        }

        test("setBookCollections diffs membership optimistically and enqueues SetCollections") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    // Book currently in collection "old"; target set is "new" only.
                    db.seedCollection("old")
                    db.seedCollection("new")
                    db.collectionBookDao().upsert(
                        CollectionBookEntity(
                            collectionId = "old",
                            bookId = bookId.value,
                            syncId = "old:${bookId.value}",
                            createdAt = 1L,
                        ),
                    )
                    val repo = db.bookEditRepository()

                    repo.setBookCollections(bookId, ["new"]).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    db.collectionBookDao().liveNormalCollectionIdsForBook(bookId.value) shouldContainExactly ["new"]
                    db.singleQueuedBooksOp().decodeMutation().shouldBeInstanceOf<BookMutation.SetCollections>()
                } finally {
                    db.close()
                }
            }
        }

        // The diff itself touches NORMAL memberships only; the system ones are re-derived afterwards,
        // as the server does (`CollectionServiceImpl.reconcileSystemMembership`). Curating a held book
        // IS releasing it there, so the optimistic write releases it too — keeping the INBOX row live
        // would show a held badge the echo then takes away.
        test("setBookCollections curating a held book releases it, as the server does") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, "book1")
                HeldBookFixture.hold(db, "book1")
                db.seedCollection("c1")
                val repo = db.bookEditRepository()

                repo.setBookCollections(BookId("book1"), ["c1"]).shouldBeInstanceOf<AppResult.Success<Unit>>()

                db.collectionBookDao().heldBookIds().shouldBeEmpty()
                db
                    .collectionBookDao()
                    .findByKey(HeldBookFixture.INBOX, "book1")
                    .shouldNotBeNull()
                    .deletedAt
                    .shouldNotBeNull()
                db
                    .collectionBookDao()
                    .findByKey("c1", "book1")
                    .shouldNotBeNull()
                    .deletedAt
                    .shouldBeNull()
            }
        }

        test("setBookCollections on a held book with an unchanged set leaves it held") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, "book1")
                HeldBookFixture.hold(db, "book1")
                val repo = db.bookEditRepository()

                repo.setBookCollections(BookId("book1"), []).shouldBeInstanceOf<AppResult.Success<Unit>>()

                db.collectionBookDao().heldBookIds() shouldContainExactly ["book1"]
            }
        }

        test("a stale books echo does NOT revert an optimistic set-op while its op is queued") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    db.seedGenre("g1", name = "Fantasy")
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = PendingOperationSender { AppResult.Success(Unit) },
                        )
                    val handler =
                        booksDomain(database = db, mapper = BookEntityMapper(), imageStorage = stubImageStorage())
                            .toHandler(
                                RoomTransactionRunner(db),
                                ClientSyncDomainRegistry(),
                                OutboxInFlightQuery(queue::hasQueuedOpFor),
                            )
                    val repo = db.bookEditRepository(queue)

                    // Optimistic set-op: genre g1 linked, `books` op in flight.
                    repo.setBookGenres(bookId, [BookGenreInput(GenreId("g1"))])
                    db.genreDao().getGenresForBook(bookId).map { it.id } shouldContainExactly ["g1"]

                    // A stale echo (server's pre-edit state, no genres) MUST be shielded.
                    handler.onEvent(bookUpdatedEvent(bookId.value, revision = 2))
                    db.genreDao().getGenresForBook(bookId).map { it.id } shouldContainExactly ["g1"]

                    // Once the op drains (removed), the next echo applies and the book converges.
                    db.pendingOperationV2Dao().deleteAll()
                    handler.onEvent(bookUpdatedEvent(bookId.value, revision = 3))
                    db.genreDao().getGenresForBook(bookId).shouldBeEmpty()
                } finally {
                    db.close()
                }
            }
        }

        test("draining a queued set-op decodes to the right mutation and removes the op") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    db.seedGenre("g1", name = "Fantasy")

                    var dispatched: BookMutation? = null
                    val recordingSender =
                        PendingOperationSender { op: PendingOperation ->
                            dispatched = contractJson.decodeFromString(BookMutation.serializer(), op.payload)
                            AppResult.Success(Unit)
                        }
                    val queue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = recordingSender)
                    val repo = db.bookEditRepository(queue)

                    repo.setBookGenres(bookId, [BookGenreInput(GenreId("g1"))])
                    queue.drain()

                    dispatched.shouldBeInstanceOf<BookMutation.SetGenres>()
                    db.pendingOperationV2Dao().nextDispatchable(maxAttempts = 5).shouldBeEmpty()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookTierLabels writes both names optimistically and enqueues SetTierLabels") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository()

                    val result = repo.setBookTierLabels(bookId, bookTierLabel = "Volume", partTierLabel = "Sequence")

                    result shouldBe AppResult.Success(Unit)
                    val book = db.bookDao().getById(bookId)
                    book?.bookTierLabel shouldBe "Volume"
                    book?.partTierLabel shouldBe "Sequence"

                    val mutation = db.singleQueuedBooksOp().decodeMutation()
                    mutation.shouldBeInstanceOf<BookMutation.SetTierLabels>()
                    mutation.bookTierLabel shouldBe "Volume"
                    mutation.partTierLabel shouldBe "Sequence"
                } finally {
                    db.close()
                }
            }
        }

        test("setBookTierLabels clears a name offline — null is a value, not 'leave it alone'") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository()
                    repo.setBookTierLabels(bookId, "Volume", "Sequence")

                    repo.setBookTierLabels(bookId, bookTierLabel = null, partTierLabel = "Part")

                    val book = db.bookDao().getById(bookId)
                    book?.bookTierLabel.shouldBeNull()
                    book?.partTierLabel shouldBe "Part"
                } finally {
                    db.close()
                }
            }
        }

        test("setBookTierLabels refuses a blank name locally rather than queueing a doomed op") {
            // Without the local check the blank would be written to Room, shown as saved, and only
            // refused when the outbox eventually drained — a failure arriving minutes later,
            // attached to nothing the user was doing.
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository()

                    val result = repo.setBookTierLabels(bookId, bookTierLabel = "  ", partTierLabel = null)

                    result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<BookError.InvalidInput>()
                    db
                        .bookDao()
                        .getById(bookId)
                        ?.bookTierLabel
                        .shouldBeNull()
                    db.pendingOperationV2Dao().nextDispatchable(maxAttempts = 5).shouldBeEmpty()
                } finally {
                    db.close()
                }
            }
        }

        test("setBookChapters carries section headers into the optimistic Room write") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository()

                    repo.setBookChapters(
                        bookId,
                        [
                            ChapterInput(
                                id = "ch1",
                                title = "Prologue",
                                startTime = 0L,
                                duration = 100L,
                                partTitle = "Part One",
                                bookTitle = "Book One",
                            ),
                            ChapterInput(id = "ch2", title = "Chapter 1", startTime = 100L, duration = 100L),
                        ],
                    )

                    val chapters = db.chapterDao().getChaptersForBook(bookId)
                    chapters.single { it.id == ChapterId("ch1") }.partTitle shouldBe "Part One"
                    chapters.single { it.id == ChapterId("ch1") }.bookTitle shouldBe "Book One"
                    chapters.single { it.id == ChapterId("ch2") }.partTitle.shouldBeNull()
                } finally {
                    db.close()
                }
            }
        }

        test("on a server that keeps no part and book titles, neither this device nor the queued edit has them") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository(server = FakeServerSupport(serverRunning("0.9.1")))
                    val plain = ChapterInput(id = "ch1", title = "One", startTime = 0, duration = 1000)

                    repo
                        .setBookChapters(bookId, [plain.copy(partTitle = "Part I", bookTitle = "Book I")])
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()

                    val shown = db.chapterDao().getChaptersForBook(bookId).single()
                    shown.title shouldBe "One"
                    shown.partTitle.shouldBeNull()
                    shown.bookTitle.shouldBeNull()
                    db.singleQueuedBooksOp().decodeMutation() shouldBe BookMutation.SetChapters([plain])
                } finally {
                    db.close()
                }
            }
        }

        test("a choice for the track below a part shows at once, and an edit that says nothing about it leaves it") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository()
                    val opener = ChapterInput(id = "ch1", title = "One", startTime = 0, duration = 1000, partTitle = "Part I")

                    val _ = repo.setBookChapters(bookId, [opener.copy(partOpening = PartOpening.MERGED)])
                    db
                        .chapterDao()
                        .getChaptersForBook(bookId)
                        .single()
                        .partOpening shouldBe PartOpening.MERGED

                    val _ = repo.setBookChapters(bookId, [opener.copy(title = "First")])
                    val renamed = db.chapterDao().getChaptersForBook(bookId).single()
                    renamed.title shouldBe "First"
                    renamed.partOpening shouldBe PartOpening.MERGED
                } finally {
                    db.close()
                }
            }
        }

        test("a server too old to keep the choice still gets the chapters and the part titles") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val bookId = BookId("book1")
                    db.seedBook(bookId, title = "Book")
                    val repo = db.bookEditRepository(server = FakeServerSupport(serverRunning("0.9.21")))
                    val opener = ChapterInput(id = "ch1", title = "One", startTime = 0, duration = 1000, partTitle = "Part I")

                    val _ = repo.setBookChapters(bookId, [opener.copy(partOpening = PartOpening.MERGED)])

                    db
                        .chapterDao()
                        .getChaptersForBook(bookId)
                        .single()
                        .partOpening shouldBe PartOpening.AUTOMATIC
                    db.singleQueuedBooksOp().decodeMutation() shouldBe BookMutation.SetChapters([opener])
                } finally {
                    db.close()
                }
            }
        }
    })

// ── Helpers ──────────────────────────────────────────────────────────────────

private fun <T> List<T>.shouldBeEmpty() {
    if (isNotEmpty()) throw AssertionError("expected empty list but was $this")
}

private fun ListenUpDatabase.bookEditRepository(
    queue: PendingOperationQueue =
        PendingOperationQueue(
            dao = pendingOperationV2Dao(),
            sender = PendingOperationSender { AppResult.Success(Unit) },
        ),
    server: FakeServerSupport = FakeServerSupport(),
): BookEditRepository =
    BookEditRepositoryImpl(
        offlineEditor =
            OfflineEditor(
                pendingQueue = queue,
                transactionRunner = RoomTransactionRunner(this),
                authSession = FakeAuthSession(userId = "u1"),
            ),
        localApply =
            BookMutationLocalApply(
                bookDao = bookDao(),
                bookContributorDao = bookContributorDao(),
                contributorDao = contributorDao(),
                bookSeriesDao = bookSeriesDao(),
                seriesDao = seriesDao(),
                genreDao = genreDao(),
                chapterDao = chapterDao(),
                collectionBookDao = collectionBookDao(),
            ),
        bookDao = bookDao(),
        server = server,
    )

private suspend fun ListenUpDatabase.singleQueuedBooksOp(): PendingOperationV2Entity {
    val ops = pendingOperationV2Dao().nextDispatchable(maxAttempts = 5)
    ops.size shouldBe 1
    ops.single().domainName shouldBe OutboxChannels.Books.name
    return ops.single()
}

private fun PendingOperationV2Entity.decodeMutation(): BookMutation = contractJson.decodeFromString(BookMutation.serializer(), payload)

private suspend fun ListenUpDatabase.seedBook(
    id: BookId,
    title: String,
    coverHash: String? = null,
    coverDownloadedAt: Timestamp? = null,
) = bookDao().upsert(
    BookEntity(
        id = id,
        libraryId = LibraryId("lib1"),
        folderId = FolderId("folder1"),
        title = title,
        coverHash = coverHash,
        coverDownloadedAt = coverDownloadedAt,
        totalDuration = 3_600_000L,
        createdAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
    ),
)

private suspend fun ListenUpDatabase.seedContributor(
    id: ContributorId,
    name: String,
) = contributorDao().upsert(
    ContributorEntity(
        id = id,
        name = name,
        description = null,
        imagePath = null,
        createdAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
    ),
)

private suspend fun ListenUpDatabase.seedSeries(
    id: SeriesId,
    name: String,
) = seriesDao().upsert(
    SeriesEntity(
        id = id,
        name = name,
        description = null,
        createdAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
    ),
)

private suspend fun ListenUpDatabase.seedGenre(
    id: String,
    name: String,
) = genreDao().upsert(
    GenreEntity(
        id = id,
        name = name,
        slug = name.lowercase(),
        path = "/${name.lowercase()}",
        parentId = null,
        depth = 0,
        sortOrder = 0,
        revision = 0L,
        deletedAt = null,
        createdAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
    ),
)

/** A stale `books` SSE echo carrying no genres — applying it would clear the book's genres. */
private fun bookUpdatedEvent(
    id: String,
    revision: Long,
): SyncEvent.Updated<BookSyncPayload> {
    val payload =
        BookSyncPayload(
            id = id,
            libraryId = LibraryId("lib1"),
            folderId = FolderId("folder1"),
            title = "Book",
            sortTitle = "Book",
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
            updatedAt = revision * 100L,
            createdAt = 1L,
            deletedAt = null,
        )
    return SyncEvent.Updated(id = id, revision = revision, occurredAt = payload.updatedAt, payload = payload)
}

private suspend fun ListenUpDatabase.seedCollection(id: String) =
    collectionDao().upsert(
        CollectionEntity(
            id = id,
            libraryId = "lib1",
            ownerId = "u1",
            name = "Collection $id",
            isInbox = false,
            updatedAt = 0L,
        ),
    )
