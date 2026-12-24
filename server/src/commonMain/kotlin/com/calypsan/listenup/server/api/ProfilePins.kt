package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.profile.PinProof
import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.api.dto.profile.SetPinRequest
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncControl
import com.calypsan.listenup.server.auth.Argon2Limiter
import com.calypsan.listenup.server.auth.AuthRateBucket
import com.calypsan.listenup.server.auth.LoginRateLimiter
import com.calypsan.listenup.server.auth.RateDecision
import com.calypsan.listenup.server.auth.constantTimeEquals
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.io.hashBytesSha256
import com.calypsan.listenup.server.sync.ChangeBus
import kotlin.time.Clock

/**
 * The PIN each account keeps for its owner's devices ([PinRecord]). Callers pass the authenticated user's id; nothing
 * here reads anyone else's.
 *
 * [rateLimiter] and [bus] are null only in tests that don't need them.
 */
internal class ProfilePins(
    private val sql: ListenUpDatabase,
    private val argon2Limiter: Argon2Limiter,
    private val clock: Clock,
    private val rateLimiter: LoginRateLimiter? = null,
    private val bus: ChangeBus? = null,
) {
    suspend fun get(userId: String): PinRecord? =
        suspendTransaction(sql) {
            sql.profilePinsQueries
                .selectForUser(userId) { _, salt, iterations, verifier, _ ->
                    PinRecord(salt = salt, iterations = iterations.toInt(), verifier = verifier)
                }.executeAsOneOrNull()
        }

    suspend fun set(
        userId: String,
        request: SetPinRequest,
    ): AppResult<Unit> {
        // Before any Argon2 work: this must not be a way to try passwords, or to keep the server busy.
        val decision = rateLimiter?.check(AuthRateBucket.SET_PIN, userId)
        if (decision is RateDecision.Throttled) {
            return AppResult.Failure(AuthError.RateLimited(retryAfterSeconds = decision.retryAfterSeconds))
        }
        val refusal =
            when (val proof = request.proof) {
                is PinProof.AccountPassword -> setWithPassword(userId, request.pin, proof)
                is PinProof.CurrentPin -> setWithPin(userId, request.pin, proof)
            }
        if (refusal != null) return AppResult.Failure(refusal)
        // The person's other devices refetch on this nudge, the same one a changed preference sends.
        bus?.publishControl(SyncControl.PreferencesChanged, userId)
        return AppResult.Success(Unit)
    }

    private suspend fun setWithPassword(
        userId: String,
        pin: PinRecord,
        proof: PinProof.AccountPassword,
    ): ProfileError? {
        val hash =
            suspendTransaction(sql) {
                sql.usersQueries
                    .selectById(userId)
                    .executeAsOneOrNull()
                    ?.password_hash
            }
        // Argon2 is slow and suspends, so it runs outside the transaction, which then checks the password is still that one.
        if (hash == null || !argon2Limiter.verify(proof.password, hash)) return ProfileError.WrongPassword()
        return suspendTransaction(sql) {
            val current =
                sql.usersQueries
                    .selectById(userId)
                    .executeAsOneOrNull()
                    ?.password_hash
            if (current == hash) {
                write(userId, pin)
                null
            } else {
                ProfileError.WrongPassword()
            }
        }
    }

    /** Checked in the transaction that writes, so of two changes at once only one can use the old PIN. */
    private suspend fun setWithPin(
        userId: String,
        pin: PinRecord,
        proof: PinProof.CurrentPin,
    ): ProfileError? {
        val offered = hashBytesSha256(proof.key.hexToByteArray())
        return suspendTransaction(sql) {
            val stored =
                sql.profilePinsQueries
                    .selectForUser(userId)
                    .executeAsOneOrNull()
                    ?.verifier
            if (stored != null && constantTimeEquals(offered, stored)) {
                write(userId, pin)
                null
            } else {
                ProfileError.WrongPin()
            }
        }
    }

    /** Must run inside a transaction. */
    private fun write(
        userId: String,
        pin: PinRecord,
    ) {
        val _ =
            sql.profilePinsQueries.upsert(
                user_id = userId,
                salt = pin.salt,
                iterations = pin.iterations.toLong(),
                verifier = pin.verifier,
                updated_at = clock.now().toEpochMilliseconds(),
            )
    }
}
