package com.calypsan.listenup.api.error

import com.calypsan.listenup.api.dto.auth.WeakPasswordReason
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Auth-domain error variants. The server emits these as typed values across
 * the wire (RPC and REST). The client matches them via exhaustive `when`;
 * never via string matching.
 */
@Serializable
sealed interface AuthError : AppError {
    /** Email or password did not match. Deliberately non-specific to prevent account enumeration. */
    @Serializable
    @SerialName("AuthError.InvalidCredentials")
    data class InvalidCredentials(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Email or password did not match."
        override val code: String = "AUTH_INVALID_CREDENTIALS"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** The email address is already registered. Returned by register() and setupRoot(). */
    @Serializable
    @SerialName("AuthError.EmailAlreadyExists")
    data class EmailAlreadyExists(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "That email is already registered. Sign in instead."
        override val code: String = "AUTH_EMAIL_ALREADY_EXISTS"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Instance has registration closed and no approval queue. */
    @Serializable
    @SerialName("AuthError.RegistrationDisabled")
    data class RegistrationDisabled(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "This server is not accepting new registrations."
        override val code: String = "AUTH_REGISTRATION_DISABLED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Instance has zero users; caller must use setupRoot, not register. */
    @Serializable
    @SerialName("AuthError.SetupRequired")
    data class SetupRequired(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "This server has not been initialized yet."
        override val code: String = "AUTH_SETUP_REQUIRED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** setupRoot called against an instance that already has users. */
    @Serializable
    @SerialName("AuthError.SetupAlreadyComplete")
    data class SetupAlreadyComplete(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Setup has already been completed."
        override val code: String = "AUTH_SETUP_ALREADY_COMPLETE"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Login attempted against a PENDING_APPROVAL account without a redemption token. */
    @Serializable
    @SerialName("AuthError.PendingApproval")
    data class PendingApproval(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Your account is awaiting administrator approval."
        override val code: String = "AUTH_PENDING_APPROVAL"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Account is in DENIED status. */
    @Serializable
    @SerialName("AuthError.AccountDenied")
    data class AccountDenied(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Your account has been denied access."
        override val code: String = "AUTH_ACCOUNT_DENIED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Access JWT is past expiry or its session row is revoked. */
    @Serializable
    @SerialName("AuthError.SessionExpired")
    data class SessionExpired(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Your session expired. Please sign in again."
        override val code: String = "AUTH_SESSION_EXPIRED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * The server we reconnected to is a *different* instance than the one this
     * session was issued for (its persisted `instanceId` changed — DB recreated,
     * or a different server at the same URL). The session cannot be reused.
     */
    @Serializable
    @SerialName("AuthError.ServerInstanceChanged")
    data class ServerInstanceChanged(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "This server was reset or replaced. Please sign in again."
        override val code: String = "AUTH_SERVER_INSTANCE_CHANGED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** JWT decoded fine but no matching session row exists. */
    @Serializable
    @SerialName("AuthError.SessionNotFound")
    data class SessionNotFound(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "You're signed out. Please sign in again."
        override val code: String = "AUTH_SESSION_NOT_FOUND"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * Refresh token did not match the session's current hash.
     *
     * `familyRevoked = true` means a replay was detected and the entire family
     * has been revoked — every device using this login is now logged out and
     * the user should re-authenticate everywhere.
     *
     * `familyRevoked = false` means the token was unrecognised (stale, junk,
     * or revoked previously) — the user only needs to re-auth on this device.
     */
    @Serializable
    @SerialName("AuthError.InvalidRefreshToken")
    data class InvalidRefreshToken(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
        val familyRevoked: Boolean,
    ) : AuthError {
        override val message: String = "Your session is no longer valid. Please sign in again."
        override val code: String = "AUTH_INVALID_REFRESH_TOKEN"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * Rate limit hit on this endpoint. `retryAfterSeconds` maps directly from
     * the server's `Retry-After` header; clients should surface it to the user.
     */
    @Serializable
    @SerialName("AuthError.RateLimited")
    data class RateLimited(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
        val retryAfterSeconds: Int,
    ) : AuthError {
        override val message: String = "Too many attempts. Try again later."
        override val code: String = "AUTH_RATE_LIMITED"
        override val isRetryable: Boolean = true

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * Password failed policy. `reason` names the specific violation; see WeakPasswordReason. A reason
     * this build has never heard of reads as [WeakPasswordReason.UNKNOWN], leaving [message] to stand alone.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("AuthError.WeakPassword")
    data class WeakPassword(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS)
        val reason: WeakPasswordReason = WeakPasswordReason.UNKNOWN,
    ) : AuthError {
        override val message: String = "Password does not meet requirements."
        override val code: String = "AUTH_WEAK_PASSWORD"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Authenticated caller lacks permission for an admin-only operation. */
    @Serializable
    @SerialName("AuthError.PermissionDenied")
    data class PermissionDenied(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "You don't have permission to perform this action."
        override val code: String = "AUTH_PERMISSION_DENIED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** No registration exists for the given user id — a stale, tampered, or malformed id. */
    @Serializable
    @SerialName("AuthError.RegistrationNotFound")
    data class RegistrationNotFound(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "That registration could not be found."
        override val code: String = "AUTH_REGISTRATION_NOT_FOUND"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * No device is waiting with that code: it is wrong, it ran out, or somebody already answered it. All of them
     * collapse to one shape, so that nobody can probe for live codes.
     */
    @Serializable
    @SerialName("AuthError.DeviceSignInNotFound")
    data class DeviceSignInNotFound(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "That code isn't valid any more. Check it, or get a new one on the other device."
        override val code: String = "AUTH_DEVICE_SIGN_IN_NOT_FOUND"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * The ticket is unknown, expired, or already consumed. All three collapse to one shape
     * deliberately — distinguishing them would let a caller probe for live tickets.
     */
    @Serializable
    @SerialName("AuthError.ResetRequestNotFound")
    data class ResetRequestNotFound(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "That reset request is no longer valid. Please start again."
        override val code: String = "AUTH_RESET_NOT_FOUND"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * Completion was attempted while the request is still pending, or after it was denied.
     * Both collapse to one shape deliberately — distinguishing them would let the requesting
     * device tell "not yet" apart from "never will be", which is an admin decision, not
     * information to leak to an unauthenticated caller.
     */
    @Serializable
    @SerialName("AuthError.ResetNotApproved")
    data class ResetNotApproved(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "This reset has not been approved yet."
        override val code: String = "AUTH_RESET_NOT_APPROVED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** Wrong code. [attemptsRemaining] lets the UI warn before the request dies. */
    @Serializable
    @SerialName("AuthError.ResetCodeIncorrect")
    data class ResetCodeIncorrect(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
        val attemptsRemaining: Int,
    ) : AuthError {
        override val message: String = "That code is not correct."
        override val code: String = "AUTH_RESET_CODE_INCORRECT"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** The attempt budget is spent. The request is dead. */
    @Serializable
    @SerialName("AuthError.ResetAttemptsExhausted")
    data class ResetAttemptsExhausted(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Too many incorrect codes. Please start again."
        override val code: String = "AUTH_RESET_ATTEMPTS_EXHAUSTED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * Root reset is unarmed, the window has closed, the token was already used, or the token is
     * wrong. One shape for all four — the caller must not learn which.
     */
    @Serializable
    @SerialName("AuthError.RootResetUnavailable")
    data class RootResetUnavailable(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "That reset token is not valid. Check the server log and try again."
        override val code: String = "AUTH_ROOT_RESET_UNAVAILABLE"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * This device's secure storage could not be read or written right now: an Android Keystore key
     * pruned under memory pressure, a locked iOS Keychain. Client-local; the server never sends it.
     *
     * Deliberately NOT session-invalidating: what was stored is still on disk and the next try
     * usually succeeds, so lapsing the session here would turn a momentary blip into a permanent
     * sign-out. Re-firing a refresh is always safe. Either it never reached the server, or its new
     * tokens were not stored and so never used, and the server goes on accepting the old one.
     */
    @Serializable
    @SerialName("AuthError.CredentialsUnavailable")
    data class CredentialsUnavailable(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "This device's secure storage isn't available right now. Try again in a moment."
        override val code: String = "AUTH_CREDENTIALS_UNAVAILABLE"
        override val isRetryable: Boolean = true

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * An assistant asked ListenUp to act for a listener who hasn't let assistants in on this device: the "Let
     * assistants use ListenUp" switch is off, or it was turned on by another listener. Client-local; the server never
     * sends it. Only the listener can change it, in Settings, so re-firing the call never helps.
     */
    @Serializable
    @SerialName("AuthError.AssistantAccessOff")
    data class AssistantAccessOff(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Assistants can't use ListenUp. Turn on Let assistants use ListenUp in Settings."
        override val code: String = "AUTH_ASSISTANT_ACCESS_OFF"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * Someone signed in, on a device others share, to a profile whose PIN is not theirs. Client-local; the server never
     * sends it. Letting them in would erase the owner's library, so they need a profile of their own.
     */
    @Serializable
    @SerialName("AuthError.NotYourProfile")
    data class NotYourProfile(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "This profile belongs to someone else. Add a profile of your own to use ListenUp here."
        override val code: String = "AUTH_NOT_YOUR_PROFILE"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * An assistant asked ListenUp to act on a device several people share, while nobody's profile is open. Client-local;
     * the server never sends it. Only choosing a profile in the app changes that, so re-firing the call never helps.
     */
    @Serializable
    @SerialName("AuthError.NoProfileOpen")
    data class NoProfileOpen(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : AuthError {
        override val message: String = "Open ListenUp to choose a profile first."
        override val code: String = "AUTH_NO_PROFILE_OPEN"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }
}
