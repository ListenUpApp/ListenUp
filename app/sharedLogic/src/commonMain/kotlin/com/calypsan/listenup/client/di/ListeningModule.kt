package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.repository.ListeningHistoryRepositoryImpl
import com.calypsan.listenup.client.data.repository.PartMarksOnSave
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.repository.StatsRepositoryImpl
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.stats.statsZone
import com.calypsan.listenup.client.playback.ListeningEventRecorder
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Listening aggregate Koin wiring — API, repositories for the listening/stats domain
 * (listening stats, listening events, playback positions).
 *
 * External dependencies (owned by other modules):
 *  - [com.calypsan.listenup.client.data.remote.ApiClientFactory] — `networkModule`
 *  - [com.calypsan.listenup.client.data.local.db.ListeningEventDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.GenreDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.PlaybackPositionDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.TransactionRunner] — `persistenceModule`
 *  - [com.calypsan.listenup.client.domain.repository.AuthSession] — `clientAuthModule`
 *  - [com.calypsan.listenup.client.data.sync.PendingOperationQueue] — `clientSyncModule`
 *  - [com.calypsan.listenup.client.domain.repository.UserPreferencesRepository] — `libraryModule`
 */
internal val listeningModule: Module =
    module {
        // StatsRepository for computing listening stats locally from events
        single<StatsRepository> {
            StatsRepositoryImpl(
                listeningEventDao = get(),
                genreDao = get(),
                playbackPositionDao = get(),
                authSession = get(),
                statsZone = statsZone(get<UserPreferencesRepository>().observePreferences()),
            )
        }

        // The listener's history by day, from the same local events
        single<ListeningHistoryRepository> {
            ListeningHistoryRepositoryImpl(
                dao = get(),
                chapterDao = get(),
                authSession = get(),
                imageStorage = get(),
                deviceInfo = get(),
                statsZone = statsZone(get<UserPreferencesRepository>().observePreferences()),
            )
        }

        // PlaybackPositionRepository for position tracking (SOLID: interface in domain, impl in data)
        single<PlaybackPositionRepository> {
            PlaybackPositionRepositoryImpl(
                dao = get(),
                partMarks =
                    PartMarksOnSave(
                        markDao = get(),
                        partDao = get(),
                        bookDao = get(),
                        positionDao = get(),
                        listeningEventDao = get(),
                        sentMarks = get(),
                    ),
                transactionRunner = get(),
                pendingQueue = get(),
                authSession = get(),
                serverSupport = get(),
                deviceInfo = get(),
            )
        }

        // Listening event recorder — span state machine for listening history.
        // Single source for the binding (previously duplicated across all four platform
        // playback modules); platform-independent because every dependency resolves via get().
        single {
            ListeningEventRecorder(
                listeningEventDao = get(),
                tentativeSpanDao = get(),
                transactionRunner = get(),
                enqueue = { entityId, payload, ownerUserId ->
                    // signal = false: the enqueue runs inside the recorder's finalize transaction, so
                    // the drain signal is deferred to signalEnqueued (post-commit) — a pre-commit tick
                    // would strand the op (see PendingOperationQueue.enqueue / OfflineEditor).
                    get<PendingOperationQueue>()
                        .enqueue(
                            channel = OutboxChannels.ListeningEvents,
                            entityId = entityId,
                            op = OpKind.Upsert,
                            payload = payload,
                            ownerUserId = ownerUserId,
                            signal = false,
                        )
                },
                signalEnqueued = { get<PendingOperationQueue>().signalEnqueued() },
                currentUserId = { get<AuthSession>().getUserId() },
                deviceInfo = get(),
            )
        }
    }
