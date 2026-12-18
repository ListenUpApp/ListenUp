package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantPlayer
import com.calypsan.listenup.client.assistant.AssistantPlayerConnection
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.assistant.SessionAssistantPlayer
import org.koin.dsl.module

/** What [ListenUpAppFunctionEntryPoint] injects: the work behind each assistant function, kept out of the service. */
internal val assistantFunctionsModule =
    module {
        single { AssistantReadiness(auth = get(), session = get(), books = get()) }
        single { AssistantPlayerConnection(controller = get(), session = get()) }
        single<AssistantSignIn> { AssistantSignIn(get<AssistantReadiness>()::signedIn) }
        single {
            AssistantLibrary(
                search = get(),
                books = get(),
                positions = get(),
                downloads = get(),
                home = get(),
                stats = get(),
                signIn = get(),
            )
        }
        single { AssistantShelves(shelves = get(), books = get(), signIn = get()) }
        single<AssistantPlayer> { SessionAssistantPlayer(session = get(), readiness = get()) }
        single { AssistantPlayerControls(player = get()) }
        single<AssistantStarter> { SessionAssistantStarter(connection = get(), starter = get(), library = get()) }
        single { AssistantPlayback(signIn = get(), starter = get()) }
    }
