package com.calypsan.listenup.api.push

import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The key beside a payload's own fields that names the user a push is for. The server adds it to every push sent to an
 * account, so a device several people share can tell whose it is. Missing from an older server, and from a push to someone
 * who has no account yet.
 */
const val PUSH_RECIPIENT_KEY = "recipientUserId"

/**
 * Wire payload of a push notification, forwarded as an opaque JSON blob by the
 * relay and rendered CLIENT-SIDE (localized text, local enrichment, action
 * buttons). Payloads carry type + IDs ONLY — never names or titles; only the
 * user's own server can resolve the IDs (push design spec 2026-07-10 §4). New
 * notification kinds are new subtypes; the relay and server plumbing never
 * change. Clients MUST render unknown discriminators as a generic notification.
 *
 * NOTE: this hierarchy does not reach Swift — it appears in no exported public
 * signature, so Swift Export drops it from the surface. iOS parses payloads with
 * the NSE's own minimal parser (rendering) and, for tap routing, through the
 * Kotlin seam `com.calypsan.listenup.client.presentation.notifications.PushTapRouting`,
 * which decodes here in Kotlin and hands Swift an exported
 * [com.calypsan.listenup.api.notifications.NotificationTarget].
 */
@Serializable
sealed interface PushPayload {
    /**
     * Proves the pipeline end-to-end. Sent when an older app's Settings test button asks for it; today's apps have no
     * such button, and still show the notification.
     */
    @Serializable
    @SerialName("test")
    data class TestNotification(
        /** Server send time, epoch milliseconds. */
        @SerialName("sentAtMs")
        val sentAtMs: Long,
    ) : PushPayload

    /**
     * The recipient was invited to a Campfire (co-listening session). The
     * client enriches inviter/book display data from local Room by ID, falls
     * back to fetching from its own server, then to generic text.
     */
    @Serializable
    @SerialName("campfire_invite")
    data class CampfireInvite(
        /** Campfire session id to join. */
        @SerialName("campfireId")
        val campfireId: String,
        /** Book the session is listening to. */
        @SerialName("bookId")
        val bookId: String,
        /** User who sent the invite. */
        @SerialName("inviterUserId")
        val inviterUserId: String,
    ) : PushPayload

    /**
     * An admin decided this device's pending registration (#1068). Delivered to the
     * registration watch tokens registered pre-auth while the pending screen was open —
     * possession of the unguessable [userId] handle is the credential, exactly as it is for
     * `AuthServicePublic.observeRegistrationStatus`. Tap-through opens the app: approved lands
     * on login, denied shows the denial via the existing status stream.
     */
    @Serializable
    @SerialName("registration_decision")
    data class RegistrationDecision(
        /** The pending registration's user id (the watch key). */
        @SerialName("userId")
        val userId: String,
        /** `true` = approved (sign in now); `false` = denied. */
        @SerialName("approved")
        val approved: Boolean,
    ) : PushPayload

    /**
     * Someone has requested access and is waiting on an admin decision (#1068).
     *
     * Delivered to every live ROOT/ADMIN device. This is the link that makes the rest of the
     * registration chain reachable: [RegistrationDecision] wakes the registrant once a decision
     * exists, but until this payload shipped nothing woke the person who has to make it. An admin
     * with a closed app learned of a pending request only by happening to open the Admin screen,
     * so a registration could sit unseen indefinitely.
     *
     * Carries the id and nothing else, per the IDs-only rule above. The recipient is an admin, so
     * their client already holds the pending user in its synced `ADMIN_USER_ROSTER` mirror and
     * resolves the display name locally — the name never crosses the relay.
     */
    @Serializable
    @SerialName("registration_approval")
    data class RegistrationApproval(
        /** The pending registration's user id — the row to look up, and the one to decide on. */
        @SerialName("userId")
        val userId: String,
    ) : PushPayload

    /** Your Hardcover connection broke and needs a reconnect. Carries the reason only: no account detail. */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("hardcover_reconnect")
    data class HardcoverReconnect(
        /** Why it broke — picks the body copy. Always encoded, so a build that predates the default still finds the key. */
        @SerialName("reason")
        @EncodeDefault(EncodeDefault.Mode.ALWAYS)
        val reason: HardcoverBrokenReason = HardcoverBrokenReason.UNKNOWN,
    ) : PushPayload

    /** The admin's Hardcover API token stopped working — addressed to admins. */
    @Serializable
    @SerialName("hardcover_api_token_unusable")
    data class HardcoverApiTokenUnusable(
        /** True when this server can no longer read the token; false when Hardcover rejected it. */
        @SerialName("unreadable")
        val unreadable: Boolean,
    ) : PushPayload

    // Reserved future discriminators (documented, NOT implemented):
    // "password_reset_request" / "password_reset_decision" — spec 2026-08-11 §3, land with the
    // password-reset notification step once the watch mechanism (this file's sibling) is in.
}
