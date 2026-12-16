package com.calypsan.listenup.client.push

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.push.PushPayload
import com.calypsan.listenup.client.notifications.NotificationChannels
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Tests for [PushNotificationRenderer]'s decode → enrich → notify pipeline and for the
 * [NotificationChannels.SOCIAL] channel it posts to.
 *
 * [android.app.NotificationManager] and [android.content.Intent] resolution require a real
 * Android resource/service environment, so this uses [RobolectricTestRunner] + JUnit4
 * (consistent with [com.calypsan.listenup.client.playback.AudiobookNotificationProviderTest] and
 * [com.calypsan.listenup.client.presentation.error.AppErrorLocalizationTest]); the
 * `junit-vintage-engine` on the classpath keeps these discoverable alongside Kotest specs.
 *
 * Posted notifications are inspected via Robolectric's `ShadowNotificationManager` rather than by
 * recomputing the renderer's private notification-id scheme.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushNotificationRendererTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val notificationManager = context.getSystemService(NotificationManager::class.java)

    private fun renderer(
        bookTitleLookup: suspend (String) -> String? = { null },
        inviterNameLookup: suspend (String) -> String? = { null },
        pendingUserNameLookup: suspend (String) -> String? = { null },
    ) = PushNotificationRenderer(context, bookTitleLookup, inviterNameLookup, pendingUserNameLookup)

    private fun onlyPosted(): Notification = Shadows.shadowOf(notificationManager).allNotifications.single()

    @Test
    fun `social channel is registered`() {
        NotificationChannels.registerAll(context)

        val channel = notificationManager.getNotificationChannel(NotificationChannels.SOCIAL)

        channel shouldNotBe null
        channel.importance shouldBe NotificationManager.IMPORTANCE_HIGH
    }

    @Test
    fun `approved registration decision renders the sign-in copy`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.RegistrationDecision(userId = "u1", approved = true))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "You're in!"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe
                "Your registration was approved — sign in to start listening."
            posted.channelId shouldBe NotificationChannels.SOCIAL
        }

    @Test
    fun `denied registration decision renders the declined copy`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.RegistrationDecision(userId = "u1", approved = false))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Registration update"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe "Your registration was declined."
            posted.channelId shouldBe NotificationChannels.SOCIAL
        }

    @Test
    fun `hardcover reconnect renders the reason's copy on the social channel`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.HardcoverReconnect(HardcoverBrokenReason.MISSING_SCOPE))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Hardcover stopped syncing"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe
                "ListenUp needs another permission on Hardcover. Reconnect to grant it."
            posted.channelId shouldBe NotificationChannels.SOCIAL
        }

    @Test
    fun `an unreadable api token renders the enter-it-again copy`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.HardcoverApiTokenUnusable(unreadable = true))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Hardcover metadata lookups stopped"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe
                "This server can't read its saved Hardcover API token any more. " +
                "Enter it again to keep metadata lookups working."
            posted.channelId shouldBe NotificationChannels.SOCIAL
        }

    @Test
    fun `a rejected api token renders the replace-it copy`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.HardcoverApiTokenUnusable(unreadable = false))

            onlyPosted().extras.getString(Notification.EXTRA_TEXT) shouldBe
                "Hardcover rejected the API token. Replace it to keep metadata lookups working."
        }

    @Test
    fun `a repeated hardcover reconnect replaces the earlier notification`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.HardcoverReconnect(HardcoverBrokenReason.REVOKED))
            renderer().render(PushPayload.HardcoverReconnect(HardcoverBrokenReason.CANNOT_DECRYPT))

            Shadows.shadowOf(notificationManager).allNotifications.size shouldBe 1
        }

    @Test
    fun `test payload renders title+body on social channel`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.TestNotification(sentAtMs = 0L))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Test notification"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe "Push notifications are working."
            posted.channelId shouldBe NotificationChannels.SOCIAL
        }

    // The admin-facing half of the registration loop (#1068). The name is resolved from the
    // recipient's own synced roster, never from the payload — see PushPayload's IDs-only rule.
    @Test
    fun `registration request names the waiting person from the local roster`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer(
                pendingUserNameLookup = { id -> "Alice".takeIf { id == "pending-1" } },
            ).render(PushPayload.RegistrationApproval(userId = "pending-1"))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Someone wants to join"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe
                "Alice is waiting for you to approve access."
            posted.channelId shouldBe NotificationChannels.SOCIAL
        }

    // Degrade, never drop. An admin whose roster has not synced yet still gets told that somebody
    // is waiting — losing the notification would put the loop back exactly where it was.
    @Test
    fun `registration request still notifies when the roster cannot name them`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer(pendingUserNameLookup = { null })
                .render(PushPayload.RegistrationApproval(userId = "pending-1"))

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Someone wants to join"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe
                "A new request is waiting for your approval."
        }

    // `setAuthenticationRequired` is honoured only from API 31 (androidx `NotificationCompatBuilder`
    // drops it below), so on Android 11 Approve/Deny would fire from the lock screen. There the
    // buttons are left off and the tap — which needs an unlock to open the app — is the only path.
    @Test
    @Config(sdk = [30])
    fun `on Android 11 a registration request has no lock-screen decision buttons`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.RegistrationApproval(userId = "pending-1"))

            val posted = onlyPosted()
            posted.actions
                .orEmpty()
                .toList()
                .shouldBeEmpty()
            posted.contentIntent shouldNotBe null
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Someone wants to join"
        }

    @Test
    @Config(sdk = [34])
    fun `from Android 12 the decision buttons demand an unlock`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.RegistrationApproval(userId = "pending-1"))

            val actions = onlyPosted().actions.orEmpty().toList()
            actions.map { it.title.toString() } shouldBe ["Approve", "Deny"]
            actions.all { it.isAuthenticationRequired } shouldBe true
        }

    // A lookup that throws is a failed local read, not a reason to stay silent.
    @Test
    fun `registration request survives a lookup that throws`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer(pendingUserNameLookup = { error("roster unavailable") })
                .render(PushPayload.RegistrationApproval(userId = "pending-1"))

            onlyPosted().extras.getString(Notification.EXTRA_TEXT) shouldBe
                "A new request is waiting for your approval."
        }

    // Degrading on a failed lookup must not swallow cancellation: a cancelled render stops, it does
    // not post a notification the caller has already given up on.
    @Test
    fun `a cancelled lookup cancels the render instead of posting`() =
        runTest {
            NotificationChannels.registerAll(context)

            shouldThrow<CancellationException> {
                renderer(pendingUserNameLookup = { throw CancellationException("render cancelled") })
                    .render(PushPayload.RegistrationApproval(userId = "pending-1"))
            }

            Shadows.shadowOf(notificationManager).allNotifications.shouldBeEmpty()
        }

    @Test
    fun `campfire invite enriches inviter name from lookup`() =
        runTest {
            NotificationChannels.registerAll(context)
            val payload = PushPayload.CampfireInvite(campfireId = "camp1", bookId = "book1", inviterUserId = "user1")

            renderer(
                bookTitleLookup = { id -> "The Way of Kings".takeIf { id == "book1" } },
                inviterNameLookup = { id -> "Alice".takeIf { id == "user1" } },
            ).render(payload)

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "Alice invited you to listen together"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe "The Way of Kings"
        }

    @Test
    fun `campfire invite falls back to unknown-inviter title when lookups fail`() =
        runTest {
            NotificationChannels.registerAll(context)
            val payload = PushPayload.CampfireInvite(campfireId = "camp2", bookId = "book2", inviterUserId = "user2")

            renderer(
                bookTitleLookup = { error("book lookup failed") },
                inviterNameLookup = { error("inviter lookup failed") },
            ).render(payload)

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "You have an invite to listen together"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe ""
        }

    @Test
    fun `null payload renders the generic notification`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(null)

            val posted = onlyPosted()
            posted.extras.getString(Notification.EXTRA_TITLE) shouldBe "ListenUp"
            posted.extras.getString(Notification.EXTRA_TEXT) shouldBe "Something happened on your server."
        }

    @Test
    fun `notification carries a content intent`() =
        runTest {
            NotificationChannels.registerAll(context)

            renderer().render(PushPayload.TestNotification(sentAtMs = 0L))

            onlyPosted().contentIntent shouldNotBe null
        }
}
