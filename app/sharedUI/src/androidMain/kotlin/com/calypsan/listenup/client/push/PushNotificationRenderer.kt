package com.calypsan.listenup.client.push

import android.app.PendingIntent
import android.content.Context
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.client.composeapp.R
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.calypsan.listenup.api.push.PushPayload
import com.calypsan.listenup.client.MainActivity
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.features.notifications.hardcoverReconnectBodyRes
import com.calypsan.listenup.client.notifications.NotificationChannels
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.notifications_hardcover_reconnect_title
import listenup.composeapp.generated.resources.notifications_hardcover_token_body_rejected
import listenup.composeapp.generated.resources.notifications_hardcover_token_body_unreadable
import listenup.composeapp.generated.resources.notifications_hardcover_token_title
import listenup.composeapp.generated.resources.push_campfire_invite_body
import listenup.composeapp.generated.resources.push_campfire_invite_title
import listenup.composeapp.generated.resources.push_campfire_invite_title_unknown
import listenup.composeapp.generated.resources.push_generic_body
import listenup.composeapp.generated.resources.push_registration_action_approve
import listenup.composeapp.generated.resources.push_registration_action_deny
import listenup.composeapp.generated.resources.push_registration_approved_body
import listenup.composeapp.generated.resources.push_registration_approved_title
import listenup.composeapp.generated.resources.push_registration_denied_body
import listenup.composeapp.generated.resources.push_registration_denied_title
import listenup.composeapp.generated.resources.push_registration_request_body
import listenup.composeapp.generated.resources.push_registration_request_body_unknown
import listenup.composeapp.generated.resources.push_registration_request_title
import listenup.composeapp.generated.resources.push_generic_title
import listenup.composeapp.generated.resources.push_test_body
import listenup.composeapp.generated.resources.push_test_title
import org.jetbrains.compose.resources.getString

/** Title + body of a rendered local notification, pre-enrichment. */
private data class NotificationContent(
    val title: String,
    val body: String,
)

/**
 * Decodes a [PushPayload] into an enriched, localized local notification and posts it on the
 * [NotificationChannels.SOCIAL] channel.
 *
 * Push payloads carry IDs only (never names or titles — see [PushPayload]'s KDoc), so enrichment
 * resolves display data locally: [bookTitleLookup] and [inviterNameLookup] are best-effort suspend
 * lookups wired at the DI site to the client's own repositories (local Room first, the
 * repository's own server fallback second). Every lookup is `suspendRunCatching`-wrapped here — any
 * failure degrades to the generic/unknown-inviter copy rather than losing the notification.
 */
