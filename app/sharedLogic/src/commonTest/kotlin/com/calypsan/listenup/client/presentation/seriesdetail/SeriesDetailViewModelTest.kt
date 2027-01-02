package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesChild
import com.calypsan.listenup.client.domain.model.SeriesLineage
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.SeriesEditRepository
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.client.presentation.seriesedit.PendingSubSeriesMove
import com.calypsan.listenup.core.SeriesId
import dev.mokkery.everySuspend
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class SeriesDetailViewModelTest :
    FunSpec({

        val testDispatcher = StandardTestDispatcher()

        class TestFixture {
            val seriesRepository: SeriesRepository = mock()
            val imageRepository: ImageRepository = mock()
            val playbackPositionRepository: PlaybackPositionRepository = mock()
            val seriesFlow = MutableStateFlow<SeriesWithBooks?>(null)
            val positionsFlow = MutableStateFlow<Map<BookId, PlaybackPosition>>(emptyMap())
            val lineageFlow = MutableStateFlow(SeriesLineage.Flat)
            val permissions = FakePermissionsRepository()
            val networkMonitor: NetworkMonitor = mock()
            val seriesEditRepository: SeriesEditRepository = mock()
            val online = MutableStateFlow(true)
            val hierarchyFlow = MutableStateFlow(SeriesHierarchy.Empty)

            fun build(): SeriesDetailViewModel =
                SeriesDetailViewModel(
                    seriesRepository = seriesRepository,
                    readingOrderRepository = FakeReadingOrderRepository(),
                    bookRepository = FakeBookRepository(),
                    imageRepository = imageRepository,
                    playbackPositionRepository = playbackPositionRepository,
                    permissionsRepository = permissions,
                    userRepository = FakeUserRepository(),
                    networkMonitor = networkMonitor,
                    availabilities = FakeFeatureAvailabilities(),
                    seriesEditRepository = seriesEditRepository,
                    errorBus = ErrorBus(),
                )
        }

        fun createFixture(): TestFixture {
            val fixture = TestFixture()
            every { fixture.seriesRepository.observeSeriesWithBooks(any()) } returns fixture.seriesFlow
            every { fixture.seriesRepository.observeSeriesLineage(any()) } returns fixture.lineageFlow
            every { fixture.imageRepository.seriesCoverExists(any()) } returns false
            every { fixture.imageRepository.ensureSeriesCoverCached(any()) } returns Unit
            every { fixture.playbackPositionRepository.observeAll() } returns fixture.positionsFlow
            every { fixture.networkMonitor.onlineFlow } returns fixture.online
            every { fixture.seriesRepository.observeHierarchy() } returns fixture.hierarchyFlow
            return fixture
        }

        fun createPosition(
            bookId: String,
            positionMs: Long = 0L,
            isFinished: Boolean = false,
        ): PlaybackPosition =
            PlaybackPosition(
                bookId = bookId,
                positionMs = positionMs,
                playbackSpeed = 1.0f,
                hasCustomSpeed = false,
                volumeBoostDb = 0f,
                hasCustomBoost = false,
                measuredGainDb = null,
                updatedAtMs = 0L,
                syncedAtMs = null,
                lastPlayedAtMs = null,
                isFinished = isFinished,
            )

        fun createSeries(
            id: String = "series-1",
            name: String = "Test Series",
            description: String? = "A great series",
        ): Series =
            Series(
                id =
                    com.calypsan.listenup.core
                        .SeriesId(id),
                name = name,
                description = description,
                createdAt = Timestamp(1_704_067_200_000L),
            )

        fun createBook(
            id: String = "book-1",
            title: String = "Test Book",
            seriesSequence: Double? = 1.0,
            seriesId: String = "series-1",
            seriesName: String = "Test Series",
        ): BookListItem =
            BookListItem(
                id = BookId(id),
                libraryId = LibraryId("test-library"),
                folderId = FolderId("test-folder"),
                title = title,
                subtitle = null,
                authors = [BookContributor(id = "author-1", name = "Author", roles = ["Author"])],
                narrators = [],
                duration = 3_600_000L,
                coverPath = null,
                addedAt = Timestamp(1_704_067_200_000L),
                updatedAt = Timestamp(1_704_067_200_000L),
                series = [BookSeries(seriesId = seriesId, seriesName = seriesName, sequence = seriesSequence)],
            )

        fun createSeriesWithBooks(
            series: Series,
            books: List<BookListItem>,
            bookSequences: Map<String, Double?> = emptyMap(),
        ): SeriesWithBooks =
            SeriesWithBooks(
                series = series,
                books = books,
                bookSequences = bookSequences,
            )

        beforeTest {
            Dispatchers.setMain(testDispatcher)
        }

        afterTest {
            Dispatchers.resetMain()
        }

        // ========== Initial State ==========

        test("initial state is Idle pre-loadSeries") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }
                advanceUntilIdle()

                viewModel.state.value shouldBe SeriesDetailUiState.Idle
            }
        }

        // ========== Missing series cover ==========

        // Opens the screen and drives several state emissions (every playback tick rebuilds the state).
        fun TestScope.openWithEmissions(
            fixture: TestFixture,
            series: Series,
        ) {
            val viewModel = fixture.build()
            backgroundScope.launch { viewModel.state.collect { } }
            viewModel.loadSeries("series-1")
            fixture.seriesFlow.value = createSeriesWithBooks(series, [createBook()], mapOf("book-1" to 1.0))
            testScheduler.advanceUntilIdle()
            repeat(3) { tick ->
                fixture.positionsFlow.value =
                    mapOf(BookId("book-1") to createPosition("book-1", positionMs = 1000L * (tick + 1)))
                testScheduler.advanceUntilIdle()
            }
        }

        test("a missing local cover with a server cover is requested exactly once across many emissions") {
            runTest {
                val fixture = createFixture()
                openWithEmissions(fixture, createSeries().copy(coverPath = "/covers/series-1.jpg"))

                verify(VerifyMode.exactly(1)) { fixture.imageRepository.ensureSeriesCoverCached("series-1") }
            }
        }

        test("a local cover that exists is not requested") {
            runTest {
                val fixture = createFixture()
                every { fixture.imageRepository.seriesCoverExists(any()) } returns true
                every { fixture.imageRepository.getSeriesCoverPath(any()) } returns "/local/series-1.jpg"
                openWithEmissions(fixture, createSeries().copy(coverPath = "/covers/series-1.jpg"))

                verify(VerifyMode.not) { fixture.imageRepository.ensureSeriesCoverCached(any()) }
            }
        }

        test("a series with no server cover is not requested") {
            runTest {
                val fixture = createFixture()
                openWithEmissions(fixture, createSeries())

                verify(VerifyMode.not) { fixture.imageRepository.ensureSeriesCoverCached(any()) }
            }
        }

        // ========== Load Series ==========

        test("loadSeries success populates series data") {
            runTest {
                val fixture = createFixture()
                val series = createSeries(name = "Epic Fantasy Series", description = "An epic adventure")
                val book = createBook(id = "book-1", title = "Book One")
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book],
                        bookSequences = mapOf("book-1" to 1.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.seriesName shouldBe "Epic Fantasy Series"
                state.seriesDescription shouldBe "An epic adventure"
                state.books.size shouldBe 1
                state.books[0].title shouldBe "Book One"
            }
        }

        test("loadSeries not found sets error state") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("nonexistent")
                fixture.seriesFlow.value = null
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Error>()
                state.message shouldBe "Series not found"
            }
        }

        test("loadSeries sorts books by sequence number") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", title = "Book One", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", title = "Book Two", seriesSequence = 2.0)
                val book3 = createBook(id = "book-3", title = "Book Three", seriesSequence = 1.5)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book2, book3, book1],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0, "book-3" to 1.5),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.books.size shouldBe 3
                state.books[0].title shouldBe "Book One"
                state.books[1].title shouldBe "Book Three"
                state.books[2].title shouldBe "Book Two"
            }
        }

        test("loadSeries handles books with null sequence") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", title = "Numbered Book", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", title = "Unnumbered Book", seriesSequence = null)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book2, book1],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to null),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.books.size shouldBe 2
                state.books[0].title shouldBe "Numbered Book"
                state.books[1].title shouldBe "Unnumbered Book"
            }
        }

        test("loadSeries handles null series description") {
            runTest {
                val fixture = createFixture()
                val series = createSeries(description = null)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value = createSeriesWithBooks(series = series, books = [])
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.seriesDescription shouldBe null
            }
        }

        test("loadSeries handles empty books list") {
            runTest {
                val fixture = createFixture()
                val series = createSeries(name = "Empty Series")
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value = createSeriesWithBooks(series = series, books = [])
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.seriesName shouldBe "Empty Series"
                state.books.isEmpty() shouldBe true
            }
        }

        test("loadSeries updates when flow emits new value") {
            runTest {
                val fixture = createFixture()
                val series1 = createSeries(name = "Original Name")
                val series2 = createSeries(name = "Updated Name")
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value = createSeriesWithBooks(series = series1, books = [])
                advanceUntilIdle()
                val first = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                first.seriesName shouldBe "Original Name"

                fixture.seriesFlow.value = createSeriesWithBooks(series = series2, books = [])
                advanceUntilIdle()

                val second = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                second.seriesName shouldBe "Updated Name"
            }
        }

        // ========== G2 — resolveCoverPath priority tests ==========

        test("resolveCoverPath uses series.coverPath when no local file and no book covers") {
            // No local disk file, series has coverPath → should surface series.coverPath.
            runTest {
                val fixture = createFixture()
                every { fixture.imageRepository.seriesCoverExists(any()) } returns false
                val series =
                    Series(
                        id =
                            com.calypsan.listenup.core
                                .SeriesId("series-1"),
                        name = "Stormlight",
                        description = null,
                        createdAt = Timestamp(0L),
                        coverPath = ".listenup-meta/series/stormlight.jpg",
                        asin = null,
                    )
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value = createSeriesWithBooks(series = series, books = [])
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.coverPath shouldBe ".listenup-meta/series/stormlight.jpg"
            }
        }

        test("resolveCoverPath prefers local disk over series.coverPath") {
            // Local file exists → use local path, not series.coverPath.
            runTest {
                val fixture = createFixture()
                every { fixture.imageRepository.seriesCoverExists(any()) } returns true
                every { fixture.imageRepository.getSeriesCoverPath(any()) } returns "/local/series-1.jpg"
                val series =
                    Series(
                        id =
                            com.calypsan.listenup.core
                                .SeriesId("series-1"),
                        name = "Mistborn",
                        description = null,
                        createdAt = Timestamp(0L),
                        coverPath = ".listenup-meta/series/mistborn.jpg",
                        asin = null,
                    )
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value = createSeriesWithBooks(series = series, books = [])
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.coverPath shouldBe "/local/series-1.jpg"
            }
        }

        test("resolveCoverPath falls back to first book cover when series has no coverPath") {
            // No local file, series.coverPath is null → first book's coverPath.
            runTest {
                val fixture = createFixture()
                every { fixture.imageRepository.seriesCoverExists(any()) } returns false
                val series =
                    Series(
                        id =
                            com.calypsan.listenup.core
                                .SeriesId("series-1"),
                        name = "Cosmere",
                        description = null,
                        createdAt = Timestamp(0L),
                        coverPath = null,
                        asin = null,
                    )
                val book = createBook(id = "book-1", title = "Way of Kings").copy(coverPath = "/books/wok.jpg")
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book],
                        bookSequences = mapOf("book-1" to 1.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.coverPath shouldBe "/books/wok.jpg"
            }
        }

        // ========== Progress, finished count, resume target, author ==========

        test("seriesAuthors aggregates the unique authors across every book, deduped by id in first-appearance order") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                // Wheel of Time shape: Jordan writes the early books, Sanderson joins later; the
                // co-authored book lists both. The aggregate must keep first-appearance order and
                // drop the duplicate Jordan entry — not collapse to just the first book's author.
                val jordan = BookContributor(id = "a-jordan", name = "Robert Jordan", roles = ["Author"])
                val sanderson = BookContributor(id = "a-sanderson", name = "Brandon Sanderson", roles = ["Author"])
                val book1 = createBook(id = "book-1", seriesSequence = 1.0).copy(authors = [jordan])
                val book2 = createBook(id = "book-2", seriesSequence = 2.0).copy(authors = [jordan])
                val book3 =
                    createBook(id = "book-3", seriesSequence = 3.0).copy(authors = [jordan, sanderson])
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2, book3],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0, "book-3" to 3.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.seriesAuthors shouldBe [jordan, sanderson]
            }
        }

        test("finished books are flagged and counted; in-progress book exposes its fraction") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", title = "One", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", title = "Two", seriesSequence = 2.0)
                val book3 = createBook(id = "book-3", title = "Three", seriesSequence = 3.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                // book duration is 3_600_000ms; 1_800_000ms = 50% in progress.
                fixture.positionsFlow.value =
                    mapOf(
                        BookId("book-1") to createPosition("book-1", isFinished = true),
                        BookId("book-2") to createPosition("book-2", positionMs = 1_800_000L),
                    )
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2, book3],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0, "book-3" to 3.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.finishedBookIds shouldBe setOf(BookId("book-1"))
                state.finishedCount shouldBe 1
                state.bookProgress.getValue(BookId("book-2")).fraction shouldBe (0.5f plusOrMinus 0.001f)
                state.bookProgress.getValue(BookId("book-2")).percent shouldBe 50
                state.bookProgress.containsKey(BookId("book-1")) shouldBe false
                state.bookProgress.containsKey(BookId("book-3")) shouldBe false
            }
        }

        test("resumeTarget is the first in-progress book") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", seriesSequence = 2.0)
                val book3 = createBook(id = "book-3", seriesSequence = 3.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.positionsFlow.value =
                    mapOf(
                        BookId("book-1") to createPosition("book-1", isFinished = true),
                        BookId("book-2") to createPosition("book-2", positionMs = 900_000L),
                    )
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2, book3],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0, "book-3" to 3.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.resumeTarget shouldBe BookId("book-2")
            }
        }

        test("resumeTarget is the first unstarted book when none are in progress") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", seriesSequence = 2.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.positionsFlow.value =
                    mapOf(BookId("book-1") to createPosition("book-1", isFinished = true))
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.resumeTarget shouldBe BookId("book-2")
            }
        }

        // Every platform takes its Start/Continue verb from resumeBook.hasStarted, on a flat page too.
        test("a flat series with Book 1 finished resumes Book 2 as a Continue, not a Start") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", seriesSequence = 2.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.positionsFlow.value =
                    mapOf(BookId("book-1") to createPosition("book-1", isFinished = true))
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0),
                    )
                advanceUntilIdle()

                val resume =
                    viewModel.state.value
                        .shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                        .resumeBook
                resume?.bookId shouldBe "book-2"
                resume?.sequence shouldBe "2"
                resume?.hasStarted shouldBe true
            }
        }

        test("an untouched flat series starts Book 1") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", seriesSequence = 2.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0),
                    )
                advanceUntilIdle()

                val resume =
                    viewModel.state.value
                        .shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                        .resumeBook
                resume?.bookId shouldBe "book-1"
                resume?.hasStarted shouldBe false
            }
        }

        test("resumeTarget is null when every book is finished") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val book1 = createBook(id = "book-1", seriesSequence = 1.0)
                val book2 = createBook(id = "book-2", seriesSequence = 2.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.positionsFlow.value =
                    mapOf(
                        BookId("book-1") to createPosition("book-1", isFinished = true),
                        BookId("book-2") to createPosition("book-2", isFinished = true),
                    )
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series = series,
                        books = [book1, book2],
                        bookSequences = mapOf("book-1" to 1.0, "book-2" to 2.0),
                    )
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.finishedCount shouldBe 2
                state.resumeTarget shouldBe null
            }
        }

        // ========== seriesNarrator ==========

        test("seriesNarrator surfaces the first book's first narrator") {
            runTest {
                val fixture = createFixture()
                val series = createSeries(id = "s1")
                val book =
                    createBook(id = "b1").copy(
                        narrators =
                            [
                                BookContributor(id = "n1", name = "Robert Glenister", roles = ["Narrator"]),
                            ],
                    )
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("s1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(series, [book], mapOf("b1" to 1.0))
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                state.seriesNarrator shouldBe "Robert Glenister"
            }
        }

        // ========== #962 — series hierarchy ==========

        test("a flat series is unchanged: no breadcrumb, no sub-series, books by sequence") {
            runTest {
                val fixture = createFixture()
                val series = createSeries()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value =
                    createSeriesWithBooks(
                        series,
                        books = [createBook("b2", seriesSequence = 2.0), createBook("b1", seriesSequence = 1.0)],
                        bookSequences = mapOf("b1" to 1.0, "b2" to 2.0),
                    )
                advanceUntilIdle()

                val ready = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                ready.ancestors shouldBe []
                ready.childSeries shouldBe []
                ready.books.map { it.id.value } shouldBe ["b1", "b2"]
            }
        }

        test("a parent series shows its whole subtree in series order, with a breadcrumb") {
            runTest {
                val fixture = createFixture()
                val cosmere = createSeries(id = "cosmere", name = "Cosmere")
                val universe = createSeries(id = "sanderson", name = "Sanderson")
                val mistborn = createSeries(id = "mistborn", name = "Mistborn")
                val finalEmpire = createBook("final-empire", seriesId = "mistborn", seriesSequence = 1.0)
                val well = createBook("well", seriesId = "mistborn", seriesSequence = 2.0)
                val warbreaker = createBook("warbreaker", seriesId = "cosmere", seriesSequence = null)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("cosmere")
                fixture.seriesFlow.value = createSeriesWithBooks(cosmere, books = [warbreaker])
                fixture.lineageFlow.value =
                    SeriesLineage(
                        ancestors = [universe],
                        children = [SeriesChild(mistborn, bookIds = ["final-empire", "well"])],
                        subtreeBooks = [finalEmpire, well, warbreaker],
                    )
                fixture.positionsFlow.value =
                    mapOf(BookId("final-empire") to createPosition("final-empire", isFinished = true))
                advanceUntilIdle()

                val ready = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                ready.ancestors shouldBe [SeriesCrumb(id = "sanderson", name = "Sanderson")]
                ready.books.map { it.id.value } shouldBe ["final-empire", "well", "warbreaker"]
                ready.childSeries shouldBe
                    [ChildSeriesUi(id = "mistborn", name = "Mistborn", coverPath = null, bookCount = 2, finishedCount = 1)]
                ready.resumeTarget shouldBe BookId("well")
            }
        }

        // ========== Series hierarchy screens ==========

        fun cosmereLineage(
            era1Books: List<String>,
            era2Books: List<String>,
            own: List<String>,
        ) = SeriesLineage(
            ancestors = [],
            children =
                [
                    SeriesChild(
                        series = createSeries(id = "mistborn", name = "Mistborn"),
                        bookIds = era1Books + era2Books,
                        children =
                            [
                                SeriesChild(createSeries(id = "era1", name = "Mistborn Era 1"), era1Books, era1Books),
                                SeriesChild(createSeries(id = "era2", name = "Mistborn Era 2"), era2Books, era2Books),
                            ],
                    ),
                ],
            subtreeBooks = [],
            ownBookIds = own,
        )

        test("a parent page groups its books under its sub-series, and Continue names the book and where it sits") {
            runTest {
                val fixture = createFixture()
                val fe = createBook("fe", title = "The Final Empire", seriesId = "era1", seriesSequence = 1.0)
                val hero = createBook("hero", title = "The Hero of Ages", seriesId = "era1", seriesSequence = 3.0)
                val alloy = createBook("alloy", title = "The Alloy of Law", seriesId = "era2", seriesSequence = 1.0)
                val warbreaker = createBook("warbreaker", title = "Warbreaker", seriesId = "cosmere", seriesSequence = null)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("cosmere")
                fixture.seriesFlow.value = createSeriesWithBooks(createSeries(id = "cosmere", name = "Cosmere"), books = [warbreaker])
                fixture.lineageFlow.value =
                    cosmereLineage(["fe", "hero"], ["alloy"], ["warbreaker"])
                        .copy(subtreeBooks = [fe, hero, alloy, warbreaker])
                fixture.positionsFlow.value =
                    mapOf(
                        BookId("fe") to createPosition("fe", isFinished = true),
                        BookId("hero") to createPosition("hero", positionMs = 600_000L),
                    )
                advanceUntilIdle()

                val ready = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                ready.isGrouped shouldBe true
                ready.bookSections.map { it.kind to it.title } shouldBe
                    [
                        SeriesSectionKind.SUB_SERIES to "Mistborn",
                        SeriesSectionKind.SUB_SERIES to "Mistborn Era 1",
                        SeriesSectionKind.SUB_SERIES to "Mistborn Era 2",
                        SeriesSectionKind.OWN_BOOKS to "Cosmere",
                    ]
                ready.resumeBook shouldBe
                    SeriesResumeUi(
                        bookId = "hero",
                        title = "The Hero of Ages",
                        seriesName = "Mistborn Era 1",
                        sequence = "3",
                        hasStarted = true,
                    )
                ready.childSeries.single().subSeriesCount shouldBe 2
            }
        }

        test("an unstarted parent page's button starts the first book, and says where it sits") {
            runTest {
                val fixture = createFixture()
                val fe = createBook("fe", title = "The Final Empire", seriesId = "era1", seriesSequence = 1.0)
                val alloy = createBook("alloy", title = "The Alloy of Law", seriesId = "era2", seriesSequence = 1.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("cosmere")
                fixture.seriesFlow.value = createSeriesWithBooks(createSeries(id = "cosmere", name = "Cosmere"), books = [])
                fixture.lineageFlow.value =
                    cosmereLineage(["fe"], ["alloy"], []).copy(subtreeBooks = [fe, alloy])
                advanceUntilIdle()

                val ready = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                ready.resumeBook shouldBe
                    SeriesResumeUi(
                        bookId = "fe",
                        title = "The Final Empire",
                        seriesName = "Mistborn Era 1",
                        sequence = "1",
                        hasStarted = false,
                    )
            }
        }

        test("a finished book anywhere in the series makes the next one a Continue, not a Start") {
            runTest {
                val fixture = createFixture()
                val fe = createBook("fe", title = "The Final Empire", seriesId = "era1", seriesSequence = 1.0)
                val alloy = createBook("alloy", title = "The Alloy of Law", seriesId = "era2", seriesSequence = 1.0)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("cosmere")
                fixture.seriesFlow.value = createSeriesWithBooks(createSeries(id = "cosmere", name = "Cosmere"), books = [])
                fixture.lineageFlow.value =
                    cosmereLineage(["fe"], ["alloy"], []).copy(subtreeBooks = [fe, alloy])
                fixture.positionsFlow.value = mapOf(BookId("fe") to createPosition("fe", isFinished = true))
                advanceUntilIdle()

                val resume =
                    viewModel.state.value
                        .shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                        .resumeBook
                resume?.bookId shouldBe "alloy"
                resume?.hasStarted shouldBe true
            }
        }

        test("a finished sub-series starts folded, and the reader can unfold it") {
            runTest {
                val fixture = createFixture()
                val fe = createBook("fe", seriesId = "era1")
                val alloy = createBook("alloy", seriesId = "era2")
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadSeries("cosmere")
                fixture.seriesFlow.value = createSeriesWithBooks(createSeries(id = "cosmere", name = "Cosmere"), books = [])
                fixture.lineageFlow.value =
                    cosmereLineage(["fe"], ["alloy"], []).copy(subtreeBooks = [fe, alloy])
                fixture.positionsFlow.value = mapOf(BookId("fe") to createPosition("fe", isFinished = true))
                advanceUntilIdle()

                fun ready() = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
                ready().bookSections.first { it.seriesId == "era1" }.isCollapsed shouldBe true
                ready().bookSections.first { it.seriesId == "era2" }.isCollapsed shouldBe false

                viewModel.toggleSection("era1")
                advanceUntilIdle()
                ready().bookSections.first { it.seriesId == "era1" }.isCollapsed shouldBe false
                ready()
                    .bookSections
                    .first { it.seriesId == "era1" }
                    .books
                    .map { it.id.value } shouldBe ["fe"]
            }
        }

        test("only an editor can change the hierarchy from the page, and only online") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }
                viewModel.loadSeries("series-1")
                fixture.seriesFlow.value = createSeriesWithBooks(createSeries(), books = [createBook()])

                fun ready() = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()

                val permissions = fixture.permissions
                permissions.granted.value = emptySet()
                advanceUntilIdle()
                ready().canEditMetadata shouldBe false

                permissions.granted.value = setOf(Permission.EDIT_METADATA)
                fixture.online.value = false
                advanceUntilIdle()
                ready().canEditMetadata shouldBe true
                ready().isOnline shouldBe false
            }
        }

        test("adding a series from another parent asks first, then moves it here") {
            runTest {
                val fixture = createFixture()

                fun series(
                    id: String,
                    name: String,
                    parent: String? = null,
                ) = createSeries(id = id, name = name).copy(parentId = parent?.let(::SeriesId))
                fixture.hierarchyFlow.value =
                    SeriesHierarchy(
                        [
                            series("cosmere", "Cosmere"),
                            series("discworld", "Discworld"),
                            series("watch", "City Watch", "discworld"),
                            series("dune", "Dune"),
                        ],
                        [],
                    )
                everySuspend { fixture.seriesEditRepository.setParent(any(), any()) } returns AppResult.Success(Unit)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.addSubSeries.collect { } }
                viewModel.loadSeries("cosmere")

                viewModel.onAddSubSeriesEvent(AddSubSeriesEvent.Opened)
                advanceUntilIdle()
                (viewModel.addSubSeries.value as AddSubSeriesUiState.Open)
                    .candidates
                    .map { it.name } shouldBe ["City Watch", "Discworld", "Dune"]

                viewModel.onAddSubSeriesEvent(AddSubSeriesEvent.Chosen("watch"))
                advanceUntilIdle()
                (viewModel.addSubSeries.value as AddSubSeriesUiState.Open).pendingMove shouldBe
                    PendingSubSeriesMove(
                        seriesId = "watch",
                        seriesName = "City Watch",
                        fromParentName = "Discworld",
                        toParentName = "Cosmere",
                    )
                verifySuspend(VerifyMode.not) { fixture.seriesEditRepository.setParent(any(), any()) }

                viewModel.onAddSubSeriesEvent(AddSubSeriesEvent.MoveConfirmed)
                advanceUntilIdle()
                verifySuspend { fixture.seriesEditRepository.setParent(SeriesId("watch"), SeriesId("cosmere")) }
                viewModel.addSubSeries.value.shouldBeInstanceOf<AddSubSeriesUiState.Closed>()
            }
        }
    })
