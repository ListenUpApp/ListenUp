package com.calypsan.listenup.client.data.repository

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.di.platformStorageModule
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Android caps the network callbacks an app may hold, so each closed profile has to give its own back. */
@RunWith(RobolectricTestRunner::class)
class AndroidNetworkMonitorCloseTest {
    @Test
    fun `closing a profile's graph stops its network watch`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val graph = koinApplication { modules(module { single<Context> { context } }, platformStorageModule) }
        val _ = graph.koin.get<NetworkMonitor>()
        shadowOf(connectivity).networkCallbacks.shouldHaveSize(1)

        graph.close()

        shadowOf(connectivity).networkCallbacks.shouldBeEmpty()
    }
}
