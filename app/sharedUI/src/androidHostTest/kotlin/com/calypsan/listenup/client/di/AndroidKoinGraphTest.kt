package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlaybackManager
import com.calypsan.listenup.client.playback.PlaybackPreparer
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.presentation.history.ListeningHistoryViewModel
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.client.testing.AppGraph
import io.kotest.matchers.collections.shouldBeEmpty
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.parameter.parametersOf
import org.robolectric.RobolectricTestRunner

/**
 * The player resolves from the graph the Android app actually starts, eager singletons and all.
 *
 * The module `verify()` specs check each module against a list of types the others are said to supply, and see no
 * internal constructor. So a definition that no module supplies passes them, and stops the app at launch.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidKoinGraphTest {
    private val graph = AppGraph()

    @Before
    fun startTheAppsGraph() {
        graph.start()
    }

    @After
    fun stopTheAppsGraph() {
        graph.stop()
    }

    @Test
    fun `everything that plays a book resolves`() {
        val koin = graph.koin
        val unresolved =
            [
                "PlayerSession" to { koin.get<PlayerSession>() },
                "PlaybackPreparer" to { koin.get<PlaybackPreparer>() },
                "PlaybackManager" to { koin.get<PlaybackManager>() },
                "PlaybackController" to { koin.get<PlaybackController>() },
                "PlayerViewModel" to { koin.get<PlayerViewModel>() },
                // Plays from a place in the history, through the jump that can be undone.
                "ListeningHistoryViewModel" to { koin.get<ListeningHistoryViewModel> { parametersOf(null, null) } },
            ].mapNotNull { [name, resolve] ->
                runCatching { resolve() }
                    .exceptionOrNull()
                    // Koin wraps the missing definition; the innermost cause names it.
                    ?.let { failure -> "$name: ${generateSequence(failure) { it.cause }.last()}" }
            }

        unresolved.shouldBeEmpty()
    }
}
