package com.calypsan.listenup.client.presentation.admin

import com.calypsan.listenup.api.dto.SharePermission
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.client.data.local.db.BookContributorCrossRef
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.BookWithContributors
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.repository.searchRepositoryOver
import com.calypsan.listenup.client.data.repository.unreadableIndex
import com.calypsan.listenup.client.domain.model.Collection
import com.calypsan.listenup.client.domain.model.CollectionShare
import com.calypsan.listenup.client.domain.model.MIN_SEARCH_QUERY_LENGTH
import com.calypsan.listenup.client.domain.model.SearchFacets
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.error.ErrorBus
import app.cash.turbine.test
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

/**
 * Tests for the book search-and-add flow on [AdminCollectionDetailViewModel].
 *
 * Verifies:
 *  - [openAddBooks] is a no-op for system collections.
 *  - [onBookQueryChange] debounces and excludes books already in the collection.
 *  - [addBookFromSearch] dispatches [CollectionRepository.addBook] and drops the hit on success.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminCollectionDetailViewModelSearchTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeSpec { Dispatchers.setMain(dispatcher) }
        afterSpec { Dispatchers.resetMain() }

        fun collection(
            id: String = "c1",
            name: String = "Favorites",
            isSystem: Boolean = false,
        ) = Collection(
            id = id,
            name = name,
            ownerId = "owner1",
            isInbox = false,
            isSystem = isSystem,
            bookCount = 0,
            callerPermission = SharePermission.Write,
            isOwner = true,
        )

        fun bookWith(
            id: String,
            title: String,
            author: String,
            durationMs: Long = 3_600_000L,
        ): BookWithContributors {
            val authorId = "$id-author"
            return BookWithContributors(
                book =
                    BookEntity(
                        id = BookId(id),
                        libraryId = LibraryId("lib1"),
                        folderId = FolderId("folder1"),
                        title = title,
                        totalDuration = durationMs,
                        createdAt = Timestamp(0L),
                        updatedAt = Timestamp(0L),
                    ),
                contributors =
                    [
                        ContributorEntity(
                            id = ContributorId(authorId),
                            name = author,
                            description = null,
                            imagePath = null,
                            createdAt = Timestamp(0L),
                            updatedAt = Timestamp(0L),
                        ),
                    ],
                contributorRoles =
                    [
                        BookContributorCrossRef(
                            bookId = BookId(id),
                            contributorId = ContributorId(authorId),
                            role = "author",
                        ),
                    ],
                series = [],
                seriesSequences = [],
            )
        }

        fun searchHit(
            id: String,
            name: String = "Book $id",
        ) = SearchHit(
            id = id,
            type = SearchHitType.BOOK,
            name = name,
        )

        fun searchResult(vararg hits: SearchHit) =
            AppResult.Success(
                SearchResult(
                    query = "dune",
                    total = hits.size,
                    tookMs = 1L,
                    hits = hits.toList(),
                    facets = SearchFacets(),
                ),
            )

        val offline = AppResult.Failure(TransportError.NetworkUnavailable())

        class Fixture(
            systemCollection: Boolean = false,
            val searchRepo: SearchRepository = mock(),
        ) {
            val repo: CollectionRepository = mock()
            val adminRepo: AdminRepository = mock()
            val userRepo: UserRepository = mock()
            val userProfileRepo: UserProfileRepository = mock()
            val bookDao: BookDao = mock()
            val imageStorage: ImageStorage = mock()
            val errorBus = ErrorBus()
            val collectionsFlow = MutableStateFlow([collection(isSystem = systemCollection)])
            val booksFlow = MutableStateFlow<List<String>>([])
            val sharesFlow = MutableStateFlow<List<CollectionShare>>([])

            init {
                every { bookDao.observeByIdsWithContributors(any()) } returns flowOf([])
                every { imageStorage.exists(any()) } returns false
                every { imageStorage.getCoverPath(any()) } returns ""
                every { userProfileRepo.observeProfile(any()) } returns flowOf(null)
            }

            fun build(): AdminCollectionDetailViewModel {
                every { repo.observeCollections() } returns collectionsFlow
                every { repo.observeCollectionBooks("c1") } returns booksFlow
                every { repo.observeShares("c1") } returns sharesFlow
                return AdminCollectionDetailViewModel(
                    "c1",
                    repo,
                    adminRepo,
                    userRepo,
                    userProfileRepo,
                    bookDao,
                    searchRepo,
                    imageStorage,
                    errorBus,
                )
            }
        }

        test("openAddBooks is a no-op for system collections") {
            runTest(dispatcher) {
                val f = Fixture(systemCollection = true)
                val vm = f.build()
                advanceUntilIdle()

                vm.openAddBooks()
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.showAddBooks shouldBe false
            }
        }

        test("openAddBooks sets showAddBooks for non-system collections") {
            runTest(dispatcher) {
                val f = Fixture(systemCollection = false)
                val vm = f.build()
                advanceUntilIdle()

                vm.openAddBooks()
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.showAddBooks shouldBe true
            }
        }

        test("book search excludes books already in the collection") {
            runTest(dispatcher) {
                val f = Fixture()
                // Seed the collection with book "b-member" already in it
                f.booksFlow.value = ["b-member"]
                every { f.bookDao.observeByIdsWithContributors(any()) } returns
                    flowOf([bookWith(id = "b-member", title = "Dune", author = "Frank Herbert")])
                val vm = f.build()
                advanceUntilIdle()

                // Search returns two hits: one that's a member, one that's not
                everySuspend {
                    f.searchRepo.search(
                        query = "dune",
                        types = [SearchHitType.BOOK],
                        limit = 20,
                    )
                } returns searchResult(searchHit("b-member", "Dune"), searchHit("b-new", "Dune Messiah"))

                vm.openAddBooks()
                vm.onBookQueryChange("dune")
                // Advance past the 300ms debounce
                advanceTimeBy(301L)
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                // Only the non-member hit should appear
                ready.bookResults.map { it.id } shouldBe ["b-new"]
                ready.isSearchingBooks shouldBe false
            }
        }

        // Regression: the client's FTS5 tables are tokenize='trigram', which cannot match a query
        // shorter than MIN_SEARCH_QUERY_LENGTH — not "matches nothing", but "can never match". Running
        // the search anyway would produce an indistinguishable false "no results".
        test("onBookQueryChange below the trigram floor never calls search and clears stale results") {
            runTest(dispatcher) {
                val f = Fixture()
                everySuspend {
                    f.searchRepo.search(
                        query = "dun",
                        types = [SearchHitType.BOOK],
                        limit = 20,
                    )
                } returns searchResult(searchHit("b-new", "Dune Messiah"))
                val vm = f.build()
                advanceUntilIdle()

                vm.openAddBooks()
                // A prior at-floor query populated real hits...
                vm.onBookQueryChange("dun")
                advanceTimeBy(301L)
                advanceUntilIdle()
                vm.state.value
                    .shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                    .bookResults
                    .map { it.id } shouldBe ["b-new"]

                // ...but backspacing below the floor must not strand them on screen.
                vm.onBookQueryChange("du")
                advanceTimeBy(301L)
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.bookResults shouldBe []
                ready.isSearchingBooks shouldBe false
                verifySuspend(VerifyMode.not) {
                    f.searchRepo.search(query = "du", types = any(), limit = any())
                }
            }
        }

        test("onBookQueryChange at the trigram floor invokes search") {
            runTest(dispatcher) {
                val f = Fixture()
                val floorQuery = "d".repeat(MIN_SEARCH_QUERY_LENGTH)
                everySuspend {
                    f.searchRepo.search(
                        query = floorQuery,
                        types = [SearchHitType.BOOK],
                        limit = 20,
                    )
                } returns searchResult(searchHit("b-new", "Dune Messiah"))
                val vm = f.build()
                advanceUntilIdle()

                vm.openAddBooks()
                vm.onBookQueryChange(floorQuery)
                advanceTimeBy(301L)
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.bookResults.map { it.id } shouldBe ["b-new"]
                verifySuspend {
                    f.searchRepo.search(query = floorQuery, types = [SearchHitType.BOOK], limit = 20)
                }
            }
        }

        test("book search failure surfaces on errorBus and collapses results to empty") {
            runTest(dispatcher) {
                val f = Fixture()
                everySuspend {
                    f.searchRepo.search(
                        query = "dune",
                        types = [SearchHitType.BOOK],
                        limit = 20,
                    )
                } returns offline
                val vm = f.build()
                advanceUntilIdle()

                f.errorBus.errors.test {
                    vm.openAddBooks()
                    vm.onBookQueryChange("dune")
                    advanceTimeBy(301L)
                    advanceUntilIdle()

                    // The failure is surfaced — not swallowed as "no results".
                    awaitItem()
                    cancelAndIgnoreRemainingEvents()
                }

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.bookResults shouldBe []
                ready.isSearchingBooks shouldBe false
            }
        }

        test("a failed book search is told apart from one that found nothing") {
            runTest(dispatcher) {
                val f = Fixture()
                everySuspend { f.searchRepo.search(query = "dune", types = any(), limit = any()) } returns offline
                everySuspend { f.searchRepo.search(query = "zzz", types = any(), limit = any()) } returns searchResult()
                val vm = f.build()
                advanceUntilIdle()

                fun ready() = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()

                vm.openAddBooks()
                vm.onBookQueryChange("dune")
                advanceUntilIdle()
                ready().bookSearchFailed shouldBe true

                vm.onBookQueryChange("zzz")
                ready().bookSearchFailed shouldBe false
                advanceUntilIdle()
                ready().bookSearchFailed shouldBe false

                vm.onBookQueryChange("dune")
                advanceUntilIdle()
                vm.closeAddBooks()
                ready().bookSearchFailed shouldBe false
            }
        }

        test("a book search over an index that can't be read has failed, and says so once") {
            runTest(dispatcher) {
                val f = Fixture(searchRepo = searchRepositoryOver(unreadableIndex()))
                val vm = f.build()
                advanceUntilIdle()

                f.errorBus.errors.test {
                    vm.openAddBooks()
                    vm.onBookQueryChange("dune")

                    awaitItem()
                    vm.state
                        .first { it is AdminCollectionDetailUiState.Ready && !it.isSearchingBooks }
                        .shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                        .bookSearchFailed shouldBe true
                    expectNoEvents()
                }
            }
        }

        test("retrying a failed book search never passes through nothing found") {
            runTest(dispatcher) {
                val f = Fixture()
                everySuspend { f.searchRepo.search(query = "dune", types = any(), limit = any()) } returns offline
                val vm = f.build()
                advanceUntilIdle()
                vm.openAddBooks()
                vm.onBookQueryChange("dune")
                advanceUntilIdle()

                everySuspend { f.searchRepo.search(query = "dune", types = any(), limit = any()) } returns
                    searchResult(searchHit("b-new", "Dune Messiah"))
                vm.onBookQueryChange("dune")

                // The debounce is still running, so nothing has been searched again yet.
                vm.state.value
                    .shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                    .bookSearchFailed shouldBe true
                advanceUntilIdle()
                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.bookSearchFailed shouldBe false
                ready.bookResults.map { it.id } shouldBe ["b-new"]
            }
        }

        test("a slow failure from an earlier query leaves the newer one alone") {
            runTest(dispatcher) {
                val f = Fixture()
                val slowSearch = CompletableDeferred<Unit>()
                everySuspend { f.searchRepo.search(query = "dune", types = any(), limit = any()) } calls
                    {
                        // Deaf to cancellation, like a call that has already left for the server.
                        withContext(NonCancellable) { slowSearch.await() }
                        offline
                    }
                everySuspend { f.searchRepo.search(query = "dune messiah", types = any(), limit = any()) } returns
                    searchResult(searchHit("b-new", "Dune Messiah"))
                val vm = f.build()
                advanceUntilIdle()

                f.errorBus.errors.test {
                    vm.openAddBooks()
                    vm.onBookQueryChange("dune")
                    advanceUntilIdle()
                    vm.onBookQueryChange("dune messiah")
                    advanceUntilIdle()
                    slowSearch.complete(Unit)
                    advanceUntilIdle()

                    expectNoEvents()
                }

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.bookSearchFailed shouldBe false
                ready.bookResults.map { it.id } shouldBe ["b-new"]
            }
        }

        test("addBookFromSearch dispatches addBook and drops the hit on success") {
            runTest(dispatcher) {
                val f = Fixture()
                f.booksFlow.value = ["b-existing"]
                everySuspend {
                    f.searchRepo.search(
                        query = "dune",
                        types = [SearchHitType.BOOK],
                        limit = 20,
                    )
                } returns searchResult(searchHit("b-new", "Dune Messiah"))
                everySuspend { f.repo.addBook("c1", "b-new") } returns AppResult.Success(true)

                val vm = f.build()
                advanceUntilIdle()

                vm.openAddBooks()
                vm.onBookQueryChange("dune")
                advanceTimeBy(301L)
                advanceUntilIdle()

                // Confirm the hit is present before adding
                val before = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                before.bookResults.map { it.id } shouldBe ["b-new"]

                vm.addBookFromSearch("b-new")
                advanceUntilIdle()

                // Hit should be removed from results
                val after = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                after.bookResults.map { it.id } shouldBe []

                // And the repo method was called
                verifySuspend { f.repo.addBook("c1", "b-new") }
            }
        }

        test("addBookFromSearch surfaces error on failure") {
            runTest(dispatcher) {
                val f = Fixture()
                everySuspend { f.repo.addBook("c1", "b-fail") } returns
                    AppResult.Failure(ValidationError(message = "book not found"))

                val vm = f.build()
                advanceUntilIdle()

                vm.addBookFromSearch("b-fail")
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.error shouldBe "book not found"
            }
        }

        test("closeAddBooks resets search state") {
            runTest(dispatcher) {
                val f = Fixture()
                everySuspend {
                    f.searchRepo.search(
                        query = "dune",
                        types = [SearchHitType.BOOK],
                        limit = 20,
                    )
                } returns searchResult(searchHit("b-new", "Dune Messiah"))

                val vm = f.build()
                advanceUntilIdle()

                vm.openAddBooks()
                vm.onBookQueryChange("dune")
                advanceTimeBy(301L)
                advanceUntilIdle()

                vm.closeAddBooks()
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminCollectionDetailUiState.Ready>()
                ready.showAddBooks shouldBe false
                ready.bookQuery shouldBe ""
                ready.bookResults shouldBe []
                ready.isSearchingBooks shouldBe false
            }
        }
    })
