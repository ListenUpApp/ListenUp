package com.calypsan.listenup.client.features.bookdetail

import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.LoadedBook
import kotlinx.coroutines.flow.emptyFlow
import com.calypsan.listenup.api.dto.scan.ScanIssue
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookOrders
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.playback.BookPlayhead
import com.calypsan.listenup.client.playback.LoadedBookPlayhead
import com.calypsan.listenup.client.playback.LoadedBookRetry
import com.calypsan.listenup.client.domain.repository.BookVisibilityRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.TagRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailViewModel
import com.calypsan.listenup.client.testing.idlePlayerSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.MockMode
import com.calypsan.listenup.api.error.AppError
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.koin.dsl.module
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import dev.mokkery.everySuspend
import org.koin.core.module.Module
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.usecase.shelf.AddBooksToShelfUseCase

/** What the screen itself resolves from Koin while it shows the held book [bookId]. */
internal fun bookDetailScreenModule(
    bookId: String,
    sessionScope: CoroutineScope,
): Module =
    module {
        single<BookDetailPlatformActions> { mock(MockMode.autoUnit) }
        single<InstanceRepository> { mock(MockMode.autoUnit) }
        // The loading frame's cover resolves through these before the book arrives; a
        // cover already on disk keeps it off the network.
        single<ImageRepository> {
            mock(MockMode.autoUnit) {
                every { getBookCoverPath(any()) } returns "/tmp/cover-$bookId.webp"
                every { bookCoverExists(any()) } returns true
            }
        }
        single<ServerConfig> { mock(MockMode.autoUnit) }
        single<AuthSession> { mock(MockMode.autoUnit) }
        single<PlayerSession> { idlePlayerSession(sessionScope) }
    }

/**
 * The real view model of a held book, read by an admin. Deleting it is refused with each of [refusals] in turn,
 * and adding it to a shelf or a collection with [addingRefusedWith]. A held
 * book keeps the page to what needs no Koin graph beyond [bookDetailScreenModule]: its ordinary page adds rating,
 * readers and Hardcover sections.
 */
internal fun heldBookViewModel(
    heldBookId: String,
    inbox: InboxRepository,
    errorBus: ErrorBus = ErrorBus(),
    refusals: List<AppError> = [],
    addingRefusedWith: AppError = TransportError.NetworkUnavailable(),
    orders: Flow<BookOrders> = flowOf(BookOrders()),
): BookDetailViewModel {
    val refusalsLeft = ArrayDeque(refusals)
    val book =
        BookDetail(
            id = BookId(heldBookId),
            libraryId = LibraryId("lib"),
            folderId = FolderId("folder"),
            title = "The Ministry of Time",
            authors = [],
            narrators = [],
            duration = 42_720_000L,
            // A local path keeps the cover on its synchronous path, clear of Koin.
            coverPath = "/tmp/cover-$heldBookId.webp",
            addedAt = Timestamp(0L),
            updatedAt = Timestamp(0L),
        )
    return BookDetailViewModel(
        bookRepository =
            mock<BookRepository> {
                every { observeBookDetail(heldBookId) } returns flowOf(book)
                every { observeChapters(heldBookId) } returns flowOf([])
                every { observeMatchRecord(heldBookId) } returns flowOf(null)
                everySuspend { deleteBook(any()) } calls { AppResult.Failure(refusalsLeft.removeFirst()) }
            },
        tagRepository = mock<TagRepository> { every { observeAll() } returns flowOf([]) },
        playbackPositionRepository =
            mock<PlaybackPositionRepository> {
                every { observe(any()) } returns flowOf(null)
            },
        userRepository =
            mock<UserRepository> {
                every { observeCurrentUser() } returns flowOf(null)
                every { observeIsAdmin() } returns flowOf(true)
            },
        permissionsRepository = mock<PermissionsRepository> { every { observeCan(any()) } returns flowOf(true) },
        shelfRepository =
            mock<ShelfRepository> {
                every { observeMyShelves(any()) } returns flowOf([])
                every { observeShelvesContainingBook(any()) } returns flowOf([])
            },
        collectionRepository =
            mock<CollectionRepository> {
                every { observeCollections() } returns flowOf([])
                everySuspend { addBook(any(), any()) } returns AppResult.Failure(addingRefusedWith)
            },
        addBooksToShelfUseCase =
            mock<AddBooksToShelfUseCase> {
                everySuspend { invoke(any(), any()) } returns AppResult.Failure(addingRefusedWith)
            },
        createShelfUseCase = mock(MockMode.autoUnit),
        errorBus = errorBus,
        bookAvailability =
            object : BookAvailability {
                override fun observe(bookId: BookId): Flow<BookAvailability.State> =
                    flowOf(
                        BookAvailability.State(
                            downloadStatus = BookDownloadStatus.NotDownloaded(bookId.value),
                            isPlaybackAvailable = true,
                            canPlay = true,
                            canDownload = true,
                            showServerWarning = false,
                            isWaitingForWifi = false,
                        ),
                    )
            },
        serverReachability =
            object : ServerReachability {
                override val regained: Flow<Unit> = emptyFlow()

                override val state = MutableStateFlow<Reachability>(Reachability.Unknown)

                override suspend fun retry() = Unit
            },
        documentRepository =
            mock<DocumentRepository> { every { observeDocuments(any()) } returns flowOf([]) },
        inboxRepository = inbox,
        bookVisibilityRepository =
            mock<BookVisibilityRepository> { every { observeBookVisibility(any()) } returns flowOf(null) },
        bookEditRepository = mock<BookEditRepository>(),
        seriesRepository =
            mock<SeriesRepository> {
                every { observeHierarchy() } returns flowOf(SeriesHierarchy.Empty)
            },
        undoMatch = mock(),
        userProfileRepository = mock(),
        loadedBookRepository =
            mock<LoadedBookRepository> { every { observe() } returns flowOf(LoadedBook.NothingLoaded) },
        playhead =
            object : LoadedBookPlayhead {
                override val playhead = MutableStateFlow<BookPlayhead?>(null)
            },
        loadedBookRetry =
            object : LoadedBookRetry {
                override fun retryServerFor(bookId: BookId) = Unit
            },
        observeBookOrders = { orders },
        startDayAvailability = flowOf(FeatureAvailability.Available),
        finishDayAvailability = flowOf(FeatureAvailability.Available),
    )
}

/** An inbox holding exactly [held], counting the releases it is asked for and finishing none. */
internal class HeldInbox(
    held: BookId,
) : InboxRepository {
    private val heldIds = MutableStateFlow(setOf(held))
    var releases = 0
        private set

    override fun observeHeldBookIds(): Flow<Set<BookId>> = heldIds

    override suspend fun releaseBooks(
        libraryId: String,
        assignments: Map<String, List<String>>,
    ): AppResult<Unit> {
        releases++
        // Stays in flight: a finished release turns the page into the ordinary one, whose
        // rating, readers and Hardcover sections need a Koin graph this spec does not build.
        awaitCancellation()
    }

    override suspend fun listScanIssues(): AppResult<List<ScanIssue>> = AppResult.Success([])

    override suspend fun dismissScanIssue(issueId: String): AppResult<Unit> = AppResult.Success(Unit)
}
