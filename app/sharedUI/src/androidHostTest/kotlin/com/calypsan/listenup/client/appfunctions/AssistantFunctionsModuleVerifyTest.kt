package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerSession
import io.kotest.core.spec.style.FunSpec
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Static dependency check for [assistantFunctionsModule], what [ListenUpAppFunctionEntryPoint] injects. A missing
 * binding there would surface only when an assistant first called a function, as a failure it can't explain.
 */
@OptIn(KoinExperimentalAPI::class) // Module.verify
class AssistantFunctionsModuleVerifyTest :
    FunSpec({
        test("assistantFunctionsModule resolves every binding's dependencies") {
            assistantFunctionsModule.verify(
                extraTypes =
                    [
                        // sharedLogic's repositories, bound by the shared modules at runtime.
                        SearchRepository::class,
                        BookRepository::class,
                        PlaybackPositionRepository::class,
                        DownloadRepository::class,
                        HomeRepository::class,
                        StatsRepository::class,
                        ShelfRepository::class,
                        AuthSession::class,
                        SignInDecision::class,
                        // sharedLogic's playerModule binds the one session and its starter; the platform module binds
                        // the controller.
                        PlayerSession::class,
                        PlaybackStarter::class,
                        PlaybackController::class,
                    ],
            )
        }
    })
