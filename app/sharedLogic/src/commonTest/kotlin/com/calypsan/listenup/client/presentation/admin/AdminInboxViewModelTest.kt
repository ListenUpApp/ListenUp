package com.calypsan.listenup.client.presentation.admin

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.scan.ScanIssue
import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.api.error.CollectionError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookContributorCrossRef
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.BookWithContributors
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.domain.model.AccessMode
import com.calypsan.listenup.client.domain.model.AdminEvent
import com.calypsan.listenup.client.domain.model.Library
import com.calypsan.listenup.client.domain.repository.EventStreamRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.domain.repository.LibraryRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import app.cash.turbine.turbineScope
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * [AdminInboxViewModel] lists exactly the Room held set, follows it live, hydrates each id from Room,
 * and leaves the scan issues on their RPC.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminInboxViewModelTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeSpec { Dispatchers.setMain(dispatcher) }
        afterSpec { Dispatchers.resetMain() }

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
                        BookContributorCrossRef(bookId = BookId(id), contributorId = ContributorId(authorId), role = "author"),
                    ],
                series = [],
                seriesSequences = [],
            )
        }

        class Fixture {
            val inbox = FakeInboxRepository()
            val libraryRepo: LibraryRepository = mock()
            val eventStream: EventStreamRepository = mock()
            val bookDao: BookDao = mock()
            val imageStorage: ImageStorage = mock()
            val adminEvents = MutableSharedFlow<AdminEvent>()
            val errorBus = ErrorBus()

            init {
                every { bookDao.observeByIdsWithContributors(any()) } returns flowOf([])
                every { imageStorage.exists(any()) } returns false
                every { imageStorage.getCoverPath(any()) } returns ""
                every { libraryRepo.observeAll() } returns
                    MutableStateFlow(
                        [
                            Library(
                                id = "lib1",
                                name = "Main",
                                metadataPrecedence = "",
                                accessMode = AccessMode.OPEN,
                                createdByUserId = null,
                                createdAt = 0L,
                                revision = 0L,
                            ),
                        ],
                    )
                every { eventStream.adminEvents } returns adminEvents
            }

            fun build(): AdminInboxViewModel = AdminInboxViewModel(inbox, libraryRepo, eventStream, bookDao, imageStorage, errorBus)
        }

        /** The screen is what keeps the state hot; a spec that reads `state` must observe it first. */
        fun TestScope.observed(vm: AdminInboxViewModel): AdminInboxViewModel = vm.also { backgroundScope.launch { it.state.collect { } } }

        test("lists exactly the Room held set, oldest hold first") {
            runTest(dispatcher) {
                val f = Fixture()
                // Held order, not id order: b2 was held first.
                f.inbox.hold("b2", "b1")
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .bookIds shouldBe ["b2", "b1"]
            }
        }

        test("hydrates held ids into InboxBookItems from Room") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2")
                every { f.bookDao.observeByIdsWithContributors(any()) } returns
                    flowOf(
                        [
                            bookWith(id = "b1", title = "The Way of Kings", author = "Brandon Sanderson"),
                            bookWith(id = "b2", title = "Mistborn", author = "Brandon Sanderson"),
                        ],
                    )
                val vm = observed(f.build())
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                val first = ready.books.first { it.id == "b1" }
                first.title shouldBe "The Way of Kings"
                first.author shouldBe "Brandon Sanderson"
                first.durationMs shouldBe 3_600_000L
            }
        }

        test("hydrated books follow held order, not the order Room returns the rows in") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b2", "b1")
                every { f.bookDao.observeByIdsWithContributors(any()) } returns
                    flowOf(
                        [
                            bookWith(id = "b1", title = "The Way of Kings", author = "Brandon Sanderson"),
                            bookWith(id = "b2", title = "Mistborn", author = "Brandon Sanderson"),
                        ],
                    )
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .books
                    .map { it.id } shouldBe ["b2", "b1"]
            }
        }

        test("a row Room still returns for a book no longer held is not listed") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1")
                every { f.bookDao.observeByIdsWithContributors(any()) } returns
                    flowOf(
                        [
                            bookWith(id = "b1", title = "The Way of Kings", author = "Brandon Sanderson"),
                            bookWith(id = "b9", title = "Released Elsewhere", author = "Someone Else"),
                        ],
                    )
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .books
                    .map { it.id } shouldBe ["b1"]
            }
        }

        test("a held id whose book has not synced is counted, and joins the list when it lands") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2")
                every { f.bookDao.observeByIdsWithContributors(any()) } returns
                    flowOf([bookWith(id = "b1", title = "The Way of Kings", author = "Brandon Sanderson")])
                val vm = observed(f.build())
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                ready.bookIds shouldBe ["b1", "b2"]
                ready.books.map { it.id } shouldBe ["b1"]
            }
        }

        test("follows the held set live, and drops a vanished book from the selection") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2")
                val vm = observed(f.build())
                advanceUntilIdle()
                vm.toggleBookSelection("b2")

                // Another admin released b2; a scan held b3. Both arrive through sync, i.e. Room.
                f.inbox.held.value = setOf(BookId("b1"), BookId("b3"))
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                ready.bookIds shouldBe ["b1", "b3"]
                withClue("a book that is no longer held cannot stay selected for release") {
                    ready.selectedBookIds shouldBe emptySet()
                }
            }
        }

        test("releaseSelected dispatches one public release, and the books leave through Room") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2", "b3")
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.toggleBookSelection("b1")
                vm.toggleBookSelection("b2")
                vm.releaseSelected()
                advanceUntilIdle()

                f.inbox.releases.single() shouldBe ("lib1" to mapOf("b1" to emptyList<String>(), "b2" to []))
                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                ready.bookIds shouldBe ["b3"]
                ready.selectedBookIds shouldBe emptySet()
                ready.lastReleasedCount shouldBe 2
                ready.isReleasing shouldBe false
            }
        }

        test("a tap that lands on a book no longer held is never released") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2")
                val vm = observed(f.build())
                advanceUntilIdle()

                // A stale row: b9 left the inbox before the tap reached the ViewModel.
                vm.toggleBookSelection("b9")
                vm.toggleBookSelection("b1")
                advanceUntilIdle()
                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .selectedBookIds shouldBe setOf("b1")
                vm.releaseSelected()
                advanceUntilIdle()

                f.inbox.releases.single() shouldBe ("lib1" to mapOf("b1" to emptyList<String>()))
            }
        }

        test("a refused release is reported once, on the error bus, and keeps the books") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1")
                val refusal = ValidationError(message = "release failed")
                f.inbox.releaseResult = AppResult.Failure(refusal)
                val vm = observed(f.build())
                advanceUntilIdle()

                turbineScope {
                    val errors = f.errorBus.errors.testIn(backgroundScope)

                    vm.toggleBookSelection("b1")
                    vm.releaseSelected()
                    advanceUntilIdle()

                    errors.awaitItem() shouldBe refusal
                    val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    withClue("every platform already shows the bus; a second, screen-level copy says it twice") {
                        ready.error shouldBe null
                    }
                    ready.bookIds shouldBe ["b1"]
                    ready.isReleasing shouldBe false
                    errors.cancel()
                }
            }
        }

        test("a partial release says it once, in the confirmation, and keeps the books that stayed selected") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2", "b3", "b4")
                val incomplete = CollectionError.ReleaseIncomplete(failedBookIds = ["b2"])
                f.inbox.releaseResult = AppResult.Failure(incomplete)
                val vm = observed(f.build())
                advanceUntilIdle()

                turbineScope {
                    val errors = f.errorBus.errors.testIn(backgroundScope)

                    vm.toggleBookSelection("b1")
                    vm.toggleBookSelection("b2")
                    vm.toggleBookSelection("b3")
                    vm.releaseSelected()
                    advanceUntilIdle()

                    val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    // b1 and b3 left; b2 is still held, and still selected so Release retries it.
                    ready.bookIds shouldBe ["b2", "b4"]
                    ready.selectedBookIds shouldBe setOf("b2")
                    ready.lastReleasedCount shouldBe 2
                    ready.lastUnreleasedCount shouldBe 1
                    ready.isReleasing shouldBe false
                    ready.error shouldBe null
                    withClue("the confirmation already says how many couldn't be released; the bus would say it twice") {
                        errors.expectNoEvents()
                    }
                    errors.cancel()
                }

                vm.clearReleaseResult()
                advanceUntilIdle()
                val cleared = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                cleared.lastReleasedCount shouldBe null
                cleared.lastUnreleasedCount shouldBe 0
            }
        }

        test("a release in which every book stayed held confirms nothing and keeps the selection") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2")
                val incomplete = CollectionError.ReleaseIncomplete(failedBookIds = ["b1", "b2"])
                f.inbox.releaseResult = AppResult.Failure(incomplete)
                val vm = observed(f.build())
                advanceUntilIdle()

                turbineScope {
                    val errors = f.errorBus.errors.testIn(backgroundScope)

                    vm.selectAll()
                    vm.releaseSelected()
                    advanceUntilIdle()

                    // Nothing left, so there is no confirmation: the bus is the one place it is said.
                    errors.awaitItem() shouldBe incomplete
                    errors.expectNoEvents()
                    val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    ready.bookIds shouldBe ["b1", "b2"]
                    ready.selectedBookIds shouldBe setOf("b1", "b2")
                    ready.lastReleasedCount shouldBe null
                    ready.lastUnreleasedCount shouldBe 0
                    errors.cancel()
                }
            }
        }

        test("a full release reports nothing left behind") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1")
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.toggleBookSelection("b1")
                vm.releaseSelected()
                advanceUntilIdle()

                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .lastUnreleasedCount shouldBe 0
            }
        }

        test("a double tap on Release sends one release, not two") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1")
                f.inbox.releaseGate = CompletableDeferred()
                val vm = observed(f.build())
                advanceUntilIdle()
                vm.toggleBookSelection("b1")
                advanceUntilIdle()

                // Two taps inside one frame: nothing has been dispatched between them.
                vm.releaseSelected()
                vm.releaseSelected()
                advanceUntilIdle()

                f.inbox.releases.size shouldBe 1
                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .isReleasing shouldBe true
                f.inbox.releaseGate?.complete(Unit)
                advanceUntilIdle()
                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .isReleasing shouldBe false
            }
        }

        test("a release with no library to release into says so, and sends nothing") {
            runTest(dispatcher) {
                val f = Fixture()
                every { f.libraryRepo.observeAll() } returns flowOf([])
                f.inbox.hold("b1")
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.toggleBookSelection("b1")
                vm.releaseSelected()
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                ready.error shouldBe "No library available"
                ready.isReleasing shouldBe false
                f.inbox.releases shouldBe []
            }
        }

        test("a book released elsewhere and held again comes back unselected") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1", "b2")
                val vm = observed(f.build())
                advanceUntilIdle()
                vm.toggleBookSelection("b1")
                advanceUntilIdle()

                // Released elsewhere, then a rescan holds it again — both through sync, i.e. Room.
                f.inbox.held.value = setOf(BookId("b2"))
                advanceUntilIdle()
                f.inbox.hold("b1")
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                ready.bookIds shouldBe ["b2", "b1"]
                withClue("a selection made for a hold that has ended must not carry over to the new one") {
                    ready.selectedBookIds shouldBe emptySet()
                }
            }
        }

        test("nothing is read until someone observes the inbox") {
            runTest(dispatcher) {
                val f = Fixture()
                val vm = f.build()
                advanceUntilIdle()

                f.inbox.scanIssueLoads shouldBe 0
                vm.state.value shouldBe AdminInboxUiState.Loading
            }
        }

        test("the inbox stays Loading until the held set has been read, even if the issues arrive first") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.heldSource = MutableSharedFlow()
                f.inbox.scanIssues =
                    AppResult.Success([ScanIssue("i1", "Author/A", ScanIssueReason.FILE_UNREADABLE, null, 1L, 1L)])
                val vm = observed(f.build())
                advanceUntilIdle()

                withClue("a Ready with no books yet would claim nothing is held") {
                    vm.state.value shouldBe AdminInboxUiState.Loading
                }
            }
        }

        test("a failing local read is an Error, and Retry recovers") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.heldSource = flow { throw IllegalStateException("disk I/O error") }
                // Issues that load fine must not paper over the failed held read with a half-populated Ready.
                f.inbox.scanIssues =
                    AppResult.Success([ScanIssue("i1", "Author/A", ScanIssueReason.FILE_UNREADABLE, null, 1L, 1L)])
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Error>()

                f.inbox.heldSource = null
                f.inbox.hold("b1")
                vm.loadInboxBooks()
                advanceUntilIdle()

                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .bookIds shouldBe ["b1"]
            }
        }

        test("a scan that adds a book reloads the scan issues; the list itself needs no event") {
            runTest(dispatcher) {
                val f = Fixture()
                val vm = observed(f.build())
                advanceUntilIdle()
                val loadsBefore = f.inbox.scanIssueLoads

                f.adminEvents.emit(AdminEvent.InboxBookAdded(bookId = "b9", title = "Oathbringer"))
                advanceUntilIdle()

                f.inbox.scanIssueLoads shouldBe loadsBefore + 1
                withClue("held books come from Room; the event must not invent one") {
                    vm.state.value
                        .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                        .bookIds shouldBe []
                }
            }
        }

        test("scan issues load alongside the held books") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.scanIssues =
                    AppResult.Success(
                        [
                            ScanIssue(
                                id = "i1",
                                rootRelPath = "Author/No Audio Here",
                                reason = ScanIssueReason.NO_RECOGNIZED_AUDIO,
                                detail = "found: cover.jpg",
                                firstSeenAt = 1L,
                                lastSeenAt = 2L,
                            ),
                        ],
                    )
                val vm = observed(f.build())
                advanceUntilIdle()

                val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                ready.scanIssues.single().rootRelPath shouldBe "Author/No Audio Here"
                withClue("issues with no held books is a POPULATED inbox, not an empty one") {
                    ready.isEmpty shouldBe false
                }
            }
        }

        test("coming back to the inbox drops an issue that has cleared, without a loading flash") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.scanIssues =
                    AppResult.Success(
                        [
                            ScanIssue(
                                id = "i1",
                                rootRelPath = "H. G. Wells/The Time Machine",
                                reason = ScanIssueReason.NO_RECOGNIZED_AUDIO,
                                detail = null,
                                firstSeenAt = 1L,
                                lastSeenAt = 2L,
                            ),
                        ],
                    )
                val vm = f.build()
                vm.state.test {
                    var shown = awaitItem()
                    while ((shown as? AdminInboxUiState.Ready)?.scanIssues.isNullOrEmpty()) shown = awaitItem()

                    f.inbox.scanIssues = AppResult.Success([])
                    vm.loadScanIssues()

                    awaitItem().shouldBeInstanceOf<AdminInboxUiState.Ready>().scanIssues shouldBe []
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a failure loading issues does not take the whole inbox down with it") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.hold("b1")
                f.inbox.scanIssues = AppResult.Failure(TransportError.NetworkUnavailable())
                val vm = observed(f.build())
                advanceUntilIdle()

                withClue("the held-books half is independently useful — show what we do have") {
                    val ready = vm.state.value.shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    ready.bookIds shouldBe ["b1"]
                    ready.scanIssues shouldBe []
                }
            }
        }

        test("dismissing an issue drops it without a reload") {
            runTest(dispatcher) {
                val f = Fixture()
                f.inbox.scanIssues =
                    AppResult.Success(
                        [
                            ScanIssue("i1", "Author/A", ScanIssueReason.FILE_UNREADABLE, null, 1L, 1L),
                            ScanIssue("i2", "Author/B", ScanIssueReason.FILE_UNREADABLE, null, 1L, 1L),
                        ],
                    )
                val vm = observed(f.build())
                advanceUntilIdle()

                vm.dismissScanIssue("i1")
                advanceUntilIdle()

                vm.state.value
                    .shouldBeInstanceOf<AdminInboxUiState.Ready>()
                    .scanIssues
                    .map { it.id } shouldBe ["i2"]
            }
        }
    })