class PushNotificationRenderer(
    private val context: Context,
    private val bookTitleLookup: suspend (String) -> String?,
    private val inviterNameLookup: suspend (String) -> String?,
    private val pendingUserNameLookup: suspend (String) -> String?,
) {
    // Static R reference — see AudiobookNotificationProvider.loadResourceIds. The old name-based
    // lookup is why this shipped showing a system info icon instead of ListenUp's mark.
    private val smallIcon: Int = R.drawable.ic_notification

    /** Decodes, enriches, and posts a local notification for [payload]. `null` renders generic copy. */
    suspend fun render(payload: PushPayload?) {
        val content =
            when (payload) {
                is PushPayload.TestNotification -> {
                    NotificationContent(
                        title = getString(Res.string.push_test_title),
                        body = getString(Res.string.push_test_body),
                    )
                }

                is PushPayload.CampfireInvite -> {
                    val inviter = suspendRunCatching { inviterNameLookup(payload.inviterUserId) }.getOrNull()
                    val book = suspendRunCatching { bookTitleLookup(payload.bookId) }.getOrNull()
                    NotificationContent(
                        title =
                            inviter?.let { getString(Res.string.push_campfire_invite_title, it) }
                                ?: getString(Res.string.push_campfire_invite_title_unknown),
                        body = book?.let { getString(Res.string.push_campfire_invite_body, it) }.orEmpty(),
                    )
                }

                is PushPayload.RegistrationDecision -> {
                    // Static per-outcome copy — no enrichment: the recipient is the pre-auth
                    // registrant themselves; there is nothing local to look up (#1068).
                    if (payload.approved) {
                        NotificationContent(
                            title = getString(Res.string.push_registration_approved_title),
                            body = getString(Res.string.push_registration_approved_body),
                        )
                    } else {
                        NotificationContent(
                            title = getString(Res.string.push_registration_denied_title),
                            body = getString(Res.string.push_registration_denied_body),
                        )
                    }
                }

                is PushPayload.RegistrationApproval -> {
                    // Enriched, unlike RegistrationDecision: the recipient here is an ADMIN, and
                    // an admin's client already mirrors the pending user in its synced roster. The
                    // name is resolved locally precisely so it never has to cross the relay — a
                    // push naming everyone who requests access to a private server would leak
                    // exactly what a self-hosted install exists to keep private.
                    val name = suspendRunCatching { pendingUserNameLookup(payload.userId) }.getOrNull()
                    NotificationContent(
                        title = getString(Res.string.push_registration_request_title),
                        body =
                            name?.let { getString(Res.string.push_registration_request_body, it) }
                                ?: getString(Res.string.push_registration_request_body_unknown),
                    )
                }

                is PushPayload.HardcoverReconnect -> {
                    NotificationContent(
                        title = getString(Res.string.notifications_hardcover_reconnect_title),
                        body = getString(hardcoverReconnectBodyRes(payload.reason)),
                    )
                }

                is PushPayload.HardcoverApiTokenUnusable -> {
                    NotificationContent(
                        title = getString(Res.string.notifications_hardcover_token_title),
                        body =
                            getString(
                                if (payload.unreadable) {
                                    Res.string.notifications_hardcover_token_body_unreadable
                                } else {
                                    Res.string.notifications_hardcover_token_body_rejected
                                },
                            ),
                    )
                }

                null -> {
                    NotificationContent(
                        title = getString(Res.string.push_generic_title),
                        body = getString(Res.string.push_generic_body),
                    )
                }
            }

        val tapIntent =
            PendingIntent.getActivity(
                context,
                payload.hashCode(),
                Intent(context, MainActivity::class.java).apply {
                    // An explicit action, so MainActivity dispatches this through the same
                    // `when (intent.action)` as every shortcut rather than sniffing extras.
                    action = ShortcutActions.PUSH_TAP
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    // The whole payload in its STABLE wire encoding, not per-type extras:
                    // MainActivity decodes it and routes through the same target mapping as the
                    // in-app notification list, so the shade and the app cannot disagree about
                    // where a tap lands — and R8 renames cannot break it in a release build.
                    if (payload != null) {
                        putExtra(
                            ShortcutActions.EXTRA_PUSH_PAYLOAD,
                            contractJson.encodeToString(PushPayload.serializer(), payload),
                        )
                    }
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        val notification =
            NotificationCompat
                .Builder(context, NotificationChannels.SOCIAL)
                .setSmallIcon(smallIcon)
                .setContentTitle(content.title)
                .setContentText(content.body)
                .setAutoCancel(true)
                .setContentIntent(tapIntent)
                .apply { actionsFor(payload).forEach(::addAction) }
                .build()

        // POST_NOTIFICATIONS may still be denied, and notify() is then a silent no-op. That is
        // survivable rather than acceptable: the same event is reachable from the synced admin
        // roster and the pending-approval status stream, so nothing is lost — only slower to
        // notice. What is NOT survivable is claiming otherwise, which is why PendingApprovalScreen
        // now gates its "we'll notify you" line on the real permission state.
        NotificationManagerCompat.from(context).notify(notificationId(payload), notification)
    }

    /**
     * THE per-type action seam. Registration approvals carry Approve/Deny; everything else is
     * tap-only. The Campfire arc adds its "Join" deep-link here rather than at a call site — an
     * `if` while exactly one type has actions, a `when` the moment a second does.
     *
     * Approve/Deny exist only from API 31, where the OS honours [decisionAction]'s unlock
     * requirement. Below it the notification is tap-only: the tap opens the app, which needs an
     * unlock, so an Android 11 admin decides in the app rather than from the lock screen.
     */
    private suspend fun actionsFor(payload: PushPayload?): List<NotificationCompat.Action> =
        if (payload is PushPayload.RegistrationApproval && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            [
                decisionAction(
                    payload.userId,
                    approve = true,
                    label = getString(Res.string.push_registration_action_approve),
                ),
                decisionAction(
                    payload.userId,
                    approve = false,
                    label = getString(Res.string.push_registration_action_deny),
                ),
            ]
        } else {
            []
        }

    /**
     * One Approve/Deny button, broadcast to [PushActionReceiver] and applied by
     * [RegistrationDecisionWorker].
     *
     * `setAuthenticationRequired(true)` is the load-bearing line. Granting someone access to a
     * private server is a privileged mutation, and without this it could be performed from the
     * lock screen of an unattended phone by whoever picked it up — no app open, no unlock, no
     * trace until an admin noticed a stranger in the roster. The OS demands a device unlock before
     * it will fire the intent, which is the same bar the in-app path effectively has. The flag is
     * honoured only from API 31 (androidx drops it below), so [actionsFor] leaves the buttons off
     * on older devices rather than ship ones a locked phone could fire.
     *
     * `requestCode` mixes the user id with the decision so Approve and Deny cannot collide into one
     * PendingIntent — `FLAG_UPDATE_CURRENT` on a shared request code would quietly make both
     * buttons do whatever the last one registered.
     */
    private fun decisionAction(
        userId: String,
        approve: Boolean,
        label: String,
    ): NotificationCompat.Action {
        val intent =
            Intent(context, PushActionReceiver::class.java).apply {
                action = PushActionReceiver.ACTION_DECIDE_REGISTRATION
                putExtra(PushActionReceiver.EXTRA_USER_ID, userId)
                putExtra(PushActionReceiver.EXTRA_APPROVE, approve)
                putExtra(PushActionReceiver.EXTRA_NOTIFICATION_ID, registrationNotificationId(userId))
            }
        val pending =
            PendingIntent.getBroadcast(
                context,
                (userId + approve).hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat.Action
            .Builder(smallIcon, label, pending)
            .setAuthenticationRequired(true)
            .build()
    }

    /** Stable per-pending-user id, so the receiver can dismiss the exact notification it acted on. */
    private fun registrationNotificationId(userId: String): Int = userId.hashCode()

    private fun notificationId(payload: PushPayload?): Int =
        when (payload) {
            is PushPayload.CampfireInvite -> payload.campfireId.hashCode()

            // Keyed on the waiting user, matching the relay's collapse key and the id the action
            // buttons dismiss — a re-sent request replaces its notification instead of stacking.
            is PushPayload.RegistrationApproval -> registrationNotificationId(payload.userId)

            // One stable id per type: a repeat replaces the earlier notification instead of stacking.
            is PushPayload.HardcoverReconnect -> "hardcover_reconnect".hashCode()

            is PushPayload.HardcoverApiTokenUnusable -> "hardcover_api_token_unusable".hashCode()

            is PushPayload.TestNotification,
            is PushPayload.RegistrationDecision,
            null,
            -> payload.hashCode()
        }
}
