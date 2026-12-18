package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantPlayerConnection
import com.calypsan.listenup.client.di.androidAssistantCoreModule
import org.koin.dsl.module

/**
 * What [ListenUpAppFunctionEntryPoint] injects: the work behind each assistant function, kept out of the service, over
 * the cores every platform's assistant shares (`androidAssistantCoreModule()`).
 */
internal val assistantFunctionsModule =
    module {
        includes(androidAssistantCoreModule())
        single { AssistantPlayerConnection(controller = get(), session = get()) }
        single {
            AssistantLibrary(queries = get(), books = get(), positions = get(), downloads = get())
        }
        single { AssistantShelves(shelving = get()) }
        single { AssistantPlayerControls(commands = get()) }
        single<AssistantStarter> { SessionAssistantStarter(connection = get(), starter = get(), library = get()) }
        single { AssistantPlayback(signIn = get(), starter = get()) }
    }
