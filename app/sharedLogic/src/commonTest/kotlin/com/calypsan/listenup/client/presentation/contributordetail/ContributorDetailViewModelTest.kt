package com.calypsan.listenup.client.presentation.contributordetail

import kotlinx.coroutines.test.TestScope
import com.calypsan.listenup.api.error.TransportError
import dev.mokkery.verify.VerifyMode
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import dev.mokkery.verifySuspend
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.client.domain.repository.ContributorEditRepository
import com.calypsan.listenup.api.dto.image.invalidImageFrame
import com.calypsan.listenup.api.dto.image.ImageFrame
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.RoleWithBookCount
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.repository.BookWithContributorRole
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.usecase.contributor.DeleteContributorUseCase
import com.calypsan.listenup.client.test.fake.BusyDatabase
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/**
 * Tests for ContributorDetailViewModel.
 *
 * The VM uses `.stateIn(WhileSubscribed)`, so tests must keep a background
 * collector alive via keepStateHot before asserting on `state.value`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContributorDetailViewModelTest :
    FunSpec({

        val testDispatcher = StandardTestDispatcher()

        // ========== Test Fixtures ==========

        class TestFixture {
            val contributorRepository: ContributorRepository = mock()
            val playbackPositionRepository: PlaybackPositionRepository = mock()
            val seriesRepository: SeriesRepository = mock()
            val deleteContributorUseCase: DeleteContributorUseCase = mock()
            val permissions = FakePermissionsRepository(Permission.EDIT_METADATA, Permission.CURATE_LIBRARY)
            val contributorEditRepository: ContributorEditRepository = mock()
            val errorBus = ErrorBus()

            val contributorFlow = MutableStateFlow<Contributor?>(null)
            val rolesFlow = MutableStateFlow<List<RoleWithBookCount>>([])

            val availabilities = FakeFeatureAvailabilities()

            fun build(): ContributorDetailViewModel =
                ContributorDetailViewModel(
                    contributorRepository = contributorRepository,
                    playbackPositionRepository = playbackPositionRepository,
                    seriesRepository = seriesRepository,
                    deleteContributorUseCase = deleteContributorUseCase,
                    permissionsRepository = permissions,
                    contributorEditRepository = contributorEditRepository,
                    errorBus = errorBus,
                    availabilities = availabilities,
                )
        }

        fun createFixture(): TestFixture {
            val fixture = TestFixture()

            every { fixture.contributorRepository.observeById(any()) } returns fixture.contributorFlow
            every { fixture.contributorRepository.observeRolesWithCountForContributor(any()) } returns fixture.rolesFlow
            every { fixture.contributorRepository.observeBooksForContributorRole(any(), any()) } returns flowOf([])
            every { fixture.seriesRepository.observeSeriesWithBooks(any()) } returns flowOf(null)
            everySuspend { fixture.playbackPositionRepository.get(any<BookId>()) } returns AppResult.Success(null)

            return fixture
        }

        fun createSeriesWithBooks(
            id: String,
            name: String,
            bookIds: List<String>,
        ): SeriesWithBooks =
            SeriesWithBooks(
                series = Series(id = SeriesId(id), name = name),
                books =
                    bookIds.map { bookId ->
                        BookListItem(
                            id = BookId(bookId),
                            libraryId = LibraryId("test-library"),
                            folderId = FolderId("test-folder"),
                            title = "Book $bookId",
                            duration = 3_600_000L,
                            authors = [],
                            narrators = [],
                            coverPath = null,
                            addedAt = Timestamp(1_704_067_200_000L),
                            updatedAt = Timestamp(1_704_067_200_000L),
                        )
                    },
                bookSequences = bookIds.mapIndexed { i, bookId -> bookId to (i + 1).toDouble() }.toMap(),
            )

        fun createContributor(
            id: String = "contributor-1",
            name: String = "Test Author",
            description: String? = "A prolific author",
        ): Contributor =
            Contributor(
                id =
                    com.calypsan.listenup.core
                        .ContributorId(id),
                name = name,
                description = description,
                imagePath = null,
                website = null,
                birthDate = null,
                deathDate = null,
                aliases = [],
            )

        fun createBook(
            id: String = "book-1",
            title: String = "Test Book",
            duration: Long = 3_600_000L,
            coverPath: String? = null,
            series: List<BookSeries> = [],
        ): BookListItem =
            BookListItem(
                id = BookId(id),
                libraryId = LibraryId("test-library"),
                folderId = FolderId("test-folder"),
                title = title,
                coverPath = coverPath,
                duration = duration,
                authors = [],
                narrators = [],
                addedAt = Timestamp(1_704_067_200_000L),
                updatedAt = Timestamp(1_704_067_200_000L),
                series = series,
            )

        fun createBookWithContributorRole(
            book: BookListItem,
            creditedAs: String? = null,
        ): BookWithContributorRole =
            BookWithContributorRole(
                book = book,
                creditedAs = creditedAs,
            )

        fun createPlaybackPosition(
            bookId: String,
            positionMs: Long,
        ): PlaybackPosition =
            PlaybackPosition(
                bookId = bookId,
                positionMs = positionMs,
                playbackSpeed = 1.0f,
                hasCustomSpeed = false,
                volumeBoostDb = 0f,
                hasCustomBoost = false,
                measuredGainDb = null,
                updatedAtMs = Clock.System.now().toEpochMilliseconds(),
                syncedAtMs = null,
                lastPlayedAtMs = null,
            )

        beforeTest {
            Dispatchers.setMain(testDispatcher)
        }

        afterTest {
            Dispatchers.resetMain()
        }

        // ========== Initial State ==========

        test("initial state is Idle pre-loadContributor") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }
                advanceUntilIdle()

                viewModel.state.value shouldBe ContributorDetailUiState.Idle
            }
        }

        // ========== An AI voice stored as a contributor ==========

        suspend fun TestScope.openAiVoice(fixture: TestFixture): ContributorDetailViewModel {
            val viewModel = fixture.build()
            backgroundScope.launch { viewModel.state.collect { } }
            viewModel.loadContributor("contributor-1")
            fixture.contributorFlow.value = createContributor(name = "Virtual Voice")
            fixture.rolesFlow.value = [RoleWithBookCount(role = ContributorRole.NARRATOR.apiValue, bookCount = 6)]
            advanceUntilIdle()
            return viewModel
        }

        fun ContributorDetailViewModel.offer() = (state.value as ContributorDetailUiState.Ready).aiVoice

        test("an AI voice offers to mark its books") {
            runTest { openAiVoice(createFixture()).offer() shouldBe AiVoiceOffer(isMarking = false) }
        }

        test("no such offer for a person, a member who may not curate, an older server, or a voice that reads nothing here") {
            runTest {
                val person = createFixture()
                val viewModel = person.build()
                backgroundScope.launch { viewModel.state.collect { } }
                viewModel.loadContributor("contributor-1")
                person.contributorFlow.value = createContributor(name = "Mina Harker")
                person.rolesFlow.value = [RoleWithBookCount(role = ContributorRole.NARRATOR.apiValue, bookCount = 6)]
                advanceUntilIdle()
                viewModel.offer().shouldBeNull()

                val member = createFixture().apply { permissions.granted.value = setOf(Permission.EDIT_METADATA) }
                openAiVoice(member).offer().shouldBeNull()

                val older = createFixture()
                older.availabilities[ServerFeature.NARRATED_BY_AI] =
                    FeatureAvailability.NeedsNewerServer(null, "0.9.21", isAdmin = true)
                openAiVoice(older).offer().shouldBeNull()

                val narratesNothingHere = createFixture()
                val authorOnly = openAiVoice(narratesNothingHere)
                narratesNothingHere.rolesFlow.value =
                    [RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)]
                advanceUntilIdle()
                authorOnly.offer().shouldBeNull()
            }
        }

        test("marking its books leaves the page once the voice is gone") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.contributorEditRepository.markVirtualVoiceBooks(any()) } returns AppResult.Success(Unit)
                val viewModel = openAiVoice(fixture)

                viewModel.navActions.test {
                    viewModel.markAiVoiceBooks()
                    testScheduler.runCurrent()
                    viewModel.offer() shouldBe AiVoiceOffer(isMarking = true)
                    fixture.contributorFlow.value = null
                    awaitItem() shouldBe ContributorDetailNavAction.Deleted
                }
            }
        }

        test("a database busy after marking lets the offer be made again") {
            runTest {
                val database = BusyDatabase()
                val fixture = createFixture()
                everySuspend { fixture.contributorEditRepository.markVirtualVoiceBooks(any()) } returns AppResult.Success(Unit)
                val viewModel = openAiVoice(fixture)
                every { fixture.contributorRepository.observeById(any()) } returns database.observe()

                viewModel.markAiVoiceBooks()
                advanceUntilIdle()

                database.heardTimeout shouldBe false
                viewModel.offer() shouldBe AiVoiceOffer(isMarking = false)
            }
        }

        test("a voice that is also an author stays, and so does its page, with nothing left to offer") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.contributorEditRepository.markVirtualVoiceBooks(any()) } returns AppResult.Success(Unit)
                val viewModel = openAiVoice(fixture)

                viewModel.navActions.test {
                    viewModel.markAiVoiceBooks()
                    fixture.rolesFlow.value = [RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)]
                    advanceUntilIdle()
                    expectNoEvents()
                }
                viewModel.offer().shouldBeNull()
            }
        }

        test("a refused mark is said, and the offer stays") {
            runTest {
                val fixture = createFixture()
                val refusal = TransportError.NetworkUnavailable()
                everySuspend { fixture.contributorEditRepository.markVirtualVoiceBooks(any()) } returns AppResult.Failure(refusal)
                val viewModel = openAiVoice(fixture)

                fixture.errorBus.errors.test {
                    viewModel.markAiVoiceBooks()
                    awaitItem() shouldBe refusal
                }
                advanceUntilIdle()
                viewModel.offer() shouldBe AiVoiceOffer(isMarking = false)
            }
        }

        // ========== Load Contributor ==========

        test("loadContributor success populates contributor data") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor(name = "Stephen King", description = "Master of horror")
                val roles = [RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 5)]

                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = roles
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.contributor.name shouldBe "Stephen King"
                state.contributor.description shouldBe "Master of horror"
            }
        }

        test("loadContributor loads books for each role") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val authorRole = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 2)
                val book = createBook(id = "book-1", title = "The Shining")

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [authorRole]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.roleSections.size shouldBe 1
                state.roleSections[0].role shouldBe ContributorRole.AUTHOR.apiValue
                state.roleSections[0].previewBooks.size shouldBe 1
                state.roleSections[0].previewBooks[0].title shouldBe "The Shining"
            }
        }

        test("loadContributor creates multiple role sections") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val authorRole = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 3)
                val narratorRole = RoleWithBookCount(role = ContributorRole.NARRATOR.apiValue, bookCount = 2)

                val book1 = createBook(id = "book-1", title = "Author Book")
                val book2 = createBook(id = "book-2", title = "Narrator Book")

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book1)])
                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.NARRATOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book2)])
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [authorRole, narratorRole]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.roleSections.size shouldBe 2
                state.roleSections[0].role shouldBe ContributorRole.AUTHOR.apiValue
                state.roleSections[1].role shouldBe ContributorRole.NARRATOR.apiValue
            }
        }

        // ========== Role Display Name ==========

        test("roleToDisplayName converts author to Written By") {
            ContributorDetailViewModel.roleToDisplayName(ContributorRole.AUTHOR.apiValue) shouldBe "Written By"
        }

        test("roleToDisplayName converts narrator to Narrated By") {
            ContributorDetailViewModel.roleToDisplayName(ContributorRole.NARRATOR.apiValue) shouldBe "Narrated By"
        }

        test("roleToDisplayName converts translator to Translated By") {
            ContributorDetailViewModel.roleToDisplayName(ContributorRole.TRANSLATOR.apiValue) shouldBe "Translated By"
        }

        test("roleToDisplayName converts editor to Edited By") {
            ContributorDetailViewModel.roleToDisplayName(ContributorRole.EDITOR.apiValue) shouldBe "Edited By"
        }

        test("roleToDisplayName capitalizes unknown roles") {
            ContributorDetailViewModel.roleToDisplayName("producer") shouldBe "Producer"
        }

        test("roleToDisplayName handles uppercase input") {
            ContributorDetailViewModel.roleToDisplayName("AUTHOR") shouldBe "Written By"
        }

        // ========== Book Progress ==========

        test("loadContributor calculates book progress") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)
                val book = createBook(id = "book-1", duration = 10_000L)

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                everySuspend { fixture.playbackPositionRepository.get(BookId("book-1")) } returns
                    AppResult.Success(createPlaybackPosition("book-1", 5_000L))
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.bookProgress[BookId("book-1")]?.fraction shouldBe 0.5f
                state.bookProgress[BookId("book-1")]?.percent shouldBe 50
            }
        }

        test("loadContributor excludes completed books from progress") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)
                val book = createBook(id = "book-1", duration = 10_000L)

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                everySuspend { fixture.playbackPositionRepository.get(BookId("book-1")) } returns
                    AppResult.Success(createPlaybackPosition("book-1", 9_999L))
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.bookProgress.containsKey(BookId("book-1")) shouldBe false
            }
        }

        test("loadContributor leaves out a book flagged finished partway through, by the one rule") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)
                val book = createBook(id = "book-1", duration = 10_000L)

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                everySuspend { fixture.playbackPositionRepository.get(BookId("book-1")) } returns
                    AppResult.Success(createPlaybackPosition("book-1", 5_000L).copy(isFinished = true))
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.bookProgress.containsKey(BookId("book-1")) shouldBe false
            }
        }

        test("loadContributor excludes zero progress from map") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)
                val book = createBook(id = "book-1", duration = 10_000L)

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                everySuspend {
                    fixture.playbackPositionRepository.get(BookId("book-1"))
                } returns
                    AppResult.Success(createPlaybackPosition("book-1", 0L))
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.bookProgress.containsKey(BookId("book-1")) shouldBe false
            }
        }

        // ========== View All Threshold ==========

        test("RoleSection showViewAll is true when bookCount exceeds threshold") {
            val section =
                RoleSection(
                    role = ContributorRole.AUTHOR.apiValue,
                    displayName = "Written By",
                    bookCount = ContributorDetailViewModel.VIEW_ALL_THRESHOLD + 1,
                    previewBooks = [],
                )

            section.showViewAll shouldBe true
        }

        test("RoleSection showViewAll is false when bookCount at threshold") {
            val section =
                RoleSection(
                    role = ContributorRole.AUTHOR.apiValue,
                    displayName = "Written By",
                    bookCount = ContributorDetailViewModel.VIEW_ALL_THRESHOLD,
                    previewBooks = [],
                )

            section.showViewAll shouldBe false
        }

        test("RoleSection showViewAll is false when bookCount below threshold") {
            val section =
                RoleSection(
                    role = ContributorRole.AUTHOR.apiValue,
                    displayName = "Written By",
                    bookCount = 3,
                    previewBooks = [],
                )

            section.showViewAll shouldBe false
        }

        // ========== Cover Path ==========

        test("loadContributor passes through coverPath from domain model") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)
                val book = createBook(id = "book-1", coverPath = "/path/to/cover.jpg")

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.roleSections[0].previewBooks[0].coverPath shouldBe "/path/to/cover.jpg"
            }
        }

        test("loadContributor handles null coverPath") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor()
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 1)
                val book = createBook(id = "book-1", coverPath = null)

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("contributor-1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(book)])
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                val state = viewModel.state.value as ContributorDetailUiState.Ready
                state.roleSections[0]
                    .previewBooks[0]
                    .coverPath
                    .shouldBeNull()
            }
        }

        // ========== Reactive Updates ==========

        test("loadContributor updates when contributor flow emits new value") {
            runTest {
                val fixture = createFixture()
                val contributor1 = createContributor(name = "Original Name")
                val contributor2 = createContributor(name = "Updated Name")
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = contributor1
                fixture.rolesFlow.value = []
                advanceUntilIdle()
                val first = viewModel.state.value as ContributorDetailUiState.Ready
                first.contributor.name shouldBe "Original Name"

                fixture.contributorFlow.value = contributor2
                advanceUntilIdle()

                val second = viewModel.state.value as ContributorDetailUiState.Ready
                second.contributor.name shouldBe "Updated Name"
            }
        }

        test("book list updates reactively when a contributor is removed from a book, without re-navigation") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor(id = "c1")
                val role = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 2)

                // The per-role book list is a LIVE Room subscription — removing a contributor from a
                // book updates book_contributors, which must re-emit here without re-navigating.
                val booksFlow =
                    MutableStateFlow(
                        [
                            createBookWithContributorRole(createBook(id = "b1", title = "Book One")),
                            createBookWithContributorRole(createBook(id = "b2", title = "Book Two")),
                        ],
                    )
                every {
                    fixture.contributorRepository.observeBooksForContributorRole("c1", ContributorRole.AUTHOR.apiValue)
                } returns booksFlow

                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("c1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [role]
                advanceUntilIdle()

                (viewModel.state.value as ContributorDetailUiState.Ready)
                    .roleSections[0]
                    .previewBooks
                    .map { it.title } shouldBe ["Book One", "Book Two"]

                // b2 loses this contributor — only the book_contributors mirror changes.
                booksFlow.value = [createBookWithContributorRole(createBook(id = "b1", title = "Book One"))]
                advanceUntilIdle()

                (viewModel.state.value as ContributorDetailUiState.Ready)
                    .roleSections[0]
                    .previewBooks
                    .map { it.title } shouldBe ["Book One"]
            }
        }

        // ========== Absent / Tombstoned Row ==========

        test("an absent or tombstoned row resolves to NotFound instead of loading forever") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                // contributorFlow stays null: the DAO filters tombstones, so a merged-away or
                // never-present contributor never produces a row.
                advanceUntilIdle()

                viewModel.state.value shouldBe ContributorDetailUiState.NotFound
            }
        }

        test("a cache-miss row arriving during the settle window reaches Ready without flashing NotFound") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                val observed = mutableListOf<ContributorDetailUiState>()
                backgroundScope.launch { viewModel.state.collect { observed += it } }

                viewModel.loadContributor("contributor-1")
                // The repository's on-demand RPC fallback emits null first, then the freshly
                // cached row — advance part-way into the settle window before the row lands.
                advanceTimeBy(ContributorDetailViewModel.NOT_FOUND_SETTLE_WINDOW / 2)
                fixture.contributorFlow.value = createContributor(name = "Late Arrival")
                fixture.rolesFlow.value = []
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<ContributorDetailUiState.Ready>()
                state.contributor.name shouldBe "Late Arrival"
                observed.none { it is ContributorDetailUiState.NotFound } shouldBe true
            }
        }

        test("a contributor row reappearing after NotFound recovers to Ready") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                advanceUntilIdle()
                viewModel.state.value shouldBe ContributorDetailUiState.NotFound

                // A fetch slower than the settle window (or a later sync) delivers the row —
                // the pipeline is still live, so NotFound must flip to Ready, not stick.
                fixture.contributorFlow.value = createContributor(name = "Recovered")
                fixture.rolesFlow.value = []
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<ContributorDetailUiState.Ready>()
                state.contributor.name shouldBe "Recovered"
            }
        }

        test("a row that tombstones while on screen resolves to NotFound") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = createContributor()
                fixture.rolesFlow.value = []
                advanceUntilIdle()
                viewModel.state.value.shouldBeInstanceOf<ContributorDetailUiState.Ready>()

                // A merge elsewhere tombstones this contributor — the live Room flow yields null.
                fixture.contributorFlow.value = null
                advanceUntilIdle()

                viewModel.state.value shouldBe ContributorDetailUiState.NotFound
            }
        }

        // ========== Series + Catalog Stats ==========

        test("Ready exposes distinct book count, total hours, and derived series") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor(id = "c1")

                // b1 is authored AND narrated; b2 is authored only.
                // Both are in series "s1". b1 must be counted once despite two roles.
                val seriesEntry = BookSeries(seriesId = "s1", seriesName = "Series One", sequence = null)
                val b1 = createBook(id = "b1", duration = 3_600_000L, series = [seriesEntry])
                val b2 = createBook(id = "b2", duration = 3_600_000L, series = [seriesEntry])

                val authorRole = RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 2)
                val narratorRole = RoleWithBookCount(role = ContributorRole.NARRATOR.apiValue, bookCount = 1)

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("c1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([createBookWithContributorRole(b1), createBookWithContributorRole(b2)])
                every {
                    fixture.contributorRepository.observeBooksForContributorRole("c1", ContributorRole.NARRATOR.apiValue)
                } returns flowOf([createBookWithContributorRole(b1)])

                every {
                    fixture.seriesRepository.observeSeriesWithBooks("s1")
                } returns flowOf(createSeriesWithBooks(id = "s1", name = "Series One", bookIds = ["b1", "b2"]))

                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("c1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [authorRole, narratorRole]
                advanceUntilIdle()

                val ready = viewModel.state.value as ContributorDetailUiState.Ready
                // b1 counted once despite appearing in two roles
                ready.bookCount shouldBe 2
                // 2 distinct books × 1 hour each
                ready.totalDuration shouldBe 2.hours
                // exactly one series derived
                ready.series.map { it.series.id.value } shouldBe ["s1"]
            }
        }

        test("series are ordered by the contributor's book count desc, then name asc") {
            runTest {
                val fixture = createFixture()
                val contributor = createContributor(id = "c1")

                // s2 (Beta) has 2 of the contributor's books; s1 (Zeta) and s3 (Alpha)
                // have 1 each — equal count, broken by name ascending → Alpha before Zeta.
                val b1 = createBook(id = "b1", series = [BookSeries(seriesId = "s2", seriesName = "Beta", sequence = null)])
                val b2 = createBook(id = "b2", series = [BookSeries(seriesId = "s2", seriesName = "Beta", sequence = null)])
                val b3 = createBook(id = "b3", series = [BookSeries(seriesId = "s1", seriesName = "Zeta", sequence = null)])
                val b4 = createBook(id = "b4", series = [BookSeries(seriesId = "s3", seriesName = "Alpha", sequence = null)])

                every {
                    fixture.contributorRepository.observeBooksForContributorRole("c1", ContributorRole.AUTHOR.apiValue)
                } returns flowOf([b1, b2, b3, b4].map { createBookWithContributorRole(it) })

                every { fixture.seriesRepository.observeSeriesWithBooks("s2") } returns
                    flowOf(createSeriesWithBooks(id = "s2", name = "Beta", bookIds = ["b1", "b2"]))
                every { fixture.seriesRepository.observeSeriesWithBooks("s1") } returns
                    flowOf(createSeriesWithBooks(id = "s1", name = "Zeta", bookIds = ["b3"]))
                every { fixture.seriesRepository.observeSeriesWithBooks("s3") } returns
                    flowOf(createSeriesWithBooks(id = "s3", name = "Alpha", bookIds = ["b4"]))

                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }

                viewModel.loadContributor("c1")
                fixture.contributorFlow.value = contributor
                fixture.rolesFlow.value = [RoleWithBookCount(role = ContributorRole.AUTHOR.apiValue, bookCount = 4)]
                advanceUntilIdle()

                val ready = viewModel.state.value as ContributorDetailUiState.Ready
                ready.series.map { it.series.id.value } shouldBe ["s2", "s3", "s1"]
            }
        }

        test("edit and delete follow Edit metadata and Curate library separately") {
            runTest {
                val fixture = createFixture()
                fixture.permissions.granted.value = setOf(Permission.EDIT_METADATA)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }
                viewModel.loadContributor("contributor-1")
                fixture.contributorFlow.value = createContributor()
                advanceUntilIdle()

                fun ready() = viewModel.state.value.shouldBeInstanceOf<ContributorDetailUiState.Ready>()
                ready().canEditMetadata shouldBe true
                ready().canCurateLibrary shouldBe false

                fixture.permissions.granted.value = setOf(Permission.CURATE_LIBRARY)
                advanceUntilIdle()
                ready().canEditMetadata shouldBe false
                ready().canCurateLibrary shouldBe true
            }
        }

        test("adjustPhoto frames the loaded contributor's photo offline-first") {
            runTest {
                val fixture = createFixture()
                val frame = ImageFrame(0.5, 0.2, 1.5)
                everySuspend { fixture.contributorEditRepository.setImageFrame(any(), any()) } returns AppResult.Success(Unit)
                val viewModel = fixture.build()
                viewModel.loadContributor("contributor-1")

                viewModel.adjustPhoto(frame)
                advanceUntilIdle()

                verifySuspend { fixture.contributorEditRepository.setImageFrame(ContributorId("contributor-1"), frame) }
            }
        }

        test("a failed adjustment goes to the error bus") {
            runTest {
                val fixture = createFixture()
                val failure = invalidImageFrame("no photo")
                everySuspend { fixture.contributorEditRepository.setImageFrame(any(), any()) } returns AppResult.Failure(failure)
                val viewModel = fixture.build()
                viewModel.loadContributor("contributor-1")

                fixture.errorBus.errors.test {
                    viewModel.adjustPhoto(ImageFrame.Centered)
                    advanceUntilIdle()
                    awaitItem() shouldBe failure
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("on a server that can't keep a frame, adjusting the photo writes nothing") {
            runTest {
                val fixture = createFixture()
                fixture.contributorFlow.value = createContributor()
                val tooOld = FeatureAvailability.NeedsNewerServer("0.9.9", serverVersion = "0.9.1", isAdmin = false)
                fixture.availabilities[ServerFeature.IMAGE_FRAMING] = tooOld
                everySuspend { fixture.contributorEditRepository.setImageFrame(any(), any()) } returns AppResult.Success(Unit)
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }
                viewModel.loadContributor("contributor-1")
                advanceUntilIdle()

                viewModel.adjustPhoto(ImageFrame(0.5, 0.2, 1.5))
                advanceUntilIdle()

                viewModel.state.value
                    .shouldBeInstanceOf<ContributorDetailUiState.Ready>()
                    .photoFraming shouldBe tooOld
                verifySuspend(VerifyMode.not) { fixture.contributorEditRepository.setImageFrame(any(), any()) }
            }
        }
    })
