package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.server.backup.AfterRestore
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.notifications.NotificationAudience
import com.calypsan.listenup.server.notifications.NotificationEmitter

/**
 * Moves every saved Hardcover token onto the dedicated token key. Runs at start-up, before the server takes a
 * request or starts push and pull (`Application.module`), and again after every live restore
 * ([AfterRestore]), since a restored database can hold tokens sealed under any key. A token sealed under the
 * old JWT-derived key ([legacy]) is opened and re-sealed under [current], so nobody has to reconnect. A token
 * neither key opens is recorded as broken, which tells whoever has to fix it: the listener for their
 * connection, the admins for the API token. A connection already broken is still re-sealed when it opens, so
 * a disconnect can revoke it, but keeps its reason and announces nothing. Every write matches the sealed
 * value it was opened from, so a token saved meanwhile is never overwritten. A second run does nothing and
 * sends nothing.
 */
class HardcoverKeyMigration(
    private val connections: HardcoverConnectionStore,
    private val apiTokens: HardcoverApiTokenStore,
    private val legacy: HardcoverTokenCipher,
    private val current: HardcoverTokenCipher,
    private val linker: HardcoverLinker,
    private val notifications: NotificationEmitter? = null,
) : AfterRestore {
    /** What one run did: how many tokens it re-sealed, and how many it found no key opens. */
    data class Report(
        val migrated: Int,
        val unreadable: Int,
    )

    /** Runs the pass and logs one summary line, counts only. */
    suspend fun run(): Report {
        val outcomes =
            connections.sealedConnections().map { moveConnection(it.userId) } + listOfNotNull(moveApiToken())
        val report =
            Report(
                migrated = outcomes.count { it == Outcome.MIGRATED },
                unreadable = outcomes.count { it == Outcome.UNREADABLE },
            )
        log.info { "hardcover keys: ${report.migrated} migrated, ${report.unreadable} unreadable" }
        return report
    }

    /**
     * The restored database replaced the one every held connection state was read from: moves its tokens,
     * then puts each watching client back in step with it.
     */
    override suspend fun afterRestore() {
        val _ = run()
        linker.reloadStates()
    }

    private enum class Outcome { UNCHANGED, MIGRATED, UNREADABLE }

    /**
     * Each token opens with [current] or else [legacy]; the pair is re-sealed whole once both open, and is
     * unreadable when either opens with neither. The row is read again under the user's lock, so it never
     * interleaves a disconnect or a refresh and never judges a pair already replaced.
     */
    private suspend fun moveConnection(userId: String): Outcome =
        linker.withUserLock(userId) {
            val row = connections.sealedConnection(userId) ?: return@withUserLock Outcome.UNCHANGED
            val onCurrent = current.opens(row.accessTokenEnc) && current.opens(row.refreshTokenEnc)
            if (onCurrent) return@withUserLock Outcome.UNCHANGED
            val access = open(row.accessTokenEnc)
            val refresh = open(row.refreshTokenEnc)
            when {
                access != null && refresh != null -> {
                    if (connections
                            .reseal(userId = userId, accessToken = access, refreshToken = refresh, replacing = row)
                    ) {
                        Outcome.MIGRATED
                    } else {
                        Outcome.UNCHANGED
                    }
                }

                // Already broken, and already announced: nothing more to say.
                row.isBroken -> {
                    Outcome.UNCHANGED
                }

                else -> {
                    linker.recordBreak(userId, HardcoverBrokenReason.CANNOT_DECRYPT, row.hardcoverUsername)
                    Outcome.UNREADABLE
                }
            }
        }

    /** Null when no admin token is stored, or it is already known to be unusable. */
    private suspend fun moveApiToken(): Outcome? {
        val sealed = apiTokens.sealedForMigration() ?: return null
        if (current.opens(sealed)) return Outcome.UNCHANGED
        val token = legacy.decrypt(sealed)
        if (token != null) {
            return if (apiTokens.reseal(token, replacing = sealed)) Outcome.MIGRATED else Outcome.UNCHANGED
        }
        if (!apiTokens.markUnreadable(sealed)) return Outcome.UNCHANGED
        log.warn { "hardcover admin API token unreadable: admins asked to enter it again" }
        val unusable = NotificationEvent.HardcoverApiTokenUnusable(unreadable = true)
        notifications?.emit(unusable, NotificationAudience.Admins)
        return Outcome.UNREADABLE
    }

    private fun open(sealed: String): String? = current.decrypt(sealed) ?: legacy.decrypt(sealed)

    private fun HardcoverTokenCipher.opens(sealed: String): Boolean = decrypt(sealed) != null

    private companion object {
        val log = loggerFor<HardcoverKeyMigration>()
    }
}
