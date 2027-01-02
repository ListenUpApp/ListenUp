package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.assistant.AssistantIntents
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.playback.PlayerSession
import org.koin.dsl.module

/**
 * The assistant's requests as iOS's App Intents make them ([AssistantIntents]), over the cores every platform's
 * assistant shares ([assistantCoreModule]). Loaded by the iOS graph only: Android's assistant functions load the same
 * cores beside the AppFunctions service that uses them.
 */
internal val assistantIntentsModule =
    module {
        includes(assistantCoreModule)
        // iOS's intents are always available (Siri resolves them on device), so the sign-in is the readiness's alone.
        single<AssistantSignIn> { get<AssistantReadiness>() }
        single {
            AssistantIntents(
                queries = get(),
                shelving = get(),
                commands = get(),
                starter = get(),
                signIn = get(),
                books = get(),
                names = get(),
                inbox = get(),
                playerState = get<PlayerSession>().state,
            )
        }
    }
