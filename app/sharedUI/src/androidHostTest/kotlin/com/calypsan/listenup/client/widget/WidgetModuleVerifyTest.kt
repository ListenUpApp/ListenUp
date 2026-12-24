package com.calypsan.listenup.client.widget

import android.content.Context
import com.calypsan.listenup.client.automotive.CoverFetcher
import com.calypsan.listenup.client.automotive.CoverFileLocator
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.playback.PlaybackRefusalNotifier
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.presentation.nowlistening.ObserveNowListening
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/** A missing binding here would surface only when the widget was first placed or tapped, in a process with no screen. */
@OptIn(KoinExperimentalAPI::class) // Module.verify
class WidgetModuleVerifyTest :
    FunSpec({
        test("widgetModule resolves every binding's dependencies") {
            widgetModule.verify(
                extraTypes =
                    [
                        Context::class,
                        CoroutineScope::class,
                        // sharedLogic's modules and playbackModule bind these at runtime.
                        ObserveNowListening::class,
                        PlayerSession::class,
                        PlaybackStarter::class,
                        LocalPreferences::class,
                        PlaybackRefusalNotifier::class,
                        CoverFileLocator::class,
                        CoverFetcher::class,
                        // Made at the binding from those, not bound on their own.
                        Flow::class,
                        CoverSource::class,
                        WidgetHost::class,
                        WidgetPlayer::class,
                        Function0::class,
                        Function1::class,
                        Function2::class,
                    ],
            )
        }
    })
