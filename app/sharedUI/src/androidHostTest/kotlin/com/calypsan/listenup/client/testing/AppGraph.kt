package com.calypsan.listenup.client.testing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.calypsan.listenup.client.androidAppModules
import com.calypsan.listenup.client.data.profile.AndroidProfileScreens
import com.calypsan.listenup.client.data.profile.AndroidProfiles
import com.calypsan.listenup.core.SecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** The graph the Android app starts, eager singletons and all, with [replacements] in place of its own definitions. */
internal class AppGraph(
    private val replacements: Module = module {},
) {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var koin: Koin
        private set

    fun start() {
        stopKoin()
        HostSqlite.offer()
        // Like the app: singletons made at start reach WorkManager.
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        AndroidProfiles(
            context = context,
            startGraph = { sharedModules ->
                koin =
                    startKoin {
                        androidContext(context)
                        modules(
                            androidAppModules(sharedModules) + module { single<SecureStorage> { NothingStored } } +
                                replacements,
                        )
                    }.koin
            },
            library = NoScreens,
            scope = processScope,
            alwaysAsks = false,
        ).start()
    }

    fun stop() {
        HostSqlite.withdraw()
        processScope.cancel()
        // A graph that never started has already failed the test, for a reason this must not hide.
        if (!::koin.isInitialized) return stopKoin()
        // Koin does not cancel the scopes it hands out; these run for the app's life.
        koin.get<CoroutineScope>().cancel()
        koin.get<CoroutineScope>(named("playerScope")).cancel()
        koin.get<CoroutineScope>(named("appScope")).cancel()
        stopKoin()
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
