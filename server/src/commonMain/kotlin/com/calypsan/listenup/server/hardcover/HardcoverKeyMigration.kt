package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.notifications.NotificationAudience
import com.calypsan.listenup.server.notifications.NotificationEmitter

/**
 * Moves every saved Hardcover token onto the dedicated token key, once per boot, before push and pull
 * start. A token sealed under the old JWT-derived key ([legacy]) is opened and re-sealed under [current],
 * so nobody has to reconnect. A token neither key opens is recorded as broken, which tells whoever has to
 * fix it: the listener for their connection, the admins for the API token. A row already broken, or
 * already on [current], is left alone, so a second run does nothing and sends nothing.
 */
class HardcoverKeyMigration(
    private val connections: HardcoverConnectionStore,
    private val apiTokens: HardcoverApiTokenStore,
    private val legacy: HardcoverTokenCipher,
    private val current: HardcoverTokenCipher,
    private val linker: HardcoverLinker,
    private val notifications: NotificationEmitter? = null,
) {
    /** What one run did: how many tokens it re-sealed, and how many it found no key opens. */
    data class Report(
        val migrated: Int,
        val unreadable: Int,
    )

    /** Runs the pass and logs one summary line, counts only. */
    suspend fun run(): Report {
        val outcomes =
            connections.sealedConnections().filterNot { it.isBroken }.map { moveConnection(it) } +
                listOfNotNull(moveApiToken())
        val report =
            Report(
                migrated = outcomes.count { it == Outcome.MIGRATED },
                unreadable = outcomes.count { it == Outcome.UNREADABLE },
            )
        log.info { "hardcover keys: ${report.migrated} migrated, ${report.unreadable} unreadable" }
        return report
    }

    private enum class Outcome { CURRENT, MIGRATED, UNREADABLE }

    /**
     * Each token opens with [current] or else [legacy]; the pair is re-sealed whole once both open, and is
     * unreadable when either opens with neither. Under the user's lock, so it never interleaves a
     * disconnect or a refresh.
     */
    private suspend fun moveConnection(row: SealedConnection): Outcome =
        linker.withUserLock(row.userId) {
            val onCurrent = current.opens(row.accessTokenEnc) && current.opens(row.refreshTokenEnc)
            if (onCurrent) return@withUserLock Outcome.CURRENT
            val access = open(row.accessTokenEnc)
            val refresh = open(row.refreshTokenEnc)
            if (access != null && refresh != null) {
                connections.reseal(row.userId, access, refresh)
                Outcome.MIGRATED
            } else {
                linker.recordBreak(row.userId, HardcoverBrokenReason.CANNOT_DECRYPT, row.hardcoverUsername)
                Outcome.UNREADABLE
            }
        }

    /** Null when no admin token is stored, or it is already known to be unusable. */
    private suspend fun moveApiToken(): Outcome? {
        val sealed = apiTokens.sealedForMigration() ?: return null
        if (current.opens(sealed)) return Outcome.CURRENT
        val token = legacy.decrypt(sealed)
        if (token != null) {
            apiTokens.reseal(token)
            return Outcome.MIGRATED
        }
        if (apiTokens.markUnreadable()) {
            log.warn { "hardcover admin API token unreadable: admins asked to enter it again" }
            val unusable = NotificationEvent.HardcoverApiTokenUnusable(unreadable = true)
            notifications?.emit(unusable, NotificationAudience.Admins)
        }
        return Outcome.UNREADABLE
    }

    private fun open(sealed: String): String? = current.decrypt(sealed) ?: legacy.decrypt(sealed)

    private fun HardcoverTokenCipher.opens(sealed: String): Boolean = decrypt(sealed) != null

    private companion object {
        val log = loggerFor<HardcoverKeyMigration>()
    }
}
