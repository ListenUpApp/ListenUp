package com.calypsan.listenup.client.features.nowplaying

import android.content.Context
import android.os.Looper
import androidx.media3.cast.Cast
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.features.nowplaying.components.castRouteButton
import com.calypsan.listenup.client.playback.cast.listenUpCastParams
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Play services on a television, and some phones, are new enough for Cast but lack the module it loads. */
@RunWith(RobolectricTestRunner::class)
class CastRouteButtonTest {
    @Test
    fun `the button does nothing where Cast could not load`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cast = Cast.getSingletonInstance(context)
        cast.initialize(listenUpCastParams())
        val deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MS
        while (cast.castContextLoadFailure == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(POLL_MS)
        }
        cast.castContextLoadFailure.shouldNotBeNull()

        castRouteButton(context).routeSelector.isEmpty shouldBe true
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 10_000L
        const val POLL_MS = 20L
    }
}
