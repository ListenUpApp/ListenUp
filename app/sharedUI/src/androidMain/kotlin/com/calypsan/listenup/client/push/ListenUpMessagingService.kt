package com.calypsan.listenup.client.push

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.push.PUSH_RECIPIENT_KEY
import com.calypsan.listenup.api.push.PushPayload
import com.calypsan.listenup.client.data.push.PushRegistrar
import com.calypsan.listenup.client.di.openProfileGraph
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Receives FCM registrations and incoming data messages for push notifications.
 *
 * [onRegistered] delivers the Firebase installation ID the server targets. One a caller is waiting
 * for (an explicit `register()` from [FcmTokenProvider]) goes to that caller through
 * [FcmRegistrationHandoff]; any other — first install, or the installation ID changing — is a
 * rotation and is registered here.
 *
 * [onMessageReceived] and [onRegistered] both bridge into suspend functions with [runBlocking].
 * This is acceptable here — unlike the ban on `runBlocking` in the rest of the production
 * codebase — because both callbacks already run on FCM's own background executor (never the
 * main thread) and are budgeted by the platform for roughly 10 seconds of synchronous work; there
 * is no UI thread to block and no caller expecting a faster return. This is the same "bridge a
 * synchronous platform callback into a suspend call" idiom as
 * [com.calypsan.listenup.client.playback.AudioTokenAuthenticator].
 *
 * On a device people share, a message shows only to the person it is for: see [isForSomeoneElse]. With nobody's profile
 * open a new installation ID waits for the next sign-in, which registers it.
 */
class ListenUpMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        // Decode BEFORE deciding: whether to render depends on what arrived, and a test
        // notification is exempt from foreground suppression (see PushForegroundPolicy).
        val payload = decodePushPayload(message.data) // null → generic notification, never a crash

        val foreground =
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        if (!PushForegroundPolicy.shouldRender(payload, appInForeground = foreground)) return

        val profile = openProfileGraph()
        runBlocking {
            val listener = profile?.run { get<AuthSession>().getUserId() }
            if (isForSomeoneElse(recipientOf(message.data), listener)) return@runBlocking
            if (profile == null) {
                genericNotifications().render(payload = null)
            } else {
                profile.get<PushNotificationRenderer>().render(payload)
            }
        }
    }

    override fun onRegistered(installationId: String) {
        val profile = openProfileGraph() ?: return
        if (profile.get<FcmRegistrationHandoff>().offer(installationId)) return
        runBlocking { profile.get<PushRegistrar>().onTokenRotated(installationId) }
    }

    private fun genericNotifications() =
        PushNotificationRenderer(
            context = this,
            bookTitleLookup = { null },
            inviterNameLookup = { null },
            pendingUserNameLookup = { null },
        )
}

/**
 * Decodes the FCM data payload into a typed [PushPayload], or `null` when the `payload` key is
 * absent, its discriminator is unknown (a future push kind an older client doesn't recognize
 * yet), or the JSON is malformed — the caller falls back to a generic notification, never a crash.
 */
internal fun decodePushPayload(data: Map<String, String>): PushPayload? =
    data["payload"]?.let { raw ->
        runCatching { contractJson.decodeFromString(PushPayload.serializer(), raw) }.getOrNull()
    }

/** Whom the server addressed this push to: null from an older server, and to someone with no account yet. */
internal fun recipientOf(data: Map<String, String>): String? =
    data["payload"]?.let { raw ->
        runCatching {
            contractJson
                .parseToJsonElement(raw)
                .jsonObject[PUSH_RECIPIENT_KEY]
                ?.jsonPrimitive
                ?.contentOrNull
        }.getOrNull()
    }

/**
 * Whether a push addressed to [recipient] is kept from the [listener] whose profile is open, or from whoever holds the
 * phone while none is. They see it in the app's own list when they next open their profile.
 */
internal fun isForSomeoneElse(
    recipient: String?,
    listener: String?,
): Boolean = recipient != null && recipient != listener
