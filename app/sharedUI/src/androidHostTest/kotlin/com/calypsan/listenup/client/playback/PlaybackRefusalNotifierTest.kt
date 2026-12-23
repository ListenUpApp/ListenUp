package com.calypsan.listenup.client.playback

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.notifications.NotificationChannels
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The notice that a book did not start, whoever asked for it: its words, and that a book that plays takes it back. */
@RunWith(RobolectricTestRunner::class)
class PlaybackRefusalNotifierTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)

    @Before
    fun setUp() {
        NotificationChannels.registerAll(context)
        // The notice opens the app, so without a launcher activity there is none.
        val launcher = ComponentName(context, "com.calypsan.listenup.test.Launcher")
        val opensTheApp = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val packages = shadowOf(context.packageManager)
        packages.addActivityIfNotPresent(launcher)
        packages.addIntentFilterForActivity(launcher, opensTheApp)
    }

    @Test
    fun `it says why in the listener's language, not in the error's own English`() =
        runTest {
            val notifier = PlaybackRefusalNotifier(context) { inDutch }

            notifier.notifyRefused(PlaybackError.CouldNotStart())

            posted()?.said() shouldBe inDutch
        }

    @Test
    fun `its words come from the app's own catalog`() =
        runTest {
            PlaybackRefusalNotifier(context).notifyRefused(PlaybackError.OfflineNotDownloaded())

            posted()?.said() shouldBe
                RefusalWords(title = "Couldn't start playback", text = "You're offline, and this book isn't downloaded.")
        }

    @Test
    fun `its words are not read on the thread that asks, which may be the main one`() =
        runTest {
            var readOn: Thread? = null
            val notifier =
                PlaybackRefusalNotifier(context) {
                    readOn = Thread.currentThread()
                    inDutch
                }

            notifier.notifyRefused(PlaybackError.CouldNotStart())

            readOn shouldNotBe null
            readOn shouldNotBe Thread.currentThread()
        }

    @Test
    fun `a book that plays while the words are being found leaves no notice behind`() =
        runTest {
            val words = CompletableDeferred<RefusalWords>()
            val notifier = PlaybackRefusalNotifier(context) { words.await() }
            val notice =
                launch(start = CoroutineStart.UNDISPATCHED) { notifier.notifyRefused(PlaybackError.CouldNotStart()) }

            notifier.clearRefusal()
            words.complete(inDutch)
            notice.join()

            posted() shouldBe null
        }

    @Test
    fun `a book that plays takes the notice back, and the next refusal is told again`() =
        runTest {
            val notifier = PlaybackRefusalNotifier(context) { inDutch }
            notifier.notifyRefused(PlaybackError.CouldNotStart())

            notifier.clearRefusal()
            posted() shouldBe null

            notifier.notifyRefused(PlaybackError.CouldNotStart())
            posted()?.said() shouldBe inDutch
        }

    private fun posted(): Notification? = shadowOf(manager).getNotification(REFUSAL_NOTIFICATION_ID)

    private fun Notification.said() =
        RefusalWords(
            title = extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty(),
            text = extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty(),
        )

    private companion object {
        val inDutch = RefusalWords(title = "Afspelen lukt niet", text = "Dit boek kon niet worden gestart.")
    }
}
