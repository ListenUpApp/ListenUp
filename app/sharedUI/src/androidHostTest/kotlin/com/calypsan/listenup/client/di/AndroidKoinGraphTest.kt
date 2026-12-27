package com.calypsan.listenup.client.di

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.calypsan.listenup.client.androidAppModules
import com.calypsan.listenup.client.data.profile.AndroidProfileScreens
import com.calypsan.listenup.client.data.profile.AndroidProfiles
import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlaybackManager
import com.calypsan.listenup.client.playback.PlaybackPreparer
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.presentation.history.ListeningHistoryViewModel
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.core.SecureStorage
import io.kotest.matchers.collections.shouldBeEmpty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner

/**
 * The player resolves from the graph the Android app actually starts, eager singletons and all.
 *
 * The module `verify()` specs check each module against a list of types the others are said to supply, and see no
 * internal constructor. So a definition that no module supplies passes them, and stops the app at launch.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidKoinGraphTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var koin: Koin

    @Before
    fun startTheAppsGraph() {
        stopKoin()
        // Like the app: singletons made at start reach WorkManager.
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        AndroidProfiles(
            context = context,
            startGraph = { sharedModules ->
                koin =
                    startKoin {
                        androidContext(context)
                        modules(androidAppModules(sharedModules) + module { single<SecureStorage> { NothingStored } })
                    }.koin
            },
            library = NoScreens,
            scope = processScope,
            alwaysAsks = false,
        ).start()
    }

    @After
    fun stopTheAppsGraph() {
        processScope.cancel()
        // A graph that never started has already failed the test, for a reason this must not hide.
        if (!::koin.isInitialized) return stopKoin()
        // Koin does not cancel the scopes it hands out; these run for the app's life.
        koin.get<CoroutineScope>().cancel()
        koin.get<CoroutineScope>(named("playerScope")).cancel()
        koin.get<CoroutineScope>(named("appScope")).cancel()
        stopKoin()
    }

    @Test
    fun `everything that plays a book resolves`() {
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

/** A device nobody has signed in on. The real storage needs the Android Keystore, which a host test has none of. */
private object NothingStored : SecureStorage {
    override suspend fun save(
        key: String,
        value: String,
    ) = Unit

    override suspend fun read(key: String): String? = null

    override suspend fun delete(key: String) = Unit

    override suspend fun clear() = Unit
}

private object NoScreens : AndroidProfileScreens {
    override suspend fun leaveLibrary() = Unit

    override fun leaveSignIn() = Unit

    override fun enterLibrary() = Unit
}
