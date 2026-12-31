package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.domain.model.BookOrders
import com.calypsan.listenup.client.test.fake.FakeBookStartOver
import com.calypsan.listenup.client.test.fake.FakeLoadedBookRepository
import com.calypsan.listenup.client.test.fake.FakeLoadedBookPlayhead
import com.calypsan.listenup.client.test.fake.FakeLoadedBookRetry
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import app.cash.turbine.turbineScope
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.api.dto.SharePermission
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.client.domain.model.Collection
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.test.fake.FakeBookVisibilityRepository
import com.calypsan.listenup.client.test.fake.FakeBookAvailability
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.test.fake.FakeServerReachability
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.TagRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.shelf.AddBooksToShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.CreateShelfUseCase
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.repository.SeriesRepository

/**
 * Tests for the add-to-collection flow in [BookDetailViewModel].
 *
 * Covers:
 * - [addBookToCollection] dispatches to [CollectionRepository.addBook] and closes the picker on success.
 * - [collections] flow excludes system collections.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailViewModelCollectionTest :
    FunSpec({

        val testDispatcher = StandardTestDispatcher()

        // ========== Test Fixtures ==========

        class TestFixture {
            val bookRepository: BookRepository = mock()
            val tagRepository: TagRepository = mock()
            val playbackPositionRepository: PlaybackPositionRepository = mock()
            val userRepository: UserRepository = mock()
            val permissionsRepository = FakePermissionsRepository(Permission.EDIT_METADATA)
            val shelfRepository: ShelfRepository = mock()
            val collectionRepository: CollectionRepository = mock()
            val addBooksToShelfUseCase: AddBooksToShelfUseCase = mock()
            val createShelfUseCase: CreateShelfUseCase = mock()
            val documentRepository: DocumentRepository = mock()
            val inboxRepository = FakeInboxRepository()
            val bookAvailability = FakeBookAvailability()
            val serverReachability = FakeServerReachability()

            fun setup() {
                every { playbackPositionRepository.observe(any()) } returns flowOf(null)
                every { userRepository.observeCurrentUser() } returns flowOf(null)
                every { shelfRepository.observeMyShelves(any()) } returns flowOf([])
                every { shelfRepository.observeShelvesContainingBook(any()) } returns flowOf([])
                every { tagRepository.observeAll() } returns flowOf([])
                every { userRepository.observeIsAdmin() } returns flowOf(false)
                every { documentRepository.observeDocuments(any()) } returns flowOf([])
                every { collectionRepository.observeCollections() } returns flowOf([])
            }

            fun build(): BookDetailViewModel =
                BookDetailViewModel(
                    bookRepository = bookRepository,
                    tagRepository = tagRepository,
                    playbackPositionRepository = playbackPositionRepository,
                    userRepository = userRepository,
                    permissionsRepository = permissionsRepository,
                    shelfRepository = shelfRepository,
                    collectionRepository = collectionRepository,
                    addBooksToShelfUseCase = addBooksToShelfUseCase,
                    removeBookFromShelfUseCase = mock(),
                    createShelfUseCase = createShelfUseCase,
                    errorBus = ErrorBus(),
                    bookAvailability = bookAvailability,
                    serverReachability = serverReachability,
                    documentRepository = documentRepository,
                    inboxRepository = inboxRepository,
                    bookVisibilityRepository = FakeBookVisibilityRepository(),
                    bookEditRepository = mock(),
                    seriesRepository =
                        mock<SeriesRepository> {
                            every { observeHierarchy() } returns flowOf(SeriesHierarchy.Empty)
                        },
                    undoMatch = mock(),
                    userProfileRepository = mock(),
                    loadedBookRepository = FakeLoadedBookRepository(),
                    playhead = FakeLoadedBookPlayhead(),
                    loadedBookRetry = FakeLoadedBookRetry(),
                    startOver = FakeBookStartOver(playbackPositionRepository),
                    observeBookOrders = { flowOf(BookOrders()) },
                    availabilities = FakeFeatureAvailabilities(),
                )
        }

        fun createTestFixture(): TestFixture {
            val fixture = TestFixture()
            fixture.setup()
            return fixture
        }

        beforeTest {
            Dispatchers.setMain(testDispatcher)
        }

        afterTest {
            Dispatchers.resetMain()
        }

        // ========== Collection Flow Tests ==========

        test("addBookToCollection dispatches to the repository and closes the picker on success") {
            runTest {
                // Arrange
                val fixture = createTestFixture()
                val book = TestData.bookDetail(id = "book-1")
                every { fixture.bookRepository.observeBookDetail("book-1") } returns flowOf(book)
                every { fixture.bookRepository.observeChapters("book-1") } returns flowOf([])
                everySuspend { fixture.collectionRepository.addBook("col-1", "book-1") } returns
                    AppResult.Success(true)
                val viewModel = fixture.build()

                turbineScope {
                    val states = viewModel.state.testIn(backgroundScope)
                    states.awaitItem() // initial Loading

                    viewModel.loadBook("book-1")
                    advanceUntilIdle()

                    // Picker is initially closed
                    (states.expectMostRecentItem() as BookDetailUiState.Ready).showCollectionPicker shouldBe false

                    // When — open then add
                    viewModel.showCollectionPicker()
                    advanceUntilIdle()
                    (states.expectMostRecentItem() as BookDetailUiState.Ready).showCollectionPicker shouldBe true

                    viewModel.addBookToCollection("col-1")
                    advanceUntilIdle()

                    // Then — repository called, picker closed
                    verifySuspend { fixture.collectionRepository.addBook("col-1", "book-1") }
                    val ready = states.expectMostRecentItem() as BookDetailUiState.Ready
                    ready.showCollectionPicker shouldBe false
                    ready.isAddingToCollection shouldBe false

                    states.cancel()
                }
            }
        }

        test("collections flow excludes system collections") {
            runTest {
                // Arrange — one system collection, one normal collection
                val fixture = createTestFixture()
                val systemCollection =
                    Collection(
                        id = "sys-1",
                        name = "All Books",
                        ownerId = "system",
                        isInbox = false,
                        isSystem = true,
                        bookCount = 100,
                        callerPermission = SharePermission.Read,
                        isOwner = false,
                    )
                val normalCollection =
                    Collection(
                        id = "col-1",
                        name = "Favourites",
                        ownerId = "user-1",
                        isInbox = false,
                        isSystem = false,
                        bookCount = 5,
                        callerPermission = SharePermission.Read,
                        isOwner = true,
                    )
                every { fixture.collectionRepository.observeCollections() } returns
                    flowOf([systemCollection, normalCollection])
                val viewModel = fixture.build()

                turbineScope {
                    val collections = viewModel.collections.testIn(backgroundScope)
                    collections.awaitItem() // initial emptyList seed
                    advanceUntilIdle()

                    // Then — only the non-system collection appears
                    val result = collections.expectMostRecentItem()
                    result.size shouldBe 1
                    result[0].id shouldBe "col-1"

                    collections.cancel()
                }
            }
        }
    })
