package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.playback.PlayerSession
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [assistantIntentsModule]. The whitelist enumerates what the assistant's cores read but other modules
 * own: the session and the repositories (`playerModule`, `clientAuthModule`, `bookModule`, `libraryModule`,
 * `searchModule`, `shelfModule`, `listeningModule`).
 */
@OptIn(KoinExperimentalAPI::class)
class AssistantIntentsModuleVerifyTest :
    FunSpec({

        test("assistantIntentsModule wires up against its declared external dependencies") {
            assistantIntentsModule.verify(
                extraTypes =
                    [
                        AuthSession::class,
                        PlayerSession::class,
                        BookRepository::class,
                        HomeRepository::class,
                        SearchRepository::class,
                        ShelfRepository::class,
                        StatsRepository::class,
                        // The readiness's sign-in, handed on as a function reference: verify() sees its erased type.
                        Function1::class,
                        // The player's state, read off the session in the definition: verify() sees only the flow.
                        StateFlow::class,
                    ],
            )
        }
    })
