package com.calypsan.listenup.server.auth

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Sessions
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.logging.loggerFor
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private val logger = loggerFor<SessionService>()

/** Result of creating a new session — the raw refresh token is only returned here. */
data class IssuedSession(
    val sessionId: SessionId,
    val refreshToken: RefreshToken,
    val expiresAt: Long,
)

/** Result of rotating a refresh token. New token + same session id. */
data class RotatedSession(
    val sessionId: SessionId,
    val userId: UserId,
    val refreshToken: RefreshToken,
    val expiresAt: Long,
)

/**
 * Owns session lifecycle and the refresh-token rotation/family-revoke logic.
 *
 * Refresh tokens are hashed via HMAC-SHA-256 (keyed with a server pepper) before
 * storage. Deterministic hashing means rotation is an O(1) indexed lookup against
 * `sessions.refresh_token_hash` rather than a scan-and-Argon2id-verify of every
 * active session row.
 *
 * Persists over SQLDelight's [ListenUpDatabase] (the `sessions` table is a plain, non-syncable
 * server-owned aggregate). Each method runs its statements inside a single
 * [suspendTransaction] so multi-step operations (read-then-rotate, replay-then-revoke-family)
 * are atomic.
 */
class SessionService(
    private val db: ListenUpDatabase,
    private val tokenHasher: RefreshTokenHasher,
    private val tokenGenerator: RefreshTokenGenerator,
    private val refreshTtl: Duration = DEFAULT_REFRESH_TTL,
    /**
     * Lost-response grace window (C4). A refresh token whose rotation completed on the server but
     * whose response never reached — or was never persisted by — the client leaves the client holding
     * the pre-rotation token. When the client retries, the server sees that token in `previous_hash`
     * and would normally read it as a stolen-token replay and revoke the whole family — a dropped
     * packet or a killed process forcing a logout. Within this window of the last NORMAL rotation we
     * instead treat the retry as benign: rotate again on the same family and hand back a usable token.
     * Reuse after the window hard-revokes once the latest rotation is confirmed (see [rotate] for the
     * lost-reply rule that covers an unconfirmed one) — the grace branch preserves the replayed row's
     * `last_used_at` and `expires_at`, so the window drains from the last normal rotation and a
     * replay chain can neither hold itself open indefinitely nor renew the refresh TTL.
     *
     * That has a deliberate consequence: a SECOND consecutive lost-response retry falls outside the
     * window. A client that loses two rotation responses in a row re-authenticates.
     *
     * What the window buys is the lost-network-response case plus roughly one background wake — no
     * more than that, and it is not sized against a guaranteed retry cadence, because none exists:
     * WorkManager's 15 minutes is a *minimum* period that Doze stretches, iOS `BackgroundSync.swift`
     * treats its interval as a floor by its own comment, and desktop/web have no scheduler at all, so
     * their retry is "next app open" — unbounded. A client whose retry lands past the window is the
     * client's problem to handle gracefully (session lapse → re-auth), not the window's to cover.
     *
     * Theft trade-off: a stolen pre-rotation token stays usable for this window. A thief who replays
     * it in time captures the session — the grace re-rotation re-anchors `previous_hash` on the
     * incoming (stolen) token rather than advancing it, so the displaced victim's token then matches
     * neither the live hash nor `previous_hash` and fails as unknown. The victim being forced to
     * re-authenticate is the visible signal; the family is NOT auto-revoked in that interleaving.
     * Containment is coarse: the thief takes over the victim's OWN row — same `id`, same `family_id`,
     * and `Sessions.sq`'s `rotate` leaves `device_type`/`platform`/`device_name`/`device_model`
     * untouched — so the compromised session is indistinguishable from the victim's in the session
     * list, and its fresh `last_used_at` makes it look like the most active device. Revoking the
     * right row from that list is therefore not possible; only [revokeAll] or a password change
     * ([revokeAllExcept]) contains it.
     */
    private val reuseGracePeriod: Duration = DEFAULT_REUSE_GRACE,
    private val clock: Clock = Clock.System,
) {
    suspend fun createSession(
        userId: UserId,
        label: String? = null,
        deviceInfo: DeviceInfo? = null,
        userAgent: String? = null,
    ): IssuedSession {
        val raw = tokenGenerator.generate()
        val hash = tokenHasher.hash(raw)
        val now = clock.now().toEpochMilliseconds()
        val expires = (clock.now() + refreshTtl).toEpochMilliseconds()
        val sid = newSessionId()
        val familyId = newFamilyId()
        suspendTransaction(db) {
            val _ =
                db.sessionsQueries.insert(
                    id = sid,
                    user_id = userId.value,
                    refresh_token_hash = hash,
                    family_id = familyId,
                    previous_hash = null,
                    label = label,
                    device_type = deviceInfo?.deviceType,
                    platform = deviceInfo?.platform,
                    platform_version = deviceInfo?.platformVersion,
                    client_name = deviceInfo?.clientName,
                    client_version = deviceInfo?.clientVersion,
                    device_name = deviceInfo?.deviceName,
                    device_model = deviceInfo?.deviceModel,
                    user_agent = userAgent,
                    created_at = now,
                    expires_at = expires,
                    last_used_at = now,
                    revoked_at = null,
                )
        }
        return IssuedSession(SessionId(sid), RefreshToken(raw), expires)
    }

    /**
     * Returns null if the token is unrecognized, or matches `previous_hash` as a confirmed replay
     * (family revoked as a side effect). [clientVersion], when the client reports it, replaces the
     * version recorded at sign-in, so the session says what the device runs now.
     *
     * A `previous_hash` match is read three ways:
     *  - within [reuseGracePeriod] of the last normal rotation — a lost-response retry: rotate again;
     *  - after it, while the latest rotation is UNCONFIRMED (no access token minted at or after it has
     *    ever been used — see [isLive]) — a lost reply: the client never received the new pair, so
     *    rotate again;
     *  - after it, once the latest rotation is CONFIRMED — the rightful holder demonstrably moved on,
     *    so the old token is being reused: revoke the whole family.
     *
     * The lost-reply rule exists because a client frozen or killed by the OS mid-refresh presents
     * its old token on the next launch, commonly hours later, and a family revoke there signed the
     * user out on every device for a dropped packet.
     *
     * **Security trade-off.** A thief holding the pre-rotation refresh token who replays it before
     * the rightful client has used any access token from the newer rotation takes over the session;
     * the rightful client's next refresh then fails as unknown, which is the visible signal. The
     * exposure is no longer a fixed 30 minutes: it lasts until the new access token first reaches
     * [isLive] — the first RPC socket connect or bearer HTTP request that carries it. An RPC call on
     * a socket opened before the rotation does NOT carry it (the socket's principal was bound at its
     * upgrade), so a client must present the new token deliberately; the shared client does so right
     * after every rotation it makes. In the lost-reply case itself the window is unbounded, because
     * there the client never gets that access token and the window stays open until the old token is
     * replayed. Once the rotation is confirmed, a late replay revokes as before.
     *
     * **Relies on the client's save order.** If a client ever persisted the new access token but died
     * before persisting the new refresh token, it would hold the OLD refresh token beside an access
     * token that confirms the new rotation — and its next refresh would meet a confirmed rotation and
     * revoke the family. A pre-existing class of torn write that confirmation makes reachable. The
     * shared client closes it by writing the refresh token first (`AuthSessionStore.saveAuthTokens`,
     * C9) to durable storage; any other client must do the same, or write both atomically.
     */
    suspend fun rotate(
        token: RefreshToken,
        clientVersion: String? = null,
    ): RotatedSession? {
        val incomingHash = tokenHasher.hash(token.value)
        val now = clock.now().toEpochMilliseconds()
        val newRaw = tokenGenerator.generate()
        val newHash = tokenHasher.hash(newRaw)
        val newExpires = (clock.now() + refreshTtl).toEpochMilliseconds()

        return suspendTransaction(db) {
            // Pass 1: live-token match → rotate. Indexed via UNIQUE INDEX
            // idx_sessions_token_hash on refresh_token_hash. The query bounds revoked/expired,
            // so a revoked or expired session never rotates.
            val live =
                db.sessionsQueries
                    .selectLiveByTokenHash(refresh_token_hash = incomingHash, now = now)
                    .executeAsOneOrNull()
            if (live != null) {
                val _ =
                    db.sessionsQueries.rotate(
                        previous_hash = live.refresh_token_hash,
                        refresh_token_hash = newHash,
                        last_used_at = now,
                        expires_at = newExpires,
                        rotated_at = now,
                        client_version = clientVersion,
                        id = live.id,
                    )
                return@suspendTransaction RotatedSession(
                    sessionId = SessionId(live.id),
                    userId = UserId(live.user_id),
                    refreshToken = RefreshToken(newRaw),
                    expiresAt = newExpires,
                )
            }

            // Pass 2: previous-hash match. This is either a lost-response retry (benign) or a
            // stolen-token replay (attack). The reuse-grace window (C4) distinguishes them: a live
            // session whose last rotation was within the window is a dropped-response retry — rotate
            // again on the same family without revoking. Anything else is a genuine replay → revoke.
            val replay =
                db.sessionsQueries
                    .selectByPreviousHash(previous_hash = incomingHash)
                    .executeAsOneOrNull()
            if (replay == null) {
                // Unknown token — nothing to rotate or revoke. Low signal on its own: garbage input
                // and rows already swept by ExpiredSessionCleanupTask land here too, and there is by
                // definition no identifier to name. Logged anyway because a cluster of these
                // adjacent to a grace re-rotation on the same family is the fingerprint of a
                // displaced legitimate client — the one path that was otherwise silent.
                logger.info { "Refresh presented an unknown token: no live session and no replay match." }
                return@suspendTransaction null
            }

            val withinGrace =
                replay.revoked_at == null &&
                    replay.expires_at > now &&
                    now - replay.last_used_at <= reuseGracePeriod.inWholeMilliseconds
            if (withinGrace) {
                // Re-rotate on the same lineage. previous_hash stays keyed on the incoming token so
                // the client's retry of that same token keeps working — but last_used_at and
                // expires_at are carried over unchanged, so the window stays anchored to the last
                // NORMAL rotation. Writing `now` here would let a token replayed once per window
                // stay valid forever and push the refresh TTL out on every replay.
                logger.info {
                    "Grace re-rotation for a lost-response retry: session=${replay.id}, " +
                        "${(now - replay.last_used_at).milliseconds.inWholeSeconds} s since last rotation"
                }
                val _ =
                    db.sessionsQueries.rotate(
                        previous_hash = incomingHash,
                        refresh_token_hash = newHash,
                        last_used_at = replay.last_used_at,
                        expires_at = replay.expires_at,
                        rotated_at = now,
                        client_version = clientVersion,
                        id = replay.id,
                    )
                return@suspendTransaction RotatedSession(
                    sessionId = SessionId(replay.id),
                    userId = UserId(replay.user_id),
                    refreshToken = RefreshToken(newRaw),
                    expiresAt = replay.expires_at,
                )
            }

            if (replay.rotation_confirmed_at == null && replay.revoked_at == null && replay.expires_at > now) {
                // No access token from the latest rotation has ever been used, so there is no
                // evidence its reply reached anyone: a client killed or frozen mid-refresh is
                // presenting the token it still holds. Rotate again instead of revoking. The
                // unused token from the lost reply is replaced, so it dies here; last_used_at and
                // expires_at stay anchored exactly as in the grace branch.
                logger.info {
                    "Lost-reply re-rotation: session=${replay.id}, " +
                        "${(now - replay.last_used_at).milliseconds.inWholeMinutes} min since last rotation, never confirmed"
                }
                val _ =
                    db.sessionsQueries.rotate(
                        previous_hash = incomingHash,
                        refresh_token_hash = newHash,
                        last_used_at = replay.last_used_at,
                        expires_at = replay.expires_at,
                        rotated_at = now,
                        client_version = clientVersion,
                        id = replay.id,
                    )
                return@suspendTransaction RotatedSession(
                    sessionId = SessionId(replay.id),
                    userId = UserId(replay.user_id),
                    refreshToken = RefreshToken(newRaw),
                    expiresAt = replay.expires_at,
                )
            }

            // Identifiers only — never token material or hashes.
            logger.warn {
                "Replay of a rotated refresh token outside the grace window, after its successor was confirmed. " +
                    "Revoking session family: " +
                    "session=${replay.id}, family=${replay.family_id}, user=${replay.user_id}, " +
                    "${(now - replay.last_used_at).milliseconds.inWholeMinutes} min since last rotation"
            }
            val _ = db.sessionsQueries.revokeFamily(revoked_at = now, family_id = replay.family_id)
            null
        }
    }

    suspend fun revoke(
        sessionId: SessionId,
        ownerUserId: UserId,
    ) {
        suspendTransaction(db) {
            val _ =
                db.sessionsQueries.revokeByIdForUser(
                    revoked_at = clock.now().toEpochMilliseconds(),
                    id = sessionId.value,
                    user_id = ownerUserId.value,
                )
        }
    }

    suspend fun revokeAll(userId: UserId) {
        suspendTransaction(db) {
            val _ =
                db.sessionsQueries.revokeAllForUser(
                    revoked_at = clock.now().toEpochMilliseconds(),
                    user_id = userId.value,
                )
        }
    }

    /**
     * Revoke every other live session for [userId], sparing [exceptSessionId] — the password
     * change (SEC-03) counterpart to [revokeAll]. A stolen refresh token must not survive a
     * password change, but the device that just changed the password shouldn't be logged out of
     * its own action.
     */
    suspend fun revokeAllExcept(
        userId: UserId,
        exceptSessionId: SessionId,
    ) {
        suspendTransaction(db) {
            val _ =
                db.sessionsQueries.revokeAllForUserExcept(
                    revoked_at = clock.now().toEpochMilliseconds(),
                    user_id = userId.value,
                    except_id = exceptSessionId.value,
                )
        }
    }

    /**
     * True iff [token] matches a session's `previous_hash` — i.e. an attempt
     * to reuse a token that has already been rotated. [rotate] returns null
     * for both "unknown" and "replayed-and-family-revoked"; this lets the
     * caller distinguish so the wire-level `InvalidRefreshToken.familyRevoked`
     * carries truthful information.
     *
     * Cheap (one indexed read against `idx_sessions_previous_hash`) and only
     * runs on the error path.
     */
    suspend fun wasReplay(token: RefreshToken): Boolean {
        val hash = tokenHasher.hash(token.value)
        return suspendTransaction(db) {
            db.sessionsQueries
                .selectByPreviousHash(previous_hash = hash)
                .executeAsOneOrNull() != null
        }
    }

    /**
     * Whether the session is live (not revoked, not expired) — checked on every authenticated
     * request. When [issuedAtEpochSeconds], the presented access token's `iat`, is at or after the
     * session's latest rotation, that rotation's reply demonstrably reached the client, and this
     * records it ([Sessions.rotation_confirmed_at]) for [rotate]'s lost-reply rule.
     *
     * Hot path: the common case is one read. The confirmation write is a SEPARATE, short transaction
     * after the read, and best-effort: a write that fails (SQLITE_BUSY under WAL contention past the
     * busy timeout) is logged and the request still authenticates — confirmation is bookkeeping for
     * a later replay decision, never a reason to reject a live session. A missed confirmation only
     * leaves a late replay of the previous token re-rotating instead of revoking; the next request
     * carrying the new token tries again.
     *
     * The write is a conditional UPDATE that only an unconfirmed row whose `rotated_at` still equals
     * the one read here can match. So a burst of concurrent first requests writes at most once, and
     * a rotation that lands between the read and the write is never confirmed by the old rotation's
     * token.
     *
     * Two known edges, both from comparing a whole-second `iat` with a millisecond `rotated_at`:
     *  - An access token minted in the same second as, but before, a later rotation falsely confirms
     *    it. That needs two rotations within one second — the client's recent-refresh reuse window and
     *    single-flight make it unlikely — and it errs toward revoking.
     *  - A wall-clock step backwards of more than a second between stamping `rotated_at` and minting
     *    the rotation's access token makes that rotation impossible to confirm. That errs toward
     *    re-rotation on a later replay.
     *
     * The future fix for both is a rotation-generation (`rot`) claim in the access JWT, compared for
     * equality with a generation column instead of by time.
     */
    suspend fun isLive(
        sessionId: SessionId,
        issuedAtEpochSeconds: Long? = null,
    ): Boolean {
        val s: Sessions =
            suspendTransaction<Sessions?>(db) {
                db.sessionsQueries
                    .selectById(id = sessionId.value)
                    .executeAsOneOrNull()
            } ?: return false
        val now = clock.now().toEpochMilliseconds()
        val live = s.revoked_at == null && s.expires_at > now
        val rotatedAt = s.rotated_at
        if (live && s.rotation_confirmed_at == null && rotatedAt != null &&
            mintedSince(issuedAtEpochSeconds, rotatedAt)
        ) {
            confirmRotationBestEffort(s.id, rotatedAt, now)
        }
        return live
    }

    private suspend fun confirmRotationBestEffort(
        id: String,
        rotatedAt: Long,
        now: Long,
    ) {
        try {
            suspendTransaction(db) {
                val _ = db.sessionsQueries.confirmRotation(confirmed_at = now, id = id, rotated_at = rotatedAt)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not record rotation confirmation for session=$id; the request still authenticates" }
        }
    }

    /** Whether an access token issued at [issuedAtEpochSeconds] was minted at or after [rotatedAtMillis]. */
    private fun mintedSince(
        issuedAtEpochSeconds: Long?,
        rotatedAtMillis: Long,
    ): Boolean = issuedAtEpochSeconds != null && issuedAtEpochSeconds >= rotatedAtMillis / MILLIS_PER_SECOND

    suspend fun listActiveFor(userId: UserId): List<Sessions> =
        suspendTransaction(db) {
            db.sessionsQueries
                .selectActiveForUser(user_id = userId.value, now = clock.now().toEpochMilliseconds())
                .executeAsList()
        }

    /**
     * Hard-deletes all session rows whose `expires_at` timestamp is strictly less than [beforeMs]
     * (epoch milliseconds). Returns the count of deleted rows. Called by
     * [com.calypsan.listenup.server.scheduler.ExpiredSessionCleanupTask] on a periodic schedule.
     *
     * Sweeps `push_tokens` orphaned by the delete in the same transaction — a token's liveness
     * already comes from its session JOIN (see PushTokens.sq), so this is physical cleanup, not
     * a correctness dependency.
     */
    suspend fun deleteExpired(beforeMs: Long): Int =
        suspendTransaction(db) {
            val _ = db.sessionsQueries.deleteExpired(before_ms = beforeMs)
            val removed =
                db.sessionsQueries
                    .changes()
                    .executeAsOne()
                    .toInt()
            val _ = db.pushTokensQueries.deleteOrphaned()
            removed
        }

    private fun newSessionId(): String = Uuid.random().toString()

    private fun newFamilyId(): String = Uuid.random().toString()

    companion object {
        private val DEFAULT_REFRESH_TTL: Duration = 30.days
        private const val MILLIS_PER_SECOND = 1_000L

        /**
         * The one source of truth for the lost-response reuse-grace window (C4) — `authModule`
         * reads this as the fallback for `auth.refreshReuseGraceSeconds` rather than carrying a
         * second copy, because two constants for one window silently drifted apart once already.
         *
         * 30 minutes: a production incident stranded a user whose retry arrived 26.2 minutes after
         * the rotation (`last_used_at` 23:28:28, `revoked_at` 23:54:40), outside the then-60s
         * window. This covers that observation with headroom. See [reuseGracePeriod] for what the
         * window does and does not buy.
         */
        internal val DEFAULT_REUSE_GRACE: Duration = 30.minutes
    }
}
