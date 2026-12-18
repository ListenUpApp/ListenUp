package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import kotlinx.coroutines.flow.first

/**
 * Who is signed in, once it is known ([AssistantReadiness] answers it); every assistant request that reads asks.
 *
 * A plain interface, not a `fun interface`: Swift Export bridges a public fun interface's SAM constructor, and for a
 * suspend method returning a generic type (this one's `AppResult<UserId>`) that bridge does not compile (Kotlin 2.4).
 */
interface AssistantSignIn {
    /** The signed-in listener, or why there is none. */
    suspend fun signedIn(): AppResult<UserId>
}

/**
 * What every platform's assistant reads from the listener's library: search, Continue Listening and their own stats.
 * Only what this device holds for the signed-in listener, and never a book held for review. Each read first waits
 * until it is known who that is ([signIn]): in a process started for the call, nothing else may have decided it yet.
 * What each request accepts is [AssistantRequests]' to decide.
 */
class AssistantQueries(
    private val search: SearchRepository,
    private val books: BookRepository,
    private val home: HomeRepository,
    private val stats: StatsRepository,
    private val signIn: AssistantSignIn,
) {
    /** The playable books best matching [query], best first, at most [SEARCH_LIMIT]; none when nothing matches. */
    suspend fun search(query: String): AppResult<List<BookListItem>> {
        val words = AssistantRequests.searchQuery(query).getOrElse { return AppResult.Failure(it) }
        val _ = signIn.signedIn().getOrElse { return AppResult.Failure(it) }
        // The playable search leaves held books out inside the index query, so they never take a place in the limit.
        val hits = search.searchPlayableBooks(words, SEARCH_LIMIT)
        if (hits.isEmpty()) return AppResult.Success([])
        val byId = books.getBookListItems(hits.map { it.id }).associateBy { it.id.value }
        return AppResult.Success(hits.mapNotNull { byId[it.id] })
    }

    /**
     * Up to [limit] books in progress, most recently played first, as Home's Continue Listening lists them; the limit
     * is [AssistantRequests.continueListeningLimit]'s to accept.
     */
    suspend fun continueListening(limit: Int?): AppResult<List<ContinueListeningBook>> {
        val count = AssistantRequests.continueListeningLimit(limit).getOrElse { return AppResult.Failure(it) }
        val _ = signIn.signedIn().getOrElse { return AppResult.Failure(it) }
        return home.getContinueListening(count)
    }

    /** The listener's own week: streaks, listening time and top genres, as the stats screen shows them. */
    suspend fun weeklyStats(): AppResult<WeeklyStats> {
        val _ = signIn.signedIn().getOrElse { return AppResult.Failure(it) }
        return AppResult.Success(stats.observeWeeklyStats().first())
    }

    /** Limits every platform's assistant shares. */
    companion object {
        /** The most books one search answers with. */
        const val SEARCH_LIMIT: Int = 10
    }
}
