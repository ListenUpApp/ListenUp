package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.profile.ProfileAccount
import com.calypsan.listenup.client.data.profile.ProfileGraphs
import com.calypsan.listenup.client.data.profile.ProfileHome
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatformTools

private val logger = KotlinLogging.logger {}

/** The app's Koin as [ProfileGraphs]. [start] is the platform's own `startKoin` for a profile. */
internal class KoinProfileGraphs(
    private val start: (ProfileHome) -> Unit,
) : ProfileGraphs {
    override suspend fun open(home: ProfileHome): ProfileAccount {
        start(home)
        // Room opens the file on first use; use it now, while going back is still possible.
        val _ =
            KoinPlatformTools
                .defaultContext()
                .get()
                .get<ListenUpDatabase>()
                .userDao()
                .getCurrentUser()
        return account()
    }

    override fun account(): ProfileAccount = KoinProfileAccount(KoinPlatformTools.defaultContext().get())

    @Suppress("SuspendFunSwallowedCancellation") // ensureActive passes on this switch's own
    override suspend fun close() {
        val koin = KoinPlatformTools.defaultContext().getOrNull() ?: return
        try {
            closeProfileGraph(koin)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            // Only a graph that couldn't be made gets here: each step of closing one deals with its own failure.
            logger.warn(e) { "A profile's graph did not close cleanly" }
        } finally {
            stopKoin()
        }
    }
}
