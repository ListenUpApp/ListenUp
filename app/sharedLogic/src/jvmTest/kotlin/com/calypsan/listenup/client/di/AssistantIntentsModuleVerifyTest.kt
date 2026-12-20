package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerSession
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [assistantIntentsModule], and through its `includes` the [assistantCoreModule] it shares with Android.
 * The whitelist enumerates what the assistant reads but other modules own: the session, its starter and the
 * repositories (`playerModule`, `clientAuthModule` with its sign-in decision, `bookModule`, `libraryModule`, `searchModule`, `shelfModule`,
 * `listeningModule`).
 */
@OptIn(KoinExperimentalAPI::class)
class AssistantIntentsModuleVerifyTest :
    FunSpec({

        test("assistantIntentsModule wires up against its declared external dependencies") {
            assistantIntentsModule.verify(
                extraTypes =
                    [
                        AuthSession::class,
                        SignInDecision::class,
                        PlayerSession::class,
                        PlaybackStarter::class,
                        InboxRepository::class,
                        BookRepository::class,
                        HomeRepository::class,
                        SearchRepository::class,
                        ShelfRepository::class,
                        StatsRepository::class,
                        // The player's state, read off the session in the definition: verify() sees only the flow.
                        StateFlow::class,
                    ],
            )
        }
    })
