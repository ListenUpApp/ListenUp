package com.calypsan.listenup.client.di

import android.content.pm.ProviderInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.automotive.CoverContentProvider
import com.calypsan.listenup.client.automotive.CoverFetcher
import com.calypsan.listenup.client.automotive.CoverFileLocator
import com.calypsan.listenup.client.automotive.CoverUri
import com.calypsan.listenup.client.push.FcmRegistrationHandoff
import com.calypsan.listenup.client.push.ListenUpMessagingService
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileNotFoundException

/**
 * What the system makes once per process answers from the profile that is open now, not from the first it met. Otherwise
 * the car would show one person the covers of another, and a push registration would go to the wrong account.
 */
@RunWith(RobolectricTestRunner::class)
class ProfileHoldersFollowTheGraphTest {
    private val packageName: String get() = RuntimeEnvironment.getApplication().packageName
    private val asked = mutableListOf<String>()

    @Before
    fun setUp() = stopKoin()

    @After
    fun tearDown() = stopKoin()

    @Test
    fun `the cover provider asks the open profile`() {
        val provider = provider()

        open("anna")
        shouldThrow<FileNotFoundException> { provider.openFile(cover, "r") }
        stopKoin()
        open("ben")
        shouldThrow<FileNotFoundException> { provider.openFile(cover, "r") }

        asked shouldContainExactly ["anna", "ben"]
    }

    @Test
    fun `the messaging service hands a registration to the open profile`() {
        val service = Robolectric.buildService(ListenUpMessagingService::class.java).get()

        open("anna")
        registeredThrough(service) shouldBe "id-1"
        stopKoin()
        open("ben")
        registeredThrough(service) shouldBe "id-1"
    }

    @Test
    fun `with no profile open, or one closing, there is no cover and a registration is left for the next sign-in`() {
        val provider = provider()
        val service = Robolectric.buildService(ListenUpMessagingService::class.java).get()

        shouldThrow<FileNotFoundException> { provider.openFile(cover, "r") }
        service.onRegistered("id-1")

        open("anna").cancel()
        shouldThrow<FileNotFoundException> { provider.openFile(cover, "r") }
        service.onRegistered("id-1")

        asked shouldContainExactly []
    }

    private val cover get() = CoverUri.forBook(packageName, "bk-1")

    /** What a caller waiting in the open profile's own handoff receives when [service] hears from FCM. */
    private fun registeredThrough(service: ListenUpMessagingService): String? =
        runBlocking {
            checkNotNull(openProfileGraph())
                .get<FcmRegistrationHandoff>()
                .register { service.onRegistered("id-1") }
        }

    private fun open(name: String): CoroutineScope {
        val scope = CoroutineScope(Job())
        val _ =
            startKoin {
                modules(
                    module {
                        single(named("appScope")) { scope }
                        single { FcmRegistrationHandoff() }
                        single<CoverFileLocator> { CoverFileLocator { File("/nowhere/$name/$it.jpg") } }
                        single<CoverFetcher> {
                            CoverFetcher {
                                asked += name
                                AppResult.Success(false)
                            }
                        }
                    },
                )
            }
        return scope
    }

    private fun provider(): CoverContentProvider {
        val info = ProviderInfo()
        info.authority = CoverUri.authority(packageName)
        return Robolectric.buildContentProvider(CoverContentProvider::class.java).create(info).get()
    }
}
