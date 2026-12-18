package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.assistant.AssistantIntents
import com.calypsan.listenup.client.assistant.AssistantPlayer
import com.calypsan.listenup.client.assistant.AssistantPlayerCommands
import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantShelving
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.assistant.SessionAssistantPlayer
import com.calypsan.listenup.client.playback.PlayerSession
import org.koin.dsl.module

/**
 * The assistant's requests as iOS's App Intents make them ([AssistantIntents]), over the cores every platform's
 * assistant shares. Loaded by the iOS graph only: Android's assistant functions compose the same cores in their own
 * module, beside the AppFunctions service that uses them.
 */
internal val assistantIntentsModule =
    module {
        single { AssistantReadiness(auth = get(), session = get(), books = get()) }
        single { AssistantSignIn(get<AssistantReadiness>()::signedIn) }
        single { AssistantQueries(search = get(), books = get(), home = get(), stats = get(), signIn = get()) }
        single { AssistantShelving(shelves = get(), books = get(), signIn = get()) }
        single<AssistantPlayer> { SessionAssistantPlayer(session = get(), readiness = get()) }
        single { AssistantPlayerCommands(player = get()) }
        single {
            AssistantIntents(
                queries = get(),
                shelving = get(),
                commands = get(),
                books = get(),
                playerState = get<PlayerSession>().state,
            )
        }
    }
