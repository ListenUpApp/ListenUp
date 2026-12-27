package com.calypsan.listenup.client.features.bookedit

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookEditData
import com.calypsan.listenup.client.domain.model.BookMetadata
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.book.LoadBookForEditUseCase
import com.calypsan.listenup.client.presentation.bookedit.BookEditViewModel
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf

/**
 * Edit Book's view model with [book] loaded, for a test that draws the real screen. [aiNarration] is whether the server
 * can keep "Narrated by AI".
 */
internal fun bookEditViewModel(
    book: BookEditData = longOrbit,
    aiNarration: FeatureAvailability = FeatureAvailability.Available,
): BookEditViewModel {
    val load: LoadBookForEditUseCase = mock { everySuspend { invoke(any()) } returns AppResult.Success(book) }
    val collections: CollectionRepository =
        mock {
            every { observeCollections() } returns flowOf([])
            every { observeBookCollectionIds(any()) } returns flowOf([])
        }
    val users: UserRepository = mock { every { observeIsAdmin() } returns flowOf(false) }
    return BookEditViewModel(
        loadBookForEditUseCase = load,
        updateBookUseCase = mock(),
        contributorRepository = mock(),
        seriesRepository = mock(),
        collectionRepository = collections,
        bookEditRepository = mock(),
        userRepository = users,
        inboxRepository = mock { every { observeHeldBookIds() } returns flowOf([]) },
        imageStagingRepository = mock(),
        availabilities = { feature ->
            flowOf(if (feature == ServerFeature.NARRATED_BY_AI) aiNarration else FeatureAvailability.Available)
        },
        errorBus = ErrorBus(),
    )
}

internal val longOrbit =
    BookEditData(
        bookId = "b1",
        metadata =
            BookMetadata(
                title = "The Long Orbit",
                sortTitle = "Long Orbit, The",
                subtitle = "A Novel",
                description = "Two engineers keep a failing station alive.",
                publishYear = "2024",
                publisher = "Harbour Audio",
                language = "en",
                isbn = "",
                asin = "",
                abridged = false,
                addedAt = null,
            ),
        contributors = [],
        series = [],
        genres = [],
        tags = [],
        moods = [],
        allGenres = [],
        allTags = [],
        allMoods = [],
        coverPath = null,
    )
