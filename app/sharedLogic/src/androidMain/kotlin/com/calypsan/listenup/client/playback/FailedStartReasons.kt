package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.core.resultWithin
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlin.time.Duration.Companion.milliseconds

private val logger = KotlinLogging.logger {}

/**
 * How long a failed start waits to learn what stood in its way. The answer comes from this device alone (Room and what
 * is already known of the network), so it is normally immediate; a car is waiting for the refusal meanwhile.
 */
private val REASON_WITHIN = 500.milliseconds

/**
 * Tells a start with no screen of its own (the car, the Assistant, a headset) why it failed, as the player tells its
 * own: by what stands in the book's way, from the same [UnavailableReasons], before what the prepare made of it.
 *
 * Here rather than in `commonMain` because only the Android media service asks from outside this module, and a public
 * type there would be exported to iOS too.
 */
class FailedStartReasons(
    availability: BookAvailability,
    inboxRepository: InboxRepository,
    networkMonitor: NetworkMonitor,
    authSession: AuthSession,
    offlineCopiesSupported: Boolean,
) {
    private val unavailableReasons =
        UnavailableReasons(
            availability = availability,
            inboxRepository = inboxRepository,
            networkMonitor = networkMonitor,
            authSession = authSession,
            offlineCopiesSupported = offlineCopiesSupported,
        )

    /**
     * Why [bookId], whose prepare failed with [error], couldn't start: what stands in its way now, or [error] itself
     * when nothing does, or when that can't be read or isn't known within [REASON_WITHIN].
     */
    suspend fun reasonFor(
        bookId: BookId,
        error: AppError,
    ): AppError =
        resultWithin(REASON_WITHIN) {
            unavailableReasons
                .observe(bookId)
                .catch { logger.warn(it) { "Could not read why ${bookId.value} is unavailable" } }
                .firstOrNull()
        } ?: error
}
