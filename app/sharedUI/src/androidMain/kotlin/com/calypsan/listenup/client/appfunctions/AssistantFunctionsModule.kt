package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantPlayerConnection
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.assistant.PlayedName
import com.calypsan.listenup.client.di.androidAssistantCoreModule
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * What [ListenUpAppFunctionEntryPoint] injects: the work behind each assistant function, kept out of the service, over
 * the cores every platform's assistant shares (`androidAssistantCoreModule()`). Every one of them asks the same
 * sign-in, [AssistantAccessGate], so no function answers while the listener signed in hasn't let assistants in.
 */
internal val assistantFunctionsModule =
    module {
        includes(androidAssistantCoreModule())
        single<AssistantSignIn> {
            AssistantAccessGate(
                signIn = get<AssistantReadiness>(),
                access = get(),
                functions = assistantFunctionSwitchOrNull(androidContext()),
            )
        }
        single { AssistantPlayerConnection(controller = get(), session = get()) }
        single {
            AssistantLibrary(queries = get(), books = get(), positions = get(), downloads = get())
        }
        single { AssistantShelves(shelving = get()) }
        single { AssistantPlayerControls(commands = get(), signIn = get()) }
        single<AssistantStarter> {
            SessionAssistantStarter(connection = get(), starter = get(), nameOf = get<PlayedName>()::of)
        }
        single { AssistantPlayback(signIn = get(), starter = get()) }
    }
