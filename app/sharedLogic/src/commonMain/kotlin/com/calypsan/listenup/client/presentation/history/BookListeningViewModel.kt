package com.calypsan.listenup.client.presentation.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.client.core.fallbackTo
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

private val logger = KotlinLogging.logger {}

/** The "Your listening" row of one book's page. */
class BookListeningViewModel internal constructor(
    bookId: String,
    repository: ListeningHistoryRepository,
) : ViewModel() {
    /** What the listener's time with the book adds up to, or null for no row: never listened to, or not known yet. */
    val totals: StateFlow<ListeningTotals?> =
        repository
            .observeTotals(bookId)
            .fallbackTo { e ->
                logger.error(e) { "Couldn't add up the listening for $bookId" }
                null
            }.stateIn(viewModelScope, WhileSubscribedForUi, initialValue = null)
}
