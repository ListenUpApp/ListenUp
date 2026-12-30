package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.assistant.AssistantPlayer
import com.calypsan.listenup.client.assistant.AssistantPlayerCommands
import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantShelving
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.assistant.PlayedName
import com.calypsan.listenup.client.assistant.SessionAssistantPlayer
import org.koin.dsl.module

/**
 * The cores every platform's assistant shares: its readiness, its library reads, its shelf writes and its player
 * commands, one of each per process. iOS's App Intents load it through [assistantIntentsModule], and Android's
 * assistant functions through `androidAssistantCoreModule()`, so both act on the same instances of the same rules.
 * Which [AssistantSignIn] the cores ask is each platform's to bind: iOS's is the readiness itself, while Android's
 * also requires the listener to have let assistants in.
 */
internal val assistantCoreModule =
    module {
        single { PlayedName(session = get(), positions = get(), partsOnRecord = get(), books = get()) }
        single { AssistantReadiness(signIn = get(), session = get(), books = get(), names = get()) }
        single { AssistantQueries(search = get(), books = get(), home = get(), stats = get(), signIn = get()) }
        single { AssistantShelving(shelves = get(), books = get(), signIn = get()) }
        single<AssistantPlayer> { SessionAssistantPlayer(session = get(), readiness = get()) }
        single { AssistantPlayerCommands(player = get()) }
    }
