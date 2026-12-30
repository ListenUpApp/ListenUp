package com.calypsan.listenup.client.presentation.seriesdetail

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle

/** An open page, over a repository that applies what it is told. */
internal class OpenPage(
    val viewModel: SeriesDetailViewModel,
    val repository: FakeReadingOrderRepository,
    val errorBus: ErrorBus,
    private val positions: MutableStateFlow<Map<BookId, PlaybackPosition>>,
    /** The screen watching the page: cancel it to put the page in the background. */
    val screen: Job,
) {
    val ready get() = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
    val numbered get() = ready.order.list.shouldBeInstanceOf<SeriesOrderList.Numbered>()

    /** Closes the page: its ViewModel is cleared, as a platform clears it. */
    fun leave() = ViewModelStore().apply { put("page", viewModel) }.clear()

    fun finish(vararg books: String) = books.forEach { position(it, isFinished = true) }

    fun start(book: String) = position(book, isFinished = false)

    /** Leaves [book] in the part [entryId] of it. */
    fun startPart(
        book: String,
        entryId: String,
    ) = position(book, isFinished = false, entryId = entryId)

    private fun position(
        book: String,
        isFinished: Boolean,
        entryId: String? = null,
    ) {
        positions.value +=
            BookId(book) to
            PlaybackPosition(
                bookId = book,
                positionMs = 600_000,
                playbackSpeed = 1f,
                hasCustomSpeed = false,
                volumeBoostDb = 0f,
                hasCustomBoost = false,
                measuredGainDb = null,
                updatedAtMs = 0,
                syncedAtMs = null,
                lastPlayedAtMs = null,
                isFinished = isFinished,
                readingOrderEntryId = entryId,
            )
    }
}

internal fun TestScope.openPage(
    seriesId: String,
    readingOrders: ReadingOrders,
    books: List<BookListItem> = library,
    access: FakePermissionsRepository = FakePermissionsRepository(),
    reader: User? = null,
    held: Set<String> = emptySet(),
    makingOrders: FeatureAvailability = FeatureAvailability.Available,
    guests: List<BookListItem> = [],
    chapters: Map<String, List<Chapter>> = emptyMap(),
    series: List<Series> = cosmereSeries,
): OpenPage {
    val seriesRepository = cosmereRepository(MutableStateFlow(books), held, series)
    val imageRepository: ImageRepository = mock()
    every { imageRepository.seriesCoverExists(any()) } returns false
    val positions = MutableStateFlow<Map<BookId, PlaybackPosition>>(emptyMap())
    val playbackPositions: PlaybackPositionRepository = mock()
    every { playbackPositions.observeAll() } returns positions
    val networkMonitor: NetworkMonitor = mock()
    every { networkMonitor.onlineFlow } returns MutableStateFlow(true)
    val repository = FakeReadingOrderRepository(MutableStateFlow(readingOrders))
    val errorBus = ErrorBus()
    val viewModel =
        SeriesDetailViewModel(
            seriesRepository = seriesRepository,
            readingOrderRepository = repository,
            bookRepository = FakeBookRepository(books + guests, chapters),
            imageRepository = imageRepository,
            playbackPositionRepository = playbackPositions,
            permissionsRepository = access,
            userRepository = FakeUserRepository().apply { currentUser.value = reader },
            networkMonitor = networkMonitor,
            availabilities = FakeFeatureAvailabilities().apply { set(ServerFeature.EDIT_READING_ORDER, makingOrders) },
            seriesEditRepository = mock(),
            errorBus = errorBus,
        )
    val screen = backgroundScope.launch { viewModel.state.collect { } }
    viewModel.loadSeries(seriesId)
    advanceUntilIdle()
    return OpenPage(viewModel, repository, errorBus, positions, screen)
}
