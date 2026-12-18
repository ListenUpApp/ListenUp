package com.calypsan.listenup.client.appfunctions

import org.koin.dsl.module

/** What [ListenUpAppFunctionEntryPoint] injects: the work behind each assistant function, kept out of the service. */
internal val assistantFunctionsModule =
    module {
        single {
            AssistantLibrary(
                search = get(),
                books = get(),
                positions = get(),
                downloads = get(),
                home = get(),
                stats = get(),
            )
        }
        single { AssistantShelves(shelves = get(), books = get(), users = get()) }
        single<AssistantPlayer> { SessionAssistantPlayer(session = get()) }
        single { AssistantPlayerControls(player = get()) }
    }
