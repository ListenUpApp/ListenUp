package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.HardcoverService
import com.calypsan.listenup.api.dto.hardcover.HardcoverBookCandidate
import com.calypsan.listenup.api.dto.hardcover.HardcoverBookMatch
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.dto.hardcover.HardcoverLinkPrompt
import com.calypsan.listenup.api.dto.hardcover.HardcoverMatchMethod
import com.calypsan.listenup.api.dto.hardcover.HardcoverShareMode
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onSuccess
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ServerUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Instant

private val logger = KotlinLogging.logger {}

private const val MATCH_CHANGE_BUFFER = 16

/**
 * RPC implementation of [HardcoverRepository] over [HardcoverService].
 *
 * The connection watch is infinite by contract, so it resubscribes exactly as
 * [RegistrationPolicyStreamImpl] does: an [RpcEvent.Error] or completion is never surfaced as
 * termination, the loop backs off (capped, reset by any live emission) and resubscribes, and the
 * fresh subscription's current-value emit recovers whatever changed while disconnected — including
 * a device sign-in the server finished while the socket was down.
 *
 * However many screens collect it, there is one watch. It lives in [scope], runs only while somebody collects, and
 * belongs to one sign-in on one server: nobody is ever given a value that was read for another.
 *
 * Sharing the watch shares its wait between attempts, so a screen that opens cuts that wait short, as does
 * [connectionRegained]: the wait can have grown to a minute by the time the server is back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class HardcoverRepositoryImpl(
    private val channel: RpcChannel<HardcoverService>,
    authState: Flow<AuthState>,
    activeUrl: Flow<ServerUrl?>,
    private val connectionRegained: Flow<Unit>,
    scope: CoroutineScope,
    private val clock: Clock = Clock.System,
) : HardcoverRepository {
    // In memory on purpose: "just now" is this session's knowledge, and a restart rightly forgets it.
    private val linkTimes = MutableStateFlow<Map<BookId, Instant>>(emptyMap())

    // Conflated: however many ask, there is one attempt to make.
    private val attemptRequests = Channel<Unit>(Channel.CONFLATED)

    private val listener: Flow<Listener?> =
        combine(authState, activeUrl) { auth, url -> (auth as? AuthState.Authenticated)?.let { Listener(it, url) } }
            .distinctUntilChanged()

    private val watch: SharedFlow<Watched> =
        listener
            .flatMapLatest { current ->
                if (current == null) emptyFlow() else watchConnection().map { Watched(current, it) }
            }.shareIn(
                scope = scope,
                // Nothing is kept once nobody watches: the next one to ask must not see how things were back then.
                started = SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
                replay = 1,
            )

    override fun linkedAt(bookId: BookId): Instant? = linkTimes.value[bookId]

    override val matchChanges: Flow<BookId>
        field = MutableSharedFlow<BookId>(extraBufferCapacity = MATCH_CHANGE_BUFFER)

    // Re-asking for a full pull is harmless: a second press only restarts the pull it already asked for.
    override suspend fun syncNow(): AppResult<Unit> = channel.call(idempotent = true) { it.syncNow() }

    override suspend fun searchCatalog(query: String): AppResult<List<HardcoverBookCandidate>> =
        channel.call(idempotent = true) { it.searchCatalog(query) }

    // Linking the same book to the same pick twice leaves one link; unlinking twice, one NEEDS_MATCH.
    override suspend fun linkBook(
        bookId: BookId,
        hcBookId: Long,
        hcEditionId: Long?,
    ): AppResult<Unit> =
        channel
            .call(idempotent = true) { it.linkBook(bookId, hcBookId, hcEditionId) }
            .onSuccess {
                linkTimes.update { times -> times + (bookId to clock.now()) }
                matchChanges.tryEmit(bookId)
            }

    // Putting the same match back twice leaves it as it was. Not a fresh match, so "just now" is forgotten.
    override suspend fun restoreMatch(
        bookId: BookId,
        hcBookId: Long,
        hcEditionId: Long?,
        method: HardcoverMatchMethod,
    ): AppResult<Unit> =
        channel
            .call(idempotent = true) { service ->
                service.restoreMatch(
                    bookId = bookId,
                    hcBookId = hcBookId,
                    hcEditionId = hcEditionId,
                    method = method,
                )
            }.onSuccess {
                linkTimes.update { times -> times - bookId }
                matchChanges.tryEmit(bookId)
            }

    override suspend fun unlinkBook(bookId: BookId): AppResult<Unit> =
        channel.call(idempotent = true) { it.unlinkBook(bookId) }.onSuccess {
            linkTimes.update { times -> times - bookId }
            matchChanges.tryEmit(bookId)
        }

    override suspend fun booksNeedingMatch(): AppResult<List<BookId>> =
        channel.call(idempotent = true) { it.booksNeedingMatch() }

    override suspend fun bookMatch(bookId: BookId): AppResult<HardcoverBookMatch> =
        channel.call(idempotent = true) { it.bookMatch(bookId) }

    // Keeping a book off twice leaves it off; syncing it again twice leaves it synced.
    override suspend fun setBookSynced(
        bookId: BookId,
        synced: Boolean,
    ): AppResult<Unit> =
        channel
            .call(idempotent = true) { it.setBookSynced(bookId, synced) }
            .onSuccess { matchChanges.tryEmit(bookId) }

    override suspend fun keptOffBooks(): AppResult<List<BookId>> = channel.call(idempotent = true) { it.keptOffBooks() }

    // Matched against the listener of this moment: just after a change, the shared watch still replays the last one's.
    override fun observeConnection(): Flow<HardcoverConnection> =
        listener.flatMapLatest { current ->
            watch
                .filter { it.listener == current }
                .map { it.connection }
                .onStart { attemptRequests.trySend(Unit) }
        }

    private fun watchConnection(): Flow<HardcoverConnection> =
        merge(connectionAttempts(), connectionRegained.transform { attemptRequests.trySend(Unit) })

    private fun connectionAttempts(): Flow<HardcoverConnection> =
        flow {
            var backoffMs = INITIAL_RESUBSCRIBE_DELAY_MS
            while (true) {
                // Whoever asked before now is answered by this attempt.
                val _ = attemptRequests.tryReceive()
                channel.stream { it.observeConnection() }.collect { event ->
                    when (event) {
                        is RpcEvent.Data -> {
                            // A live emission proves the watch is healthy — reset the backoff so
                            // the next drop reconnects promptly.
                            backoffMs = INITIAL_RESUBSCRIBE_DELAY_MS
                            emit(event.value)
                        }

                        // Transport faults arrive as one Error then completion (see
                        // RpcChannel.stream); the outer loop resubscribes either way.
                        is RpcEvent.Error -> {
                            logger.warn { "Hardcover connection watch errored (${event.error.code}); resubscribing" }
                        }

                        is RpcEvent.Complete -> {}
                    }
                }
                backoffMs =
                    if (attemptRequestedWithin(backoffMs)) {
                        INITIAL_RESUBSCRIBE_DELAY_MS
                    } else {
                        (backoffMs * 2).coerceAtMost(MAX_RESUBSCRIBE_DELAY_MS)
                    }
            }
        }

    /**
     * Waits [waitMs], or until somebody asks for an attempt, and says whether they did. The first
     * [INITIAL_RESUBSCRIBE_DELAY_MS] are always waited out, so asking often never means trying more often than that.
     */
    private suspend fun attemptRequestedWithin(waitMs: Long): Boolean {
        delay(INITIAL_RESUBSCRIBE_DELAY_MS)
        return withTimeoutOrNull(waitMs - INITIAL_RESUBSCRIBE_DELAY_MS) { attemptRequests.receive() } != null
    }

    // Not idempotent: starting again replaces the pending code, so a blind re-fire after a lost
    // response could invalidate the code the user is already entering.
    override suspend fun startLink(): AppResult<HardcoverLinkPrompt> =
        channel.call(idempotent = false) { it.startLink() }

    override suspend fun disconnect(): AppResult<Unit> = channel.call(idempotent = true) { it.disconnect() }

    // Choosing the same mode twice leaves it chosen, so a blind retry is safe.
    override suspend fun setShareMode(mode: HardcoverShareMode): AppResult<Unit> =
        channel.call(idempotent = true) { it.setShareMode(mode) }

    // A second send queues only what isn't sent or queued yet, so a blind retry is safe.
    override suspend fun sendHistory(): AppResult<Unit> = channel.call(idempotent = true) { it.sendHistory() }

    // Dismissing twice leaves it dismissed.
    override suspend fun dismissHistory(): AppResult<Unit> = channel.call(idempotent = true) { it.dismissHistory() }

    // Idempotent server-side (a stale check), so a blind retry is safe.
    override suspend fun syncIfStale(): AppResult<Unit> = channel.call(idempotent = true) { it.syncIfStale() }

    /** Whose connection is watched: one sign-in, on the server at [url]. */
    private data class Listener(
        val signIn: AuthState.Authenticated,
        val url: ServerUrl?,
    )

    /** A [connection] and the [listener] it was read for. */
    private data class Watched(
        val listener: Listener,
        val connection: HardcoverConnection,
    )
}
