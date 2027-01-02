package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.repository.LoadedBookRepositoryImpl
import com.calypsan.listenup.client.data.repository.RecentBooksImpl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.RecentBooks
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.playback.BedtimeDismissalStore
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeSleep
import com.calypsan.listenup.client.playback.BookStartOver
import com.calypsan.listenup.client.playback.LoadedBookPlayhead
import com.calypsan.listenup.client.playback.LoadedBookRetry
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerStartOver
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.SleepTimerManager
import com.calypsan.listenup.client.playback.WhatPlays
import com.calypsan.listenup.client.presentation.nowlistening.ObserveNowListening
import com.calypsan.listenup.client.presentation.player.PlayerSheetState
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.appCoroutineExceptionHandler
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.TimeZoneContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Qualifier for the player's process-lifetime scope. */
internal const val PLAYER_SCOPE = "playerScope"

/** Qualifier for "this platform keeps downloads" (the browser does not). Bound by each platform playback module. */
internal const val OFFLINE_COPIES = "offlineCopiesSupported"

/**
 * The shared player (spec §4): the loaded-book repository, the session that owns playback, the one sleep
 * timer, Now Playing's shared expansion and the [PlayerViewModel] factory. The
 * [com.calypsan.listenup.client.playback.PlayerEngine] and the [OFFLINE_COPIES] flag come from the platform
 * playback module. The session is created at start so a book started with no UI (Android Auto,
 * Media3 resumption) still becomes this device's loaded book.
 */
internal val playerModule =
    module {
        // The session's load generation and job are only touched on the main thread, like a viewModelScope.
        // This module is a composition root: it is where the player scope's dispatcher is chosen.
        single(named(PLAYER_SCOPE)) {
            @Suppress("InjectDispatcher")
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + appCoroutineExceptionHandler)
        }
        single { SleepTimerManager(scope = get(named(PLAYER_SCOPE))) }
        single<LoadedBookRepository> {
            LoadedBookRepositoryImpl(
                store = get(),
                bookRepository = get(),
                positionRepository = get(),
                homeRepository = get(),
                engine = get(),
                parts = get<ProgressTracker>().parts,
                partsOnRecord = get(),
            )
        }
        // The loaded book's live playhead, for Book Detail: the session is it.
        single<LoadedBookPlayhead> { get<PlayerSession>() }
        // The player's Retry, for Book Detail's Retry on the loaded book: the session is it.
        single<LoadedBookRetry> { get<PlayerSession>() }
        single(createdAtStart = true) {
            PlayerSession(
                engine = get(),
                loadedBooks = get(),
                bookRepository = get(),
                downloadRepository = get(),
                positionRepository = get(),
                availability = get(),
                inboxRepository = get(),
                networkMonitor = get(),
                serverReachability = get(),
                authSession = get(),
                sleepTimer = get(),
                playbackPreferences = get(),
                parts = get<ProgressTracker>().parts,
                errorBus = get(),
                offlineCopiesSupported = get(named(OFFLINE_COPIES)),
                scope = get(named(PLAYER_SCOPE)),
            )
        }
        // Plays from a place in the listening history, and takes it back. Lives as long as the player, so Undo does too.
        single {
            PlaceJump(
                session = get(),
                progressTracker = get(),
                positions = get(),
                server = get(),
                support = get(),
                books = get(),
                authSession = get(),
                partsOnRecord = get(),
            )
        }
        // Starts a book over from Book Detail, the player with it.
        single<BookStartOver> { PlayerStartOver(session = get(), progressTracker = get(), positions = get()) }
        // Starts a book for an assistant's function, which has no screen, and answers once it plays.
        single {
            PlaybackStarter(
                session = get(),
                loadedBooks = get(),
                homeRepository = get(),
                bookRepository = get(),
                inboxRepository = get(),
            )
        }
        // What Play of a book plays, for everything that names it.
        single { WhatPlays(session = get(), positions = get(), partsOnRecord = get()) }
        // What the launcher, iOS's quick actions and a car's open list offer.
        single<RecentBooks> {
            RecentBooksImpl(
                playerStates = get<PlayerSession>().state,
                homeRepository = get(),
                bookRepository = get(),
                bookDao = get(),
                positionDao = get(),
                partDao = get(),
                partMarkDao = get(),
            )
        }
        // What the home-screen widgets show.
        single {
            ObserveNowListening(
                authStates = get<AuthSession>().authState,
                playerStates = get<PlayerSession>().state,
                whatPlays = get<WhatPlays>()::observe,
                playhead = get(),
                homeRepository = get(),
                bookRepository = get(),
                inboxRepository = get(),
            )
        }
        single { BedtimeDismissalStore(get<SecureStorage>()) }
        // Bedtime starts with the player, like the session: it must already be watching when playback begins with no UI.
        // It is the only collector of the sleep timer's user cancellations, a single-consumer channel.
        single(createdAtStart = true) {
            val scope = get<CoroutineScope>(named(PLAYER_SCOPE))
            BedtimeSleep(
                phase = get<PlayerEngine>().phase,
                settings =
                    get<UserPreferencesRepository>()
                        .observePreferences()
                        .map { preferences -> preferences.bedtime }
                        .stateIn(scope, SharingStarted.Eagerly, BedtimeSettings.DEFAULT),
                timer = get(),
                dismissals = get(),
                clock = Clock.System,
                zone = { TimeZoneContext.System.currentTimeZone() },
                scope = scope,
            ).apply { start() }
        }
        // Now Playing's expansion, shared by every PlayerViewModel instance (each koinViewModel() store gets its own VM).
        single { PlayerSheetState() }
        factory {
            PlayerViewModel(
                session = get(),
                engine = get(),
                bookRepository = get(),
                contributorRepository = get(),
                documentRepository = get(),
                bookRatingRepository = get(),
                observeNextInSeries = get(),
                userRepository = get(),
                userPreferences = get(),
                authSession = get(),
                availability = get(),
                networkMonitor = get(),
                serverReachability = get(),
                playbackPreferences = get(),
                sheetState = get(),
                partsOnRecord = get(),
                placeJump = get(),
                history = get(),
                errorBus = get(),
            )
        }
        // What a player shows and does differently while a part of a book plays.
        factory {
            PlayingPartViewModel(
                session = get(),
                placeJump = get(),
                progressTracker = get(),
                partEnding = get(),
                partsOnRecord = get(),
                whatPlays = get(),
                history = get(),
                books = get(),
                errorBus = get(),
            )
        }
    }
