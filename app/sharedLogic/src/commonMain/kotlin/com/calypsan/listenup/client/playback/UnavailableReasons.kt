package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Why a book can't play right now: it is held for review, the session has lapsed, the device is offline without the
 * book, or the server can't be reached. The one place that asks, for the player and for a start with no screen alike.
 *
 * It knows nothing of the engine and holds no state, so whoever needs an answer can make one. Internal, because every
 * public type here is exported to iOS, which has no use for it; the Android media service, in another module, asks
 * through `FailedStartReasons`.
 */
internal class UnavailableReasons(
    private val availability: BookAvailability,
    private val inboxRepository: InboxRepository,
    private val networkMonitor: NetworkMonitor,
    private val authSession: AuthSession,
    private val offlineCopiesSupported: Boolean,
) {
    /** Why [bookId] can't play right now, before Play is pressed, or null. */
    fun observe(bookId: BookId): Flow<AppError?> =
        combine(
            flow = inboxRepository.observeHeldBookIds().map { bookId in it },
            flow2 = authSession.authState.map { it is AuthState.SessionLapsed },
            flow3 = availability.observe(bookId),
            flow4 = networkMonitor.onlineFlow,
        ) { held, lapsed, available, online ->
            unavailableReasonOf(
                isHeld = held,
                isSessionLapsed = lapsed,
                hasDownloadedAudio = available.downloadStatus is BookDownloadStatus.Completed,
                canPlay = available.canPlay,
                isDeviceOnline = online,
                offlineCopiesSupported = offlineCopiesSupported,
            )
        }.distinctUntilChanged()
}
