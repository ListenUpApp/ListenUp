package com.calypsan.listenup.client.presentation.player

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookDocument
import com.calypsan.listenup.client.domain.model.ListenerRating
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.usecase.readingorder.FollowedReading
import com.calypsan.listenup.client.domain.usecase.series.ObserveNextInSeriesUseCase
import com.calypsan.listenup.client.playback.NoPartsOnRecord
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.test.fake.FakeBookRatingRepository
import com.calypsan.listenup.client.test.fake.FakeDocumentRepository
import com.calypsan.listenup.client.test.fake.FakeListeningHistoryPlaces
import com.calypsan.listenup.client.test.fake.FakeServerPlaces
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.FakeUserPreferencesRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope

/** A [PlayerViewModel] over a [PlayerSessionRig]'s fakes, plus the Room reads only the projection makes. */
internal class PlayerViewModelRig(
    testScope: TestScope,
    storedBookId: String? = null,
    isAdmin: Boolean = false,
    /** What comes after a finished book; nothing unless a spec says so. */
    private val observeNextInSeries: ObserveNextInSeriesUseCase? = null,
    /** The followed orders the finished book is in; none unless a spec says so. */
    private val followedReading: FollowedReading = FollowedReading(),
    private val partsOnRecord: PartsOnRecord = NoPartsOnRecord,
) {
    val s = PlayerSessionRig(testScope, storedBookId)
    val users = FakeUserRepository(initialIsAdmin = isAdmin)
    val userPreferences = FakeUserPreferencesRepository()

    /** Every loaded book's documents. */
    val documentList = MutableStateFlow<List<BookDocument>>([])

    /** Every loaded book's listener ratings. */
    val ratingList = MutableStateFlow<List<ListenerRating>>([])

    /** Per book: while a gate is open (incomplete), the book's documents, and so its `PlayerBook`, have not loaded yet. */
    val documentGates = mutableMapOf<String, CompletableDeferred<Unit>>()

    val documents =
        FakeDocumentRepository(
            documents = documentList,
            beforeObserve = { id -> documentGates[id.value]?.await() },
        )

    /** What [DocumentRepository.ensureLocal] answers. */
    var ensureLocalResult: AppResult<String>
        get() = documents.ensureLocalResult
        set(value) {
            documents.ensureLocalResult = value
        }
    val contributors =
        mock<ContributorRepository> {
            every { observeRolesWithCountForContributor(any()) } returns flowOf([])
        }
    val ratings = FakeBookRatingRepository(ratings = ratingList)
    val series = mock<SeriesRepository> { every { observeSeriesWithBooks(any()) } returns flowOf(null) }
    val errorBus = ErrorBus()
    val sheet = PlayerSheetState()

    private val placeJump =
        PlaceJump(
            session = s.session,
            progressTracker =
                ProgressTracker(
                    downloadRepository = s.downloads,
                    positionRepository = s.positions,
                    scope = s.scope,
                    errorBus = errorBus,
                    saveDispatcher = s.scope.ownDispatcher,
                ),
            positions = s.positions,
            server = FakeServerPlaces(),
            support = FakeServerSupport(),
            books = s.books,
            authSession = s.auth,
            partsOnRecord = partsOnRecord,
        )

    /** A second VM over the same session and sheet, as a second screen's store would get. */
    fun newVm(): PlayerViewModel =
        PlayerViewModel(
            session = s.session,
            engine = s.engine,
            bookRepository = s.books,
            contributorRepository = contributors,
            documentRepository = documents,
            bookRatingRepository = ratings,
            observeNextInSeries =
                observeNextInSeries
                    ?: ObserveNextInSeriesUseCase(s.books, series, s.inbox) { flowOf(followedReading) },
            userRepository = users,
            userPreferences = userPreferences,
            authSession = s.auth,
            availability = s.availability,
            networkMonitor = s.network,
            serverReachability = s.reachability,
            playbackPreferences = s.preferences,
            sheetState = sheet,
            partsOnRecord = partsOnRecord,
            placeJump = placeJump,
            history = FakeListeningHistoryPlaces,
            errorBus = errorBus,
        )

    val vm = newVm()

    fun close() = s.close()
}
