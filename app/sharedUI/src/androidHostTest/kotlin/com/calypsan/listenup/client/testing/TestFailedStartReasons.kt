package com.calypsan.listenup.client.testing

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.playback.FailedStartReasons
import com.calypsan.listenup.core.BookId
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The real [FailedStartReasons] over a book that isn't downloaded, on a device that is [isOnline], with a server that
 * [isServerReachable]. Left alone nothing stands in the book's way, so a failed start keeps its own error.
 */
internal fun testFailedStartReasons(
    held: Flow<Set<BookId>> = flowOf(emptySet()),
    authState: AuthState = AuthState.Authenticated(UserId("u1"), SessionId("s1")),
    isOnline: Boolean = true,
    isServerReachable: Boolean = isOnline,
): FailedStartReasons =
    FailedStartReasons(
        availability =
            mock<BookAvailability> {
                every { observe(any()) } returns
                    flowOf(
                        BookAvailability.State(
                            downloadStatus = BookDownloadStatus.NotDownloaded(""),
                            isPlaybackAvailable = true,
                            canPlay = isServerReachable,
                            canDownload = isServerReachable,
                            showServerWarning = !isServerReachable,
                            isWaitingForWifi = false,
                        ),
                    )
            },
        inboxRepository = mock<InboxRepository> { every { observeHeldBookIds() } returns held },
        networkMonitor = mock<NetworkMonitor> { every { onlineFlow } returns MutableStateFlow(isOnline) },
        authSession = mock<AuthSession> { every { this@mock.authState } returns MutableStateFlow(authState) },
        offlineCopiesSupported = true,
    )
