package com.calypsan.listenup.client.widget

import com.calypsan.listenup.client.di.activatePlaybackController
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.localization.SystemStringsHolder
import com.calypsan.listenup.client.playback.PlaybackRefusalNotifier
import com.calypsan.listenup.client.presentation.nowlistening.ObserveNowListening
import com.calypsan.listenup.core.IODispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/** The home-screen widget: what it shows, where it is drawn, and what its buttons do. */
val widgetModule =
    module {
        single { AndroidWidgetHost(androidContext()) }
        single { WakeClock() }

        single {
            val preferences = get<LocalPreferences>()
            WidgetFeed(
                nowListening = get<ObserveNowListening>()(),
                // Read first: a process the widget started has no screen that would.
                usesWallpaperColors =
                    flow {
                        preferences.initializeLocalPreferences()
                        emitAll(preferences.dynamicColorsEnabled)
                    },
                covers = WidgetCovers(locator = get(), fetcher = get(), dispatcher = IODispatcher),
                host = get<AndroidWidgetHost>(),
                loadStrings = ::loadWidgetStrings,
            )
        }

        single {
            val strings = get<SystemStringsHolder>()
            val refusals = PlaybackRefusalNotifier(androidContext(), strings)
            WidgetCommands(
                player = SessionWidgetPlayer(session = get(), starter = get()),
                nowListening = get<ObserveNowListening>()(),
                // Media3 builds and calls its controller on the main thread.
                connectPlayer = { withContext(Dispatchers.Main.immediate) { getKoin().activatePlaybackController() } },
                onRefused = { error ->
                    // The playback service refreshes these, and a refused start may never have reached it.
                    strings.refresh()
                    refusals.notifyRefused(error)
                },
                redraw = get<WidgetFeed>()::drawNow,
            )
        }
    }
