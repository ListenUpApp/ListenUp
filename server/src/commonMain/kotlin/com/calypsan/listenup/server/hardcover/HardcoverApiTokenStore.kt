package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.dto.admin.HardcoverApiTokenStatus
import com.calypsan.listenup.server.db.sqldelight.Hardcover_api_token
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlin.time.Clock

/**
 * The admin's API token as a catalogue read uses it: the token, and whose Hardcover account it is.
 * [toString] never prints the token.
 */
data class UsableApiToken(
    val token: String,
    val username: String,
) {
    override fun toString(): String = "UsableApiToken(username=$username, token=<redacted>)"
}

/** The stored API token still sealed, as the key migration reads it, and whether it is marked unreadable. */
data class SealedApiToken(
    val tokenEnc: String,
    val isUnreadable: Boolean,
)

/**
 * `hardcover_api_token` (#1542): the admin's Hardcover API token, sealed by [cipher] at rest. It is
 * write-only: [status] describes it by its owner, and only [usable] — for catalogue reads — opens it.
 * A row [cipher] can't open (a backup restored under a different Hardcover token key) reads as rejected and
 * unreadable, not as one Hardcover refused, so the admin is asked to replace it rather than the server failing
 * quietly. One Hardcover had already refused keeps saying so.
 */
class HardcoverApiTokenStore(
    private val sql: ListenUpDatabase,
    private val cipher: HardcoverTokenCipher,
    private val clock: Clock = Clock.System,
) {
    private val queries get() = sql.hardcoverApiTokenQueries

    /** What the admin is shown: no token, whose token, or that it can't be used and why. Never the token. */
    suspend fun status(): HardcoverApiTokenStatus {
        val row = storedRow() ?: return HardcoverApiTokenStatus.NotSet
        val unreadable = row.unreadable_at != null || cipher.decrypt(row.token_enc) == null
        return when {
            // First: Hardcover's refusal stays the reason even when this server can no longer open the token.
            row.rejected_at != null -> HardcoverApiTokenStatus.Rejected(row.hc_username)

            unreadable -> HardcoverApiTokenStatus.Rejected(row.hc_username, unreadable = true)

            else -> HardcoverApiTokenStatus.Saved(row.hc_username, row.set_at)
        }
    }

    /** The token for a catalogue read, or null when none is stored, it was rejected, or it can't be opened. */
    suspend fun usable(): UsableApiToken? {
        val row = storedRow() ?: return null
        if (row.rejected_at != null || row.unreadable_at != null) return null
        return cipher.decrypt(row.token_enc)?.let { UsableApiToken(it, row.hc_username) }
    }

    /** Stores [token] (already checked with Hardcover) as [username]'s, replacing any earlier one. */
    suspend fun save(
        token: String,
        username: String,
    ) {
        val sealed = cipher.encrypt(token)
        val at = clock.now().toEpochMilliseconds()
        suspendTransaction(sql) { val _ = queries.saveToken(token_enc = sealed, hc_username = username, set_at = at) }
    }

    /**
     * Marks [token] rejected — only while it is still the stored, unrejected token, so a token the admin
     * has replaced since a read began is never blamed. True when this call marked it.
     */
    suspend fun markRejected(token: String): Boolean {
        val at = clock.now().toEpochMilliseconds()
        return suspendTransaction<Boolean>(sql) {
            val row = queries.selectToken().executeAsOneOrNull() ?: return@suspendTransaction false
            if (row.rejected_at != null || cipher.decrypt(row.token_enc) != token) return@suspendTransaction false
            val _ = queries.markRejected(rejected_at = at)
            true
        }
    }

    /**
     * Marks the stored token unreadable by this server, only while it is still [sealed], the copy the
     * caller found unreadable: a token saved since is left alone. True only for the call that marked it.
     */
    suspend fun markUnreadable(sealed: String): Boolean {
        val at = clock.now().toEpochMilliseconds()
        return suspendTransaction<Boolean>(sql) {
            val _ = queries.markUnreadable(unreadable_at = at, expected_token_enc = sealed)
            queries.changes().executeAsOne() > 0L
        }
    }

    /**
     * The stored token still sealed, for the key migration ([HardcoverKeyMigration]): null when none is
     * stored, or Hardcover already rejected it, so the migration leaves it alone.
     */
    suspend fun sealedForMigration(): SealedApiToken? =
        storedRow()?.takeIf { it.rejected_at == null }?.run { SealedApiToken(token_enc, unreadable_at != null) }

    /**
     * Re-encrypts the stored token with this store's cipher, the key migration's write, only while the row
     * still holds [replacing], the sealed copy [token] was opened from, and clears any unreadable mark. False
     * when a token saved since is there instead, which is left as it is.
     */
    suspend fun reseal(
        token: String,
        replacing: String,
    ): Boolean {
        val sealed = cipher.encrypt(token)
        return suspendTransaction<Boolean>(sql) {
            val _ = queries.resealToken(token_enc = sealed, expected_token_enc = replacing)
            queries.changes().executeAsOne() > 0L
        }
    }

    private suspend fun storedRow(): Hardcover_api_token? =
        suspendTransaction(sql) { queries.selectToken().executeAsOneOrNull() }

    /** Removes the token. Catalogue reads borrow a connected account again. */
    suspend fun clear() {
        suspendTransaction(sql) { val _ = queries.deleteToken() }
    }
}
