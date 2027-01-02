package com.calypsan.listenup.client.playback

import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.service.media.MediaBrowserService
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import dev.mokkery.answering.calls
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The end of a car's visit, which only the media-browser binding reports. The service itself is never created. */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceCarTest {
    private var reads = 0

    @Before
    fun startGraph() {
        val auth =
            mock<AuthSession>().also { auth ->
                every { auth.authState } calls { MutableStateFlow(AuthState.Initializing) }
                everySuspend { auth.initializeAuthState() } calls { reads++ }
            }
        val _ =
            startKoin {
                modules(
                    module {
                        single<AuthSession> { auth }
                        single { unfollowedRecentBooks }
                        single { SignInDecision(auth, CoroutineScope(Dispatchers.Main)) }
                    },
                )
            }
    }

    @After
    fun stopGraph() {
        stopKoin()
    }

    @Test
    fun `the sign-in is tried until the car unbinds, and not until the app's own controller does`() {
        val service = Robolectric.buildService(PlaybackService::class.java).get()
        CoroutineScope(Dispatchers.Main).launch { val _ = service.carSignIn.await() }

        readsIn(minutes = 1) shouldBeGreaterThan 1
        service.onUnbind(Intent("androidx.media3.session.MediaLibraryService")) shouldBe true
        readsIn(minutes = 1) shouldBeGreaterThan 1

        service.onUnbind(Intent(MediaBrowserService.SERVICE_INTERFACE)) shouldBe true
        readsIn(minutes = 60) shouldBe 0
    }

    @Test
    fun `the phone's zero volume is no silence from the car's arrival until it unbinds`() {
        val service = Robolectric.buildService(PlaybackService::class.java).get()
        service.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        service.isPhoneSilent() shouldBe true

        service.carSignIn.arrive()
        service.isPhoneSilent() shouldBe false
        service.onUnbind(Intent("androidx.media3.session.MediaLibraryService")) shouldBe true
        service.isPhoneSilent() shouldBe false

        service.onUnbind(Intent(MediaBrowserService.SERVICE_INTERFACE)) shouldBe true
        service.isPhoneSilent() shouldBe true
    }

    private fun readsIn(minutes: Long): Int {
        val before = reads
        shadowOf(Looper.getMainLooper()).idleFor(minutes, TimeUnit.MINUTES)
        return reads - before
    }
}
