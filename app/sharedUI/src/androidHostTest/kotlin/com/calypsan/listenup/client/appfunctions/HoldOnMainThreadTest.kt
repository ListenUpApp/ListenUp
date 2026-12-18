package com.calypsan.listenup.client.appfunctions

import android.os.Looper
import com.calypsan.listenup.client.assistant.PlayerHold
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The player hold an assistant's call takes on the main thread: let go there, and never lost to a cancelled call. */
@RunWith(RobolectricTestRunner::class)
class HoldOnMainThreadTest {
    private var releases = 0
    private val taken = PlayerHold { releases++ }

    @Test
    fun `the hold handed back is let go on the main thread, once released`() =
        runTest {
            val hold = holdOnMainThread { taken }
            releases shouldBe 0

            hold.release()
            shadowOf(Looper.getMainLooper()).idle()

            releases shouldBe 1
        }

    @Test
    fun `a call cancelled after the hold is taken but before it is handed back lets go of it`() =
        runTest {
            lateinit var call: Job
            call =
                launch {
                    val _ =
                        holdOnMainThread {
                            // The assistant gives up in the instant between the hold being taken and handed back.
                            call.cancel()
                            taken
                        }
                }
            runCurrent()
            shadowOf(Looper.getMainLooper()).idle()

            call.isCancelled shouldBe true
            releases shouldBe 1
        }
}
